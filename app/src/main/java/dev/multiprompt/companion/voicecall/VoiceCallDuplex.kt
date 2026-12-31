package dev.multiprompt.companion.voicecall

import java.util.HashSet
import kotlin.math.sqrt

const val DEEPGRAM_TTS_MODEL = "aura-2-thalia-en"
const val DEEPGRAM_TTS_SAMPLE_RATE = 24_000
const val CAPTURE_SAMPLE_RATE = 16_000
const val FRAME_MS = 20
const val FRAME_SAMPLES = 320
const val FRAME_BYTES = 640
const val PRE_ROLL_SAMPLES = 9_600
const val PRE_ROLL_MS = 400
const val ONSET_SPEECH_MS = 200
const val ONSET_BARGE_IN_MS = 120
const val ONSET_GAP_TOLERANCE_MS = 40
const val ONSET_LISTENING_GAP_MS = 20
const val SPEAKER_REF_ACTIVE_RMS = 150f
const val SPEAKER_REF_CALIBRATE_RMS = 400f
const val DEFAULT_ECHO_GAIN = 0.35f
const val MAX_ECHO_GAIN = 0.85f
const val ECHO_CALIBRATION_FRAMES = 10
const val ECHO_WINDOW_FRAMES = 10
const val ECHO_SETTLE_FRAMES = 16
const val ECHO_SETTLE_GAP_FRAMES = 3
const val CALL_SILENCE_END_MS = 1_200
const val CALL_EXTENDED_SPEECH_MS = 3_000L
const val CALL_MIN_SPEECH_MS = 200
const val CALL_MAX_UTTERANCE_MS = 30_000

internal fun pcmRms(pcm: ByteArray, start: Int = 0, end: Int = pcm.size): Float {
    val count = (end - start) / 2
    if (count <= 0) return 0f
    var sum = 0.0
    for (index in 0 until count) {
        val low = pcm[start + 2 * index].toInt() and 0xFF
        val high = pcm[start + 2 * index + 1].toInt()
        val sample = ((high shl 8) or low).toShort().toDouble()
        sum += sample * sample
    }
    return sqrt(sum / count).toFloat()
}

fun audioLevel(rms: Float): Float {
    if (rms < 180f) return 0f
    return sqrt(((rms - 180f) / 3820f).coerceIn(0f, 1f)).coerceIn(0.08f, 1f)
}

class NoiseFloor {
    var value: Float = 100f
        private set

    fun step(rms: Float) {
        val rate = if (rms > value) 0.002f else 0.12f
        value += (rms - value) * rate
    }
}

class EchoCoupling(gain: Float = DEFAULT_ECHO_GAIN) {
    var gain: Float = gain
        private set
    private var calibratedFrames = 0

    val isCalibrated: Boolean get() = calibratedFrames >= 5

    fun step(micPeakRms: Float, idle: Float, speakerPeakRms: Float, threshold: Float, onsetActive: Boolean) {
        if (speakerPeakRms < SPEAKER_REF_CALIBRATE_RMS) return
        val observed = (maxOf(micPeakRms - idle, 0f) / speakerPeakRms).coerceIn(0f, 1.5f)
        if (calibratedFrames == 0) {
            gain = minOf(observed, 0.6f)
            calibratedFrames = 1
            return
        }
        val calibrating = calibratedFrames < ECHO_CALIBRATION_FRAMES
        if (calibrating) calibratedFrames += 1
        val mayRise = !onsetActive && (calibrating || micPeakRms < threshold)
        val rate = when {
            observed < gain -> if (calibrating) 0.35f else 0.15f
            !mayRise -> 0f
            calibrating -> 0.20f
            else -> 0.02f
        }
        gain = minOf(gain + (observed - gain) * rate, MAX_ECHO_GAIN)
    }

    fun expectedEcho(speakerPeakRms: Float): Float =
        if (speakerPeakRms < SPEAKER_REF_ACTIVE_RMS) 0f else gain * speakerPeakRms
}

fun bargeInThreshold(
    idle: Float,
    expectedEcho: Float,
    speaking: Boolean,
    calibrated: Boolean,
    msIntoReply: Int,
): Float {
    val base = maxOf(500f, 3f * idle)
    if (!speaking || expectedEcho <= 0.6f * base) return base
    val echoGate = maxOf(base, idle + 1.55f * expectedEcho + 150f)
    val startup = if (!calibrated && msIntoReply < 120) 1.25f else 1f
    return echoGate * startup
}

internal class EchoWindow {
    private val speaker = FloatArray(ECHO_WINDOW_FRAMES)
    private val mic = FloatArray(ECHO_WINDOW_FRAMES)
    private var pos = 0
    private var playingFrames = 0
    private var quietFrames = 0

    val speakerPeak: Float get() = speaker.max()
    val micPeak: Float get() = mic.max()
    val isSettled: Boolean get() = playingFrames >= ECHO_SETTLE_FRAMES

    fun push(micRms: Float, speakerRms: Float) {
        speaker[pos] = maxOf(speakerRms, 0f)
        mic[pos] = micRms
        pos = (pos + 1) % ECHO_WINDOW_FRAMES
        quietFrames = if (speakerRms >= SPEAKER_REF_ACTIVE_RMS) 0 else minOf(quietFrames + 1, ECHO_SETTLE_GAP_FRAMES + 1)
        playingFrames = if (quietFrames > ECHO_SETTLE_GAP_FRAMES) 0 else minOf(playingFrames + 1, ECHO_SETTLE_FRAMES)
    }
}

class OnsetDetector {
    private var highMs = 0
    private var gapMs = 0

    val isActive: Boolean get() = highMs > 0

    fun step(
        rms: Float,
        frameMs: Int,
        threshold: Float,
        msSinceKey: Int,
        requiredMs: Int,
        maxGapMs: Int,
    ): Boolean {
        if (msSinceKey < 400) {
            highMs = 0
            gapMs = 0
            return false
        }
        if (rms >= threshold) {
            highMs += frameMs
            gapMs = 0
        } else {
            gapMs += frameMs
            if (gapMs > maxGapMs) {
                highMs = 0
                gapMs = 0
            }
        }
        if (highMs < requiredMs) return false
        highMs = 0
        gapMs = 0
        return true
    }
}

class PreRoll {
    private val samples = ShortArray(PRE_ROLL_SAMPLES)
    private var pos = 0
    private var filled = 0

    fun append(values: ShortArray) {
        for (sample in values) {
            samples[pos] = sample
            pos = (pos + 1) % PRE_ROLL_SAMPLES
            filled = minOf(filled + 1, PRE_ROLL_SAMPLES)
        }
    }

    fun copyLastMs(ms: Int): ShortArray {
        val requested = ms * 16
        val count = minOf(filled, requested)
        if (count <= 0) return ShortArray(0)
        val start = (pos + PRE_ROLL_SAMPLES - count) % PRE_ROLL_SAMPLES
        return ShortArray(count) { index -> samples[(start + index) % PRE_ROLL_SAMPLES] }
    }

    fun copyLastPcmBytes(ms: Int): ByteArray {
        val values = copyLastMs(ms)
        val bytes = ByteArray(values.size * 2)
        for (index in values.indices) {
            val sample = values[index].toInt()
            bytes[2 * index] = (sample and 0xFF).toByte()
            bytes[2 * index + 1] = ((sample shr 8) and 0xFF).toByte()
        }
        return bytes
    }
}

class CallUtteranceTracker {
    private var active = false
    private var elapsedMs = 0
    private var silenceMs = 0
    private var speechMs = 0

    val isOpen: Boolean get() = active

    fun open() {
        active = true
        elapsedMs = 0
        silenceMs = 0
        speechMs = 0
    }

    fun step(
        rms: Float,
        threshold: Float,
        frameMs: Int,
        pace: VoiceTurnPace = VoiceTurnPace.BALANCED,
    ): Boolean? {
        if (!active) return null
        elapsedMs += frameMs
        if (rms >= threshold) {
            speechMs += frameMs
            silenceMs = 0
        } else {
            silenceMs += frameMs
        }
        if (silenceMs < pace.silenceEndMs(speechMs.toLong()) && elapsedMs < CALL_MAX_UTTERANCE_MS) return null
        active = false
        return speechMs >= CALL_MIN_SPEECH_MS
    }
}

sealed interface DuplexEvent {
    data class Level(val value: Float) : DuplexEvent
    data object BargeIn : DuplexEvent
    data class SpeechActive(val active: Boolean) : DuplexEvent
    data class UtteranceReady(val pcm: ByteArray) : DuplexEvent
}

class DuplexProcessor(
    private var turnPace: VoiceTurnPace = VoiceTurnPace.BALANCED,
) {
    private val noiseFloor = NoiseFloor()
    private var echo = EchoCoupling()
    private var gainBeforeReply = echo.gain
    private var echoWindow = EchoWindow()
    private var onset = OnsetDetector()
    private var preroll = PreRoll()
    private var tracker = CallUtteranceTracker()
    private var muted = false
    private var speaking = false
    private var msIntoReply = 0
    private var msSinceKey = Int.MAX_VALUE
    private var activePcm = ByteArray(0)
    private var lastLevel = 0f
    private var pending = ByteArray(0)

    fun setSpeaking(speaking: Boolean) {
        this.speaking = speaking
        msIntoReply = 0
        echoWindow = EchoWindow()
        if (speaking) {
            onset = OnsetDetector()
            gainBeforeReply = echo.gain
        }
    }

    private fun bargeIn(signals: MutableList<DuplexEvent>) {
        setSpeaking(false)
        signals.add(DuplexEvent.BargeIn)
    }

    private fun speechThreshold(): Float = bargeInThreshold(
        idle = noiseFloor.value,
        expectedEcho = echo.expectedEcho(echoWindow.speakerPeak),
        speaking = speaking,
        calibrated = echo.isCalibrated,
        msIntoReply = msIntoReply,
    )

    fun setTurnPace(pace: VoiceTurnPace) {
        turnPace = pace
    }

    fun setMuted(muted: Boolean) {
        this.muted = muted
        if (muted) resetCapture()
    }

    fun noteKeyPress() {
        msSinceKey = 0
        onset = OnsetDetector()
    }

    private fun resetCapture() {
        onset = OnsetDetector()
        tracker = CallUtteranceTracker()
        echoWindow = EchoWindow()
        activePcm = ByteArray(0)
    }

    fun stepFrame(framePcm: ByteArray, speakerRms: Float = 0f): List<DuplexEvent> {
        pending = pending + framePcm
        val signals = mutableListOf<DuplexEvent>()
        var offset = 0
        while (pending.size - offset >= FRAME_BYTES) {
            val frame = pending.copyOfRange(offset, offset + FRAME_BYTES)
            offset += FRAME_BYTES
            stepOne(frame, speakerRms, signals)
        }
        if (offset > 0) pending = pending.copyOfRange(offset, pending.size)
        return signals
    }

    private fun stepOne(frame: ByteArray, speakerRms: Float, signals: MutableList<DuplexEvent>) {
        if (muted) {
            resetCapture()
            msSinceKey = advance(msSinceKey, FRAME_MS)
            if (speaking) msIntoReply = advance(msIntoReply, FRAME_MS)
            if (lastLevel > 0f) {
                lastLevel = 0f
                signals.add(DuplexEvent.Level(0f))
            }
            return
        }
        if (speaking && tracker.isOpen) bargeIn(signals)
        val samples = ShortArray(FRAME_SAMPLES)
        for (index in 0 until FRAME_SAMPLES) {
            val low = frame[2 * index].toInt() and 0xFF
            val high = frame[2 * index + 1].toInt()
            samples[index] = ((high shl 8) or low).toShort()
        }
        preroll.append(samples)
        val rms = pcmRms(frame)
        val level = audioLevel(rms)
        lastLevel = level
        signals.add(DuplexEvent.Level(level))
        msSinceKey = advance(msSinceKey, FRAME_MS)
        if (speaking) msIntoReply = advance(msIntoReply, FRAME_MS)
        if (speaking) {
            echoWindow.push(rms, speakerRms)
            if (echoWindow.isSettled) {
                echo.step(
                    micPeakRms = echoWindow.micPeak,
                    idle = noiseFloor.value,
                    speakerPeakRms = echoWindow.speakerPeak,
                    threshold = speechThreshold(),
                    onsetActive = onset.isActive,
                )
            }
        } else {
            noiseFloor.step(rms)
        }
        val threshold = speechThreshold()
        val requiredMs = if (speaking) ONSET_BARGE_IN_MS else ONSET_SPEECH_MS
        val maxGapMs = if (speaking) ONSET_GAP_TOLERANCE_MS else ONSET_LISTENING_GAP_MS
        if (!tracker.isOpen && onset.step(rms, FRAME_MS, threshold, msSinceKey, requiredMs, maxGapMs)) {
            tracker.open()
            activePcm = preroll.copyLastPcmBytes(PRE_ROLL_MS)
            tracker.step(rms, threshold, requiredMs, turnPace)
            signals.add(DuplexEvent.SpeechActive(true))
            if (speaking) {
                bargeIn(signals)
                echo = EchoCoupling(maxOf(gainBeforeReply, DEFAULT_ECHO_GAIN))
            }
        } else if (tracker.isOpen) {
            activePcm = activePcm + frame
            when (tracker.step(rms, threshold, FRAME_MS, turnPace)) {
                true -> {
                    signals.add(DuplexEvent.SpeechActive(false))
                    signals.add(DuplexEvent.UtteranceReady(activePcm))
                    activePcm = ByteArray(0)
                }
                false -> {
                    signals.add(DuplexEvent.SpeechActive(false))
                    activePcm = ByteArray(0)
                }
                null -> {}
            }
        }
    }

    private fun advance(value: Int, delta: Int): Int = if (value > Int.MAX_VALUE - delta) Int.MAX_VALUE else value + delta
}

private data class WordSpan(val text: String, val end: Int)

internal fun lowerWords(text: String): List<String> {
    val words = mutableListOf<String>()
    val current = StringBuilder()
    for (ch in text) {
        if (ch.isLetterOrDigit()) {
            current.append(ch)
        } else if (current.isNotEmpty()) {
            words.add(current.toString().lowercase())
            current.setLength(0)
        }
    }
    if (current.isNotEmpty()) words.add(current.toString().lowercase())
    return words
}

fun transcriptEchoesSpokenText(text: String, lastSpoken: String): Boolean {
    val textWords = lowerWords(text)
    if (textWords.size < 3) return false
    val spokenWords = lowerWords(lastSpoken)
    if (spokenWords.size < 3) return false
    val spokenGrams = HashSet<Triple<String, String, String>>()
    for (index in 0..spokenWords.size - 3) {
        spokenGrams.add(Triple(spokenWords[index], spokenWords[index + 1], spokenWords[index + 2]))
    }
    val total = textWords.size - 2
    var hits = 0
    for (index in 0..textWords.size - 3) {
        if (spokenGrams.contains(Triple(textWords[index], textWords[index + 1], textWords[index + 2]))) hits += 1
    }
    return hits * 5 >= total * 3
}

private fun wordSpans(text: String): List<WordSpan> {
    val spans = mutableListOf<WordSpan>()
    var start = -1
    for ((index, ch) in text.withIndex()) {
        if (ch.isLetterOrDigit()) {
            if (start < 0) start = index
        } else if (start >= 0) {
            spans.add(WordSpan(text.substring(start, index), index))
            start = -1
        }
    }
    if (start >= 0) spans.add(WordSpan(text.substring(start), text.length))
    return spans
}

fun stripEchoPrefix(text: String, lastSpoken: String): String {
    val textWords = wordSpans(text)
    val spokenWords = wordSpans(lastSpoken)
    var spokenIndex = 0
    var matched = 0
    var end = 0
    for (word in textWords) {
        var found = false
        while (spokenIndex < spokenWords.size) {
            val candidate = spokenWords[spokenIndex]
            spokenIndex += 1
            if (candidate.text.equals(word.text, ignoreCase = true)) {
                found = true
                break
            }
            if (matched != 0) break
        }
        if (!found) break
        matched += 1
        end = word.end
    }
    if (matched >= 3) {
        return text.substring(end).trimStart { ch ->
            ch.isWhitespace() || ch == ',' || ch == '.' || ch == ':' || ch == ';' || ch == '!' || ch == '?'
        }
    }
    return text
}
