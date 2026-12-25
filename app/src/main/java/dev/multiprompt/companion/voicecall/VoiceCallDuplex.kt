package dev.multiprompt.companion.voicecall

import java.util.HashSet
import kotlin.math.sqrt

const val DEEPGRAM_TTS_MODEL = "aura-2-thalia-en"
const val DEEPGRAM_TTS_SAMPLE_RATE = 24_000
const val CAPTURE_SAMPLE_RATE = 16_000
const val FRAME_MS = 20
const val FRAME_SAMPLES = 320
const val FRAME_BYTES = 640
const val TTS_ECHO_LEARN_FRAMES = 20
const val PRE_ROLL_SAMPLES = 9_600
const val PRE_ROLL_MS = 400
const val ONSET_SPEECH_MS = 120
const val CALL_SILENCE_END_MS = 1_200
const val CALL_EXTENDED_SPEECH_MS = 3_000L
const val CALL_MIN_SPEECH_MS = 200
const val CALL_MAX_UTTERANCE_MS = 30_000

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

class TtsEchoPeak {
    var value: Float = 100f
        private set
    var frames: Int = 0
        private set

    fun step(rms: Float, threshold: Float) {
        frames += 1
        val learning = frames <= TTS_ECHO_LEARN_FRAMES
        if (!learning && rms >= threshold) return
        val rise = if (learning) 0.6f else 0.05f
        val rate = if (rms > value) rise else 0.002f
        value += (rms - value) * rate
    }
}

enum class AecState {
    UNKNOWN,
    ON,
    OFF,
    ABSENT,
}

fun bargeInThreshold(idle: Float, tts: Float, audible: Boolean, aec: AecState, msIntoReply: Int): Float {
    if (!audible) return maxOf(300f, 3f * idle)
    val base = maxOf(500f, 3f * idle)
    val echoGate = if (aec == AecState.ON && tts <= 2f * maxOf(idle, 1f)) base else maxOf(base, 2.5f * tts)
    val early = if (msIntoReply < 400) 1.6f else 1f
    return echoGate * early
}

class OnsetDetector {
    private var highMs = 0
    private var gapMs = 0

    fun step(rms: Float, frameMs: Int, threshold: Float, msSinceKey: Int, continuous: Boolean): Boolean {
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
            if (continuous || gapMs > 20) {
                highMs = 0
                gapMs = 0
            }
        }
        if (highMs < ONSET_SPEECH_MS) return false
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
    private val aec: AecState = AecState.UNKNOWN,
    private var turnPace: VoiceTurnPace = VoiceTurnPace.BALANCED,
) {
    private val noiseFloor = NoiseFloor()
    private val ttsEcho = TtsEchoPeak()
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
    }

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
        activePcm = ByteArray(0)
    }

    fun stepFrame(framePcm: ByteArray): List<DuplexEvent> {
        pending = pending + framePcm
        val signals = mutableListOf<DuplexEvent>()
        var offset = 0
        while (pending.size - offset >= FRAME_BYTES) {
            val frame = pending.copyOfRange(offset, offset + FRAME_BYTES)
            offset += FRAME_BYTES
            stepOne(frame, signals)
        }
        if (offset > 0) pending = pending.copyOfRange(offset, pending.size)
        return signals
    }

    private fun stepOne(frame: ByteArray, signals: MutableList<DuplexEvent>) {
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
        val thresholdBefore = bargeInThreshold(noiseFloor.value, ttsEcho.value, speaking, aec, msIntoReply)
        if (speaking) ttsEcho.step(rms, thresholdBefore) else noiseFloor.step(rms)
        val threshold = bargeInThreshold(noiseFloor.value, ttsEcho.value, speaking, aec, msIntoReply)
        if (!tracker.isOpen && onset.step(rms, FRAME_MS, threshold, msSinceKey, speaking)) {
            tracker.open()
            activePcm = preroll.copyLastPcmBytes(PRE_ROLL_MS)
            tracker.step(rms, threshold, ONSET_SPEECH_MS, turnPace)
            signals.add(DuplexEvent.SpeechActive(true))
            if (speaking) {
                speaking = false
                msIntoReply = 0
                signals.add(DuplexEvent.BargeIn)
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

    private fun pcmRms(pcm: ByteArray): Float {
        val count = pcm.size / 2
        if (count == 0) return 0f
        var sum = 0.0
        for (index in 0 until count) {
            val low = pcm[2 * index].toInt() and 0xFF
            val high = pcm[2 * index + 1].toInt()
            val sample = ((high shl 8) or low).toShort().toDouble()
            sum += sample * sample
        }
        return sqrt(sum / count).toFloat()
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
