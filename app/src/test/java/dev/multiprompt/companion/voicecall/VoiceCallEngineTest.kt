package dev.multiprompt.companion.voicecall

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val END_FRAMES = CALL_SILENCE_END_MS / FRAME_MS

class VoiceCallEngineTest {
    @Test
    fun callPhaseTransitionsAreExplicitAndGuarded() {
        var phase = VoiceCallPhase.OFF
        assertFalse(phase.isActive)
        phase = phase.startThinking()
        assertEquals(VoiceCallPhase.OFF, phase)
        phase = phase.startSpeaking()
        assertEquals(VoiceCallPhase.OFF, phase)
        phase = phase.bargeIn()
        assertEquals(VoiceCallPhase.OFF, phase)
        phase = phase.finishSpeaking()
        assertEquals(VoiceCallPhase.OFF, phase)

        phase = phase.start()
        assertEquals(VoiceCallPhase.LISTENING, phase)
        assertTrue(phase.isActive)
        phase = phase.startThinking()
        assertEquals(VoiceCallPhase.THINKING, phase)
        phase = phase.startThinking()
        assertEquals(VoiceCallPhase.THINKING, phase)
        phase = phase.startSpeaking()
        assertEquals(VoiceCallPhase.SPEAKING, phase)
        phase = phase.start()
        assertEquals(VoiceCallPhase.SPEAKING, phase)
        phase = phase.bargeIn()
        assertEquals(VoiceCallPhase.LISTENING, phase)
        phase = phase.bargeIn()
        assertEquals(VoiceCallPhase.LISTENING, phase)
        phase = phase.startThinking()
        phase = phase.startSpeaking()
        phase = phase.finishSpeaking()
        assertEquals(VoiceCallPhase.LISTENING, phase)
        phase = phase.end()
        assertEquals(VoiceCallPhase.OFF, phase)
        assertFalse(phase.isActive)
    }

    @Test
    fun voiceSpeedCyclesLabelsAndDefaults() {
        assertEquals(VoiceSpeed.S100, VoiceSpeed.fromId(null))
        assertEquals(VoiceSpeed.S100, VoiceSpeed.fromId("unknown"))
        assertEquals(VoiceSpeed.S140, VoiceSpeed.fromId("s140"))
        assertEquals("1x", VoiceSpeed.S100.label)
        assertEquals("1.25x", VoiceSpeed.S125.label)
        assertEquals("1.4x", VoiceSpeed.S140.label)
        assertEquals("1.5x", VoiceSpeed.S150.label)
        assertEquals("1.0", VoiceSpeed.S100.queryValue)
        assertEquals("1.25", VoiceSpeed.S125.queryValue)
        assertEquals("1.4", VoiceSpeed.S140.queryValue)
        assertEquals("1.5", VoiceSpeed.S150.queryValue)
        assertEquals(VoiceSpeed.S125, VoiceSpeed.S100.next())
        assertEquals(VoiceSpeed.S140, VoiceSpeed.S125.next())
        assertEquals(VoiceSpeed.S150, VoiceSpeed.S140.next())
        assertEquals(VoiceSpeed.S100, VoiceSpeed.S150.next())
        assertEquals("s150", VoiceSpeed.S150.id)
    }

    @Test
    fun uiStateHelpersDescribePhaseAndUserTurns() {
        assertEquals("", VoiceCallUiState().phaseText)
        assertFalse(VoiceCallUiState().isActive)
        assertEquals("Listening", VoiceCallUiState(phase = VoiceCallPhase.LISTENING).phaseText)
        assertEquals("Thinking…", VoiceCallUiState(phase = VoiceCallPhase.THINKING).phaseText)
        assertEquals("Speaking", VoiceCallUiState(phase = VoiceCallPhase.SPEAKING).phaseText)
        assertEquals("Muted", VoiceCallUiState(phase = VoiceCallPhase.SPEAKING, muted = true).phaseText)
        assertFalse(VoiceCallUiState().hasUserTurns)
        assertFalse(VoiceCallUiState(turns = listOf(VoiceCallTurn(VoiceTurnRole.USER, "   "))).hasUserTurns)
        assertTrue(
            VoiceCallUiState(turns = listOf(VoiceCallTurn(VoiceTurnRole.USER, "Hello"))).hasUserTurns
        )
    }

    @Test
    fun speechCleanupStripsMarkupCodeLinksUrlsAndToolLines() {
        val raw = "## Plan\n- Use `cargo test` **now**\n```rust\nfn main() {}\n```\n" +
            "See [the docs](https://example.com/docs) or https://example.com/raw.\n" +
            "Bash(ls -la)\nRead(src/main.rs)\nDone!"
        val spoken = VoiceCallPrompt.prepareForSpeech(raw)
        assertTrue(spoken.contains("Plan"))
        assertTrue(spoken.contains("Use cargo test now"))
        assertTrue(spoken.contains("See the docs or."))
        assertTrue(spoken.contains("Done!"))
        assertFalse(spoken.contains("```"))
        assertFalse(spoken.contains("fn main"))
        assertFalse(spoken.contains("Bash("))
        assertFalse(spoken.contains("Read("))
        assertFalse(spoken.contains("http"))
        assertFalse(spoken.contains('*'))
        assertFalse(spoken.contains('`'))
        assertFalse(spoken.contains('#'))

        assertEquals("bold text", VoiceCallPrompt.prepareForSpeech("__bold__ text"))
        assertEquals("Before after", VoiceCallPrompt.prepareForSpeech("Before ```code``` after"))
        assertEquals("Too many spaces here", VoiceCallPrompt.prepareForSpeech("  Too   many\n\nspaces\there  "))
        assertEquals("First item Second item", VoiceCallPrompt.prepareForSpeech("1. First item\n2) Second item"))
        assertEquals("Diagram", VoiceCallPrompt.prepareForSpeech("![Diagram](https://x.test/a.png)"))
    }

    @Test
    fun speechCleanupCapsLongRepliesAtSentenceThenWordBoundary() {
        val long = "This is a sentence. ".repeat(60)
        val spoken = VoiceCallPrompt.prepareForSpeech(long)
        assertTrue(spoken.length <= VoiceCallPrompt.SPEECH_MAX_CHARS)
        assertTrue(spoken.endsWith("."))
        assertTrue(spoken.startsWith("This is a sentence."))

        val noPeriods = "word ".repeat(200)
        val wordCapped = VoiceCallPrompt.prepareForSpeech(noPeriods)
        assertTrue(wordCapped.length <= VoiceCallPrompt.SPEECH_MAX_CHARS)
        assertTrue(wordCapped.endsWith("word"))
    }

    @Test
    fun promptIncludesTargetContextActionsAndUtterance() {
        val target = VoiceSessionContext(
            id = "sess-1",
            title = "Release train",
            working = true,
            unread = false,
            recentMessages = listOf("User" to "Ship the fix?"),
        )
        val other = VoiceSessionContext(
            id = "sess-2",
            title = "Design review",
            working = false,
            unread = true,
        )
        val history = listOf(
            VoiceCallTurn(VoiceTurnRole.USER, "What is the status?", "Release train")
        )
        val prompt = VoiceCallPrompt.buildPrompt(target, listOf(other), history, "Send an update")
        assertTrue(prompt.contains("1-3 short plain spoken sentences"))
        assertTrue(prompt.contains("Release train"))
        assertTrue(prompt.contains("sess-1"))
        assertTrue(prompt.contains("working"))
        assertTrue(prompt.contains("Ship the fix?"))
        assertTrue(prompt.contains("Design review"))
        assertTrue(prompt.contains("sess-2"))
        assertTrue(prompt.contains("unread"))
        assertTrue(prompt.contains("What is the status?"))
        assertTrue(prompt.contains("ACTION: SEND_TO_SESSION <session_id> | <message>"))
        assertTrue(prompt.contains("ACTION: SWITCH_SESSION <session_id>"))
        assertTrue(prompt.contains("ACTION: HANDOFF_TO_MAIN | <summary>"))
        assertTrue(prompt.contains("reply with only [[WAIT]]"))
        assertTrue(prompt.contains("strictly read-only file and search tools (Read, Grep, Glob)"))
        assertTrue(prompt.contains("only when the user wants to edit code, run commands or builds"))
        assertTrue(prompt.endsWith("User: Send an update\nAssistant: "))

        val emptyPrompt = VoiceCallPrompt.buildPrompt(
            VoiceSessionContext(id = "sess-1", title = "Solo", working = false, unread = false),
            emptyList(),
            emptyList(),
            "Hello",
        )
        assertTrue(emptyPrompt.contains("Recent messages in target session: none."))
        assertTrue(emptyPrompt.contains("Other sessions: none."))
        assertTrue(emptyPrompt.contains("Call history: none."))
    }

    @Test
    fun replyParserExtractsActionsAndIgnoresMalformedLines() {
        val parsed = VoiceCallPrompt.parseReply(
            "Sure, I can do that.\n" +
                "action: send_to_session sess-2 | Please check the build\n" +
                "ACTION: SWITCH_SESSION sess-3\n" +
                "ACTION: HANDOFF_TO_MAIN | Deploy is green"
        )
        assertEquals("Sure, I can do that.", parsed.spoken)
        assertEquals(
            listOf(
                VoiceCallAction.SendToSession("sess-2", "Please check the build"),
                VoiceCallAction.SwitchSession("sess-3"),
                VoiceCallAction.HandoffToMain("Deploy is green"),
            ),
            parsed.actions,
        )

        val compact = VoiceCallPrompt.parseReply(
            "**On it.**\naction: switch_session abc\nACTION: HANDOFF_TO_MAIN|ready"
        )
        assertEquals("On it.", compact.spoken)
        assertEquals(
            listOf(
                VoiceCallAction.SwitchSession("abc"),
                VoiceCallAction.HandoffToMain("ready"),
            ),
            compact.actions,
        )

        val malformed = VoiceCallPrompt.parseReply(
            "Hello there.\nACTION:\nACTION: NOPE\nACTION: SEND_TO_SESSION only-id\n" +
                "ACTION: SEND_TO_SESSION id |\nACTION: SWITCH_SESSION\nACTION: HANDOFF_TO_MAIN\nStill here."
        )
        assertEquals("Hello there. Still here.", malformed.spoken)
        assertTrue(malformed.actions.isEmpty())
    }

    @Test
    fun handoffFormatterRequiresUserTurnsAndCapturesDecisions() {
        val agentOnly = listOf(
            VoiceCallTurn(VoiceTurnRole.AGENT, "Ready."),
            VoiceCallTurn(VoiceTurnRole.SYSTEM, "Call started."),
        )
        assertNull(VoiceCallPrompt.formatCallHandoff("Release train", agentOnly))
        assertNull(VoiceCallPrompt.formatCallHandoff("Release train", listOf(VoiceCallTurn(VoiceTurnRole.USER, "   "))))

        val turns = listOf(
            VoiceCallTurn(VoiceTurnRole.SYSTEM, "Call started."),
            VoiceCallTurn(VoiceTurnRole.USER, "Please check the deploy"),
            VoiceCallTurn(VoiceTurnRole.AGENT, "The deploy is green."),
            VoiceCallTurn(VoiceTurnRole.USER, "Send it to the team"),
        )
        val summary = VoiceCallPrompt.formatCallHandoff("Release train", turns)
        assertTrue(summary != null)
        assertTrue(summary!!.startsWith("From our call: "))
        assertTrue(summary.contains("Topic: Release train"))
        assertTrue(summary.contains("User asked: Please check the deploy"))
        assertTrue(summary.contains("Agent confirmed: The deploy is green."))
        assertTrue(summary.contains("User asked: Send it to the team"))
        assertFalse(summary.contains("Call started."))
    }

    @Test
    fun noiseFloorAndTtsEchoPeakLearnAndHold() {
        val floor = NoiseFloor()
        repeat(500) { floor.step(200f) }
        assertTrue(floor.value > 160f && floor.value < 200f)
        floor.step(20_000f)
        assertTrue(floor.value < 250f)
        repeat(30) { floor.step(50f) }
        assertTrue(floor.value < 100f)

        val tts = TtsEchoPeak()
        tts.step(1200f, 500f)
        assertTrue(tts.value > 700f)
        for (i in 1 until TTS_ECHO_LEARN_FRAMES) tts.step(1200f, 2.5f * tts.value)
        val learned = tts.value
        assertTrue(learned > 1150f && learned < 1250f)
        tts.step(20_000f, 2.5f * tts.value)
        assertEquals(learned, tts.value, 0f)
    }

    @Test
    fun bargeInThresholdUsesEchoGateAecAndEarlyBoost() {
        assertEquals(800f, bargeInThreshold(100f, 200f, true, AecState.ON, 0), 0.001f)
        assertEquals(1250f, bargeInThreshold(100f, 500f, true, AecState.ABSENT, 500), 0.001f)
        assertEquals(300f, bargeInThreshold(100f, 200f, false, AecState.ON, 0), 0.001f)
        assertEquals(1250f, bargeInThreshold(100f, 500f, true, AecState.ON, 400), 0.001f)

        assertEquals(900f, bargeInThreshold(300f, 500f, true, AecState.ON, 500), 0.001f)
        assertEquals(1250f, bargeInThreshold(300f, 500f, true, AecState.UNKNOWN, 500), 0.001f)
        assertEquals(1440f, bargeInThreshold(300f, 500f, true, AecState.ON, 100), 0.001f)
        assertEquals(900f, bargeInThreshold(300f, 500f, true, AecState.ON, 400), 0.001f)
    }

    @Test
    fun onsetDetectorWaits120msAndIgnoresKeyClicks() {
        val onset = OnsetDetector()
        assertFalse(onset.step(3000f, 20, 500f, 100, false))
        repeat(5) { assertFalse(onset.step(3000f, 20, 500f, 500, false)) }
        assertFalse(onset.step(0f, 20, 500f, 500, false))
        assertTrue(onset.step(3000f, 20, 500f, 500, false))
        assertFalse(onset.step(3000f, 20, 500f, 500, false))

        val gap = OnsetDetector()
        repeat(5) { assertFalse(gap.step(3000f, 20, 500f, 500, false)) }
        assertFalse(gap.step(0f, 20, 500f, 500, false))
        assertFalse(gap.step(0f, 20, 500f, 500, false))
        assertFalse(gap.step(3000f, 20, 500f, 500, false))

        val continuous = OnsetDetector()
        repeat(5) { assertFalse(continuous.step(3000f, 20, 500f, 500, true)) }
        assertFalse(continuous.step(0f, 20, 500f, 500, true))
        assertFalse(continuous.step(3000f, 20, 500f, 500, true))
    }

    @Test
    fun prerollWrapsAndReturnsRecentPcmBytes() {
        val roll = PreRoll()
        roll.append(ShortArray(9600) { 1.toShort() })
        roll.append(shortArrayOf(2, 3))
        val out = roll.copyLastMs(200)
        assertEquals(3200, out.size)
        assertArrayEquals(shortArrayOf(1, 1, 2, 3), out.copyOfRange(out.size - 4, out.size))
        val bytes = roll.copyLastPcmBytes(1)
        assertEquals(32, bytes.size)
        assertArrayEquals(byteArrayOf(2, 0, 3, 0), bytes.copyOfRange(28, 32))

        val wrapped = PreRoll()
        wrapped.append(ShortArray(9600) { 7.toShort() })
        wrapped.append(ShortArray(9600) { 9.toShort() })
        val all = wrapped.copyLastMs(600)
        assertEquals(9600, all.size)
        assertTrue(all.all { it.toInt() == 9 })

        val short = PreRoll()
        short.append(ShortArray(100) { 4.toShort() })
        assertEquals(100, short.copyLastMs(600).size)
        assertEquals(0, short.copyLastMs(0).size)
    }

    @Test
    fun utteranceTrackerHandlesSilenceMinSpeechAndMaxLength() {
        val tracker = CallUtteranceTracker()
        assertFalse(tracker.isOpen)
        assertNull(tracker.step(2000f, 500f, 100))

        tracker.open()
        assertTrue(tracker.isOpen)
        assertNull(tracker.step(2000f, 500f, 120))
        assertNull(tracker.step(0f, 500f, CALL_SILENCE_END_MS - 1))
        assertEquals(false, tracker.step(0f, 500f, 1))
        assertFalse(tracker.isOpen)
        assertNull(tracker.step(2000f, 500f, 100))

        tracker.open()
        assertNull(tracker.step(2000f, 500f, 120))
        assertNull(tracker.step(0f, 500f, CALL_SILENCE_END_MS - 100))
        assertNull(tracker.step(2000f, 500f, 120))
        assertEquals(true, tracker.step(0f, 500f, CALL_SILENCE_END_MS))

        tracker.open()
        assertEquals(false, tracker.step(0f, 500f, CALL_SILENCE_END_MS))

        tracker.open()
        assertEquals(true, tracker.step(2000f, 500f, CALL_MAX_UTTERANCE_MS))

        tracker.open()
        assertEquals(false, tracker.step(0f, 500f, CALL_MAX_UTTERANCE_MS))
    }

    @Test
    fun audioLevelMapsRmsToMeter() {
        assertEquals(0f, audioLevel(0f), 0f)
        assertEquals(0f, audioLevel(179f), 0f)
        assertEquals(0.08f, audioLevel(180f), 0.0001f)
        assertTrue(audioLevel(1000f) in 0.4f..0.95f)
        assertEquals(1f, audioLevel(4000f), 0f)
        assertEquals(1f, audioLevel(30000f), 0f)
    }

    @Test
    fun bargeInFiresDuringPlaybackAndKeepsPreroll() {
        val processor = DuplexProcessor()
        processor.setSpeaking(true)
        val echoSignals = feed(processor, 500, 30)
        assertFalse(echoSignals.any { it is DuplexEvent.BargeIn })

        var bargeIn = false
        repeat(12) {
            val signals = processor.stepFrame(frame(6000))
            if (signals.any { it is DuplexEvent.BargeIn }) bargeIn = true
        }
        assertTrue("loud speech during TTS playback must barge in", bargeIn)

        var uttered: ByteArray? = null
        repeat(END_FRAMES) {
            val signals = processor.stepFrame(frame(0))
            signals.filterIsInstance<DuplexEvent.UtteranceReady>().firstOrNull()?.let { uttered = it.pcm }
        }
        val pcm = uttered ?: throw AssertionError("barge-in speech must be transcribed")
        assertEquals(500, pcm16(pcm, 0))
        var containsLoud = false
        for (index in 0 until pcm.size / 2) if (pcm16(pcm, index * 2) == 6000) containsLoud = true
        assertTrue(containsLoud)
    }

    @Test
    fun quietRoomNoiseAndTtsEchoDoNotTrigger() {
        val processor = DuplexProcessor()
        processor.setSpeaking(true)
        val signals = mutableListOf<DuplexEvent>()
        signals.addAll(feed(processor, 300, 30))
        signals.addAll(feed(processor, 120, 30))
        signals.addAll(feed(processor, 0, END_FRAMES + 10))
        assertFalse(signals.any { it is DuplexEvent.BargeIn })
        assertFalse(signals.any { it is DuplexEvent.UtteranceReady })
    }

    @Test
    fun keyPressSuppressesOnsetFor400ms() {
        val processor = DuplexProcessor()
        processor.noteKeyPress()
        feed(processor, 4000, 19)
        val signals = feed(processor, 0, END_FRAMES + 10)
        assertFalse(signals.any { it is DuplexEvent.UtteranceReady })

        feed(processor, 4000, 24)
        val after = feed(processor, 0, END_FRAMES)
        assertTrue(after.any { it is DuplexEvent.UtteranceReady })
    }

    @Test
    fun utteranceNeedsTheFullSilenceWindowAndDiscardsShortClicks() {
        val processor = DuplexProcessor()
        feed(processor, 4000, 12)
        val signals = mutableListOf<DuplexEvent>()
        repeat(END_FRAMES - 1) {
            signals.addAll(processor.stepFrame(frame(0)))
            assertFalse(signals.any { it is DuplexEvent.UtteranceReady })
        }
        val last = processor.stepFrame(frame(0))
        assertTrue(last.any { it is DuplexEvent.UtteranceReady })

        val short = DuplexProcessor()
        feed(short, 4000, 9)
        val shortSignals = feed(short, 0, END_FRAMES + 10)
        assertFalse(shortSignals.any { it is DuplexEvent.UtteranceReady })

        val click = DuplexProcessor()
        feed(click, 4000, 5)
        val clickSignals = feed(click, 0, END_FRAMES + 10)
        assertFalse(clickSignals.any { it is DuplexEvent.UtteranceReady })
    }

    @Test
    fun mutingEmitsZeroLevelAndDiscardsSpeech() {
        val processor = DuplexProcessor()
        feed(processor, 4000, 10)
        val active = processor.stepFrame(frame(4000))
        assertTrue(active.any { it is DuplexEvent.Level && it.value > 0f })
        processor.setMuted(true)
        val muted = processor.stepFrame(frame(4000))
        assertEquals(listOf(DuplexEvent.Level(0f)), muted)
        assertTrue(processor.stepFrame(frame(4000)).isEmpty())
        assertTrue(feed(processor, 4000, 60).isEmpty())
        val silence = feed(processor, 0, END_FRAMES + 10)
        assertFalse(silence.any { it is DuplexEvent.UtteranceReady || it is DuplexEvent.BargeIn })

        val speaking = DuplexProcessor()
        speaking.setSpeaking(true)
        speaking.setMuted(true)
        assertTrue(feed(speaking, 6000, 30).isEmpty())
    }

    @Test
    fun transcriptEchoMatchingUsesCaseInsensitiveThreeWordOverlap() {
        assertTrue(transcriptEchoesSpokenText("Hello, this is THE reply.", "Hello this is the reply"))
        assertFalse(transcriptEchoesSpokenText("yes stop that", "Hello this is the reply"))
        assertFalse(transcriptEchoesSpokenText("two words", "two words"))
        assertTrue(transcriptEchoesSpokenText("MÜNCHEN IST SCHÖN", "münchen ist schön"))
        assertFalse(transcriptEchoesSpokenText("MÜNCHEN IST SCHÖN", "ganz andere worte hier"))
        val spoken = " ".repeat(10_000) + "words near the very end of this long reply"
        assertTrue(transcriptEchoesSpokenText("words near the very end", spoken))
    }

    @Test
    fun stripEchoPrefixRemovesLeadingEchoedWordsOnly() {
        assertEquals("please wait", stripEchoPrefix("This is the reply, please wait", "This is the reply"))
        assertEquals("", stripEchoPrefix("Hello, this is THE reply.", "Hello this is the reply"))
        assertEquals("two words", stripEchoPrefix("two words", "two words"))
        assertEquals("Something else entirely", stripEchoPrefix("Something else entirely", "Nothing matches here"))
    }

    @Test
    fun voiceAgentModelCyclesAndDefaults() {
        val opus = VoiceAgentModel.OPUS_MEDIUM
        val sonnet = VoiceAgentModel.SONNET_LOW
        assertEquals(listOf(opus, sonnet), VoiceAgentModel.entries.toList())
        assertEquals(
            listOf("opus_medium", "Opus 5.6 Medium", "opus", "medium"),
            listOf(opus.id, opus.label, opus.wireModel, opus.wireEffort),
        )
        assertEquals(
            listOf("sonnet_low", "Sonnet 5.6 Low", "sonnet", "low"),
            listOf(sonnet.id, sonnet.label, sonnet.wireModel, sonnet.wireEffort),
        )
        assertEquals(sonnet, opus.next())
        assertEquals(opus, sonnet.next())
        for (model in VoiceAgentModel.entries) assertEquals(model, VoiceAgentModel.fromId(model.id))
        assertEquals(opus, VoiceAgentModel.fromId(null))
        assertEquals(opus, VoiceAgentModel.fromId("unknown"))
        assertEquals(opus, VoiceCallUiState().agentModel)
    }

    @Test
    fun voiceTurnPaceCyclesLabelsAndDefaults() {
        assertEquals(VoiceTurnPace.BALANCED, VoiceTurnPace.fromId(null))
        assertEquals(VoiceTurnPace.BALANCED, VoiceTurnPace.fromId("unknown"))
        for (pace in VoiceTurnPace.entries) assertEquals(pace, VoiceTurnPace.fromId(pace.id))
        assertEquals(listOf("snappy", "balanced", "patient"), VoiceTurnPace.entries.map { it.id })
        assertEquals(listOf("Snappy", "Balanced", "Patient"), VoiceTurnPace.entries.map { it.label })
        assertEquals(VoiceTurnPace.BALANCED, VoiceTurnPace.SNAPPY.next())
        assertEquals(VoiceTurnPace.PATIENT, VoiceTurnPace.BALANCED.next())
        assertEquals(VoiceTurnPace.SNAPPY, VoiceTurnPace.PATIENT.next())
        assertEquals(VoiceTurnPace.BALANCED, VoiceCallUiState().turnPace)
    }

    @Test
    fun eachPaceWaitsLongerOnceTheTurnHoldsThreeSecondsOfSpeech() {
        val windows = listOf(
            Triple(VoiceTurnPace.SNAPPY, 750, 1_050),
            Triple(VoiceTurnPace.BALANCED, 1_200, 1_650),
            Triple(VoiceTurnPace.PATIENT, 1_700, 2_300),
        )
        for ((pace, base, extended) in windows) {
            for ((speechMs, silenceMs) in listOf(2_999 to base, 3_000 to extended)) {
                val label = "$pace after $speechMs ms of speech"
                val tracker = CallUtteranceTracker()
                tracker.open()
                assertNull(label, tracker.step(2000f, 500f, speechMs, pace))
                assertNull(label, tracker.step(0f, 500f, silenceMs - 1, pace))
                assertEquals(label, true, tracker.step(0f, 500f, 1, pace))
            }
        }
    }

    @Test
    fun balancedPaceKeepsTheTurnOpenThroughThinkingPauses() {
        val processor = DuplexProcessor()
        feed(processor, 4000, 20)
        assertFalse(uttered(feed(processor, 0, 45)))
        assertFalse(uttered(feed(processor, 4000, 20)))
        assertTrue(uttered(feed(processor, 0, END_FRAMES)))

        val long = DuplexProcessor()
        assertFalse(uttered(feed(long, 4000, 160)))
        assertFalse(uttered(feed(long, 0, 70)))
        assertTrue(uttered(feed(long, 0, 13)))
    }

    @Test
    fun turnPaceChangesApplyToTheLiveCall() {
        val processor = DuplexProcessor(turnPace = VoiceTurnPace.SNAPPY)
        feed(processor, 4000, 20)
        assertTrue(uttered(feed(processor, 0, 38)))

        processor.setTurnPace(VoiceTurnPace.PATIENT)
        feed(processor, 4000, 20)
        assertFalse(uttered(feed(processor, 0, 84)))
        assertTrue(uttered(feed(processor, 0, 1)))
    }

    @Test
    fun speechActivityBracketsEveryTurnEvenDiscardedOnes() {
        for (loudFrames in listOf(20, 9)) {
            val processor = DuplexProcessor()
            val started = feed(processor, 4000, loudFrames).filterIsInstance<DuplexEvent.SpeechActive>()
            assertEquals(listOf(DuplexEvent.SpeechActive(true)), started)
            val ended = feed(processor, 0, END_FRAMES).filterIsInstance<DuplexEvent.SpeechActive>()
            assertEquals(listOf(DuplexEvent.SpeechActive(false)), ended)
        }
    }

    @Test
    fun unfinishedAndFillerUtterancesAreRecognized() {
        for (filler in listOf("um", "Um...", "UH,", "uh, well", "Hmm.", "um?")) {
            assertTrue(filler, isPureFiller(filler))
            assertTrue(filler, looksIncompleteUtterance(filler))
        }
        for (text in listOf("", "yes", "um okay", "um uh er")) assertFalse(text, isPureFiller(text))
        val unfinished = listOf(
            "I was thinking we should maybe and",
            "Let's do it because.",
            "The first one,",
            "So the plan is...",
            "So the plan is…",
            "Move it to —",
            "Then we -",
        )
        for (text in unfinished) assertTrue(text, looksIncompleteUtterance(text))
        val finished = listOf("", "Tell Beta to run the tests", "What is Gamma working on?", "Come on!", "Ship it.")
        for (text in finished) assertFalse(text, looksIncompleteUtterance(text))
    }

    @Test
    fun stitchingJoinsTwoHalvesWithOneSpace() {
        val cases = listOf(
            Triple("we should maybe and", "switch to Beta", "we should maybe and switch to Beta"),
            Triple(" So the plan is... ", " ship it ", "So the plan is ship it"),
            Triple("The first one, -", "not the second", "The first one not the second"),
            Triple("Ship it.", "Then tell Beta.", "Ship it. Then tell Beta."),
            Triple("...", "go", "go"),
            Triple("", "go", "go"),
            Triple("Wait...", "", "Wait..."),
        )
        for ((first, second, joined) in cases) assertEquals(joined, stitchContinuation(first, second))
    }

    @Test
    fun waitMarkerIsNeverSpoken() {
        for (raw in listOf("[[WAIT]]", "\n  [[WAIT]]  \n", "`[[WAIT]]`")) {
            val parsed = VoiceCallPrompt.parseReply(raw)
            assertTrue(raw, parsed.waitForUser)
            assertEquals("", parsed.spoken)
            assertTrue(raw, parsed.actions.isEmpty())
        }
        val mixed = VoiceCallPrompt.parseReply("Take your time.\n[[WAIT]]")
        assertTrue(mixed.waitForUser)
        assertEquals("Take your time.", mixed.spoken)
        assertFalse(VoiceCallPrompt.parseReply("Please wait.").waitForUser)
    }

    private fun uttered(signals: List<DuplexEvent>): Boolean = signals.any { it is DuplexEvent.UtteranceReady }

    private fun frame(amplitude: Int): ByteArray {
        val bytes = ByteArray(FRAME_BYTES)
        val sample = amplitude.toShort().toInt()
        for (index in 0 until FRAME_SAMPLES) {
            bytes[2 * index] = (sample and 0xFF).toByte()
            bytes[2 * index + 1] = ((sample shr 8) and 0xFF).toByte()
        }
        return bytes
    }

    private fun feed(processor: DuplexProcessor, amplitude: Int, frames: Int): List<DuplexEvent> {
        val pcm = frame(amplitude)
        val signals = mutableListOf<DuplexEvent>()
        repeat(frames) { signals.addAll(processor.stepFrame(pcm)) }
        return signals
    }

    private fun pcm16(bytes: ByteArray, offset: Int): Int {
        val low = bytes[offset].toInt() and 0xFF
        val high = bytes[offset + 1].toInt()
        return ((high shl 8) or low).toShort().toInt()
    }
}
