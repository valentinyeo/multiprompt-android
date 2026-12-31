package dev.multiprompt.companion.voicecall

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCallDuplexTest {
    private val loudReply = 4000f
    private val endFrames = CALL_SILENCE_END_MS / FRAME_MS

    private fun echoThreshold(echo: EchoCoupling, speaker: Float): Float =
        bargeInThreshold(100f, echo.expectedEcho(speaker), true, echo.isCalibrated, 500)

    private fun stepEcho(echo: EchoCoupling, mic: Float, speaker: Float, frames: Int): Float {
        repeat(frames) { echo.step(mic, 100f, speaker, echoThreshold(echo, speaker), false) }
        return echoThreshold(echo, speaker)
    }

    @Test
    fun echoCouplingLearnsHeadphonesAndSpeakers() {
        val headphones = EchoCoupling()
        assertEquals(0.35f, headphones.gain, 0f)
        assertFalse(headphones.isCalibrated)
        assertEquals(500f, stepEcho(headphones, 120f, loudReply, 10), 0f)
        assertTrue(headphones.gain < 0.01f)
        assertTrue(headphones.isCalibrated)

        val speakers = EchoCoupling()
        stepEcho(speakers, 1100f, loudReply, 10)
        assertEquals(0.25f, speakers.gain, 0.01f)
        assertEquals(500f, stepEcho(speakers, 120f, loudReply, 25), 0f)

        val silent = EchoCoupling()
        stepEcho(silent, 3000f, SPEAKER_REF_CALIBRATE_RMS - 1f, 50)
        assertEquals(0.35f, silent.gain, 0f)
        assertFalse(silent.isCalibrated)
        assertEquals(0f, silent.expectedEcho(SPEAKER_REF_ACTIVE_RMS - 1f), 0f)
    }

    @Test
    fun echoCouplingNeverChasesAPersonTalking() {
        val echo = EchoCoupling()
        val learned = stepEcho(echo, 1100f, loudReply, 20)
        assertEquals(learned, stepEcho(echo, learned + 1f, loudReply, 500), 0f)

        val before = echo.gain
        repeat(500) { echo.step(1500f, 100f, loudReply, learned, true) }
        assertEquals("a started onset freezes upward learning", before, echo.gain, 0f)

        assertTrue(stepEcho(echo, 1200f, loudReply, 500) < 2200f)
        val spiked = EchoCoupling()
        stepEcho(spiked, 30_000f, loudReply, 10)
        assertTrue(spiked.gain <= MAX_ECHO_GAIN)
        assertTrue(stepEcho(spiked, 1100f, loudReply, 50) < 2200f)
    }

    @Test
    fun bargeInThresholdAddsEchoOnlyWhileItIsAudible() {
        assertEquals(500f, bargeInThreshold(100f, 1000f, false, true, 500), 0f)
        assertEquals(900f, bargeInThreshold(300f, 0f, true, true, 500), 0f)
        assertEquals(500f, bargeInThreshold(100f, 0f, true, false, 0), 0f)
        assertEquals(500f, bargeInThreshold(100f, 299f, true, true, 500), 0f)
        assertEquals(1800f, bargeInThreshold(100f, 1000f, true, true, 0), 1f)
        assertEquals(2250f, bargeInThreshold(100f, 1000f, true, false, 100), 1f)
        assertEquals(1800f, bargeInThreshold(100f, 1000f, true, false, 120), 1f)
    }

    private fun firesAt(pattern: String, speaking: Boolean, msSinceKey: Int = 500): Int {
        val onset = OnsetDetector()
        val requiredMs = if (speaking) ONSET_BARGE_IN_MS else ONSET_SPEECH_MS
        val maxGapMs = if (speaking) ONSET_GAP_TOLERANCE_MS else ONSET_LISTENING_GAP_MS
        return pattern.indexOfFirst { mark ->
            onset.step(if (mark == '#') 3000f else 0f, FRAME_MS, 500f, msSinceKey, requiredMs, maxGapMs)
        }
    }

    @Test
    fun onsetInterruptsIn120msAcrossConsonantDips() {
        assertEquals(5, firesAt("######", true))
        assertEquals(-1, firesAt("#".repeat(30), true, msSinceKey = 399))
        assertEquals(6, firesAt("###.###", true))
        assertEquals(7, firesAt("###..###", true))
        assertEquals(-1, firesAt("###...###", true))
        assertEquals(-1, firesAt("###....", true))

        val onset = OnsetDetector()
        assertFalse(onset.isActive)
        onset.step(3000f, FRAME_MS, 500f, 500, ONSET_BARGE_IN_MS, ONSET_GAP_TOLERANCE_MS)
        assertTrue(onset.isActive)
    }

    @Test
    fun onsetOpensATurnAfter200msWhileListening() {
        assertEquals(-1, firesAt("#########", false))
        assertEquals(9, firesAt("##########", false))
        assertEquals(10, firesAt("#########.#", false))
        assertEquals(-1, firesAt("#########..#", false))
    }

    private fun frame(amplitude: Int): ByteArray = ByteArray(FRAME_BYTES) { index ->
        (if (index % 2 == 0) amplitude else amplitude shr 8).toByte()
    }

    private fun framesToBargeIn(processor: DuplexProcessor, frames: List<Pair<Int, Float>>): Int? {
        val index = frames.indexOfFirst { (mic, speaker) ->
            processor.stepFrame(frame(mic), speaker).any { it is DuplexEvent.BargeIn }
        }
        return if (index < 0) null else index + 1
    }

    private fun steady(mic: Int, frames: Int, speaker: Float = loudReply): List<Pair<Int, Float>> =
        List(frames) { mic to speaker }

    private fun word(voice: Int, echo: Int): List<Pair<Int, Float>> =
        listOf(voice, voice, voice, echo, voice, voice, voice, voice).map { it to loudReply }

    private fun utteredAfterSilence(processor: DuplexProcessor): Boolean =
        (1..endFrames).flatMap { processor.stepFrame(frame(0)) }.any { it is DuplexEvent.UtteranceReady }

    private fun speakingProcessor(): DuplexProcessor = DuplexProcessor().also { it.setSpeaking(true) }

    private fun assertWordInterrupts(processor: DuplexProcessor, voice: Int, echo: Int) {
        val frames = framesToBargeIn(processor, word(voice, echo))
        assertTrue("interrupted after $frames frames", frames != null && frames <= 8)
    }

    @Test
    fun aWordInterruptsOnHeadphonesWithin160ms() {
        val processor = speakingProcessor()
        assertNull(framesToBargeIn(processor, steady(120, 30)))
        assertWordInterrupts(processor, 1200, 120)
    }

    @Test
    fun aWordInterruptsOverThePhoneSpeakerAndIsCaptured() {
        val processor = speakingProcessor()
        assertNull(framesToBargeIn(processor, steady(900, 100)))
        assertWordInterrupts(processor, 2200, 900)
        repeat(10) { processor.stepFrame(frame(2200)) }
        assertTrue(utteredAfterSilence(processor))
    }

    @Test
    fun delayedSyllablesOfTheReplyNeverInterruptIt() {
        val playing = { index: Int -> index >= 0 && index % 11 < 8 }
        val echo = List(250) { index ->
            (if (playing(index - 8)) 900 else 100) to (if (playing(index)) loudReply else 0f)
        }
        assertNull(framesToBargeIn(speakingProcessor(), echo))
    }

    @Test
    fun aSoftVoiceInterruptsWhileTheReplyPauses() {
        val processor = speakingProcessor()
        assertNull(framesToBargeIn(processor, steady(900, 40) + steady(100, 10, 0f)))
        assertEquals(6, framesToBargeIn(processor, steady(800, 10, 0f)))
    }

    @Test
    fun aReplyThatStartsOverTheUserStopsOnTheNextFrame() {
        val processor = DuplexProcessor()
        repeat(15) { processor.stepFrame(frame(4000)) }
        processor.setSpeaking(true)
        assertEquals(1, framesToBargeIn(processor, steady(4000, 1)))
        assertNull(framesToBargeIn(processor, steady(4000, 10)))
        assertTrue(utteredAfterSilence(processor))
    }

    @Test
    fun softAttemptsNeverPushTheGateOutOfReach() {
        val processor = speakingProcessor()
        assertNull(framesToBargeIn(processor, steady(900, 40)))
        repeat(20) { assertNull(framesToBargeIn(processor, steady(1200, 4) + steady(900, 6))) }
        assertWordInterrupts(processor, 2200, 900)
    }

    @Test
    fun unpluggingHeadphonesCutsAtMostOneReply() {
        val midReply = speakingProcessor()
        assertNull(framesToBargeIn(midReply, steady(120, 40)))
        assertNotNull(framesToBargeIn(midReply, steady(900, 100)))
        utteredAfterSilence(midReply)
        midReply.setSpeaking(true)
        assertNull(framesToBargeIn(midReply, steady(900, 100)))

        val betweenReplies = speakingProcessor()
        assertNull(framesToBargeIn(betweenReplies, steady(120, 40)))
        betweenReplies.setSpeaking(false)
        betweenReplies.setSpeaking(true)
        assertNotNull(framesToBargeIn(betweenReplies, steady(900, 100)))
        utteredAfterSilence(betweenReplies)
        betweenReplies.setSpeaking(true)
        assertNull(framesToBargeIn(betweenReplies, steady(900, 100)))
    }

    @Test
    fun bargeInRollsBackToTheGainFromBeforeTheReply() {
        val processor = speakingProcessor()
        assertNull(framesToBargeIn(processor, steady(2100, 40)))
        processor.setSpeaking(false)

        processor.setSpeaking(true)
        assertNull(framesToBargeIn(processor, steady(120, 40)))
        assertNotNull(framesToBargeIn(processor, steady(5000, 8)))
        utteredAfterSilence(processor)

        processor.setSpeaking(true)
        assertNull(framesToBargeIn(processor, steady(2600, 100)))
    }

    @Test
    fun playbackLevelsFollowWhatIsPlayingNow() {
        val quiet = ByteArray(960)
        val loud = ByteArray(960) { index -> (if (index % 2 == 0) 4000 else 4000 shr 8).toByte() }
        val levels = PlaybackLevels(quiet + loud + loud.copyOf(100))
        assertEquals(0f, levels.rmsAt(0), 0f)
        assertEquals(0f, levels.rmsAt(479), 0f)
        assertEquals(4000f, levels.rmsAt(480), 0.5f)
        assertEquals(4000f, levels.rmsAt(960), 0.5f)
        assertEquals(0f, levels.rmsAt(1440), 0f)
        assertEquals(0f, PlaybackLevels(ByteArray(0)).rmsAt(0), 0f)
    }
}
