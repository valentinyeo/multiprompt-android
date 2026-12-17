package dev.multiprompt.companion.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCallEngineTest {
    private fun reduce(state: VoiceCallUiState, vararg events: VoiceCallEvent): VoiceCallUiState =
        events.fold(state) { current, event -> VoiceCallMachine.reduce(current, event) }

    private val inChat = VoiceCallUiState(activeHostId = "h", activeSessionId = "s-1", activeSessionTitle = "Android release")

    @Test fun sendTagBecomesAnActionAndLeavesTheSpokenReply() {
        val (spoken, actions) = parseVoiceActions("Sure, sending it now. [[SEND: run the unit tests]]")
        assertEquals("Sure, sending it now.", spoken)
        assertEquals(listOf(VoiceCallAction.SendToSession("run the unit tests")), actions)
    }

    @Test fun switchAndHangupTagsParseCaseInsensitively() {
        assertEquals(
            "Switching over." to listOf(VoiceCallAction.SwitchSession("design lead")),
            parseVoiceActions("Switching over. [[switch: design lead]]"),
        )
        assertEquals("Bye for now." to listOf(VoiceCallAction.HangUp), parseVoiceActions("Bye for now. [[HANGUP]]"))
    }

    @Test fun multipleTagsKeepTheirOrderAndEmptyPayloadsAreDropped() {
        val (spoken, actions) = parseVoiceActions("[[SEND: ship it]] Done, and goodbye. [[SEND:   ]] [[HANGUP]]")
        assertEquals("Done, and goodbye.", spoken)
        assertEquals(listOf(VoiceCallAction.SendToSession("ship it"), VoiceCallAction.HangUp), actions)
    }

    @Test fun replyWithoutTagsHasNoActions() {
        assertEquals("The build is green." to emptyList<VoiceCallAction>(), parseVoiceActions("  The build   is green.  "))
    }

    @Test fun cleanForSpeechStripsMarkdownCodeLinksAndUrls() {
        val raw = "## Status\n- **Build** is `green`\n- See [the PR](https://example.com/pr/1)\n```kotlin\nval x = 1\n```\nDone https://example.com"
        assertEquals("Status. Build is green. See the PR. Done.", cleanForSpeech(raw))
    }

    @Test fun cleanForSpeechKeepsPlainSentencesAndNumbers() {
        assertEquals("It took 3.5 seconds, nice!", cleanForSpeech("It took 3.5 seconds, nice!"))
        assertEquals("First. Second.", cleanForSpeech("1. First\n2) Second"))
    }

    @Test fun cleanForSpeechDropsAnUnclosedCodeFence() {
        assertEquals("Here is the fix.", cleanForSpeech("Here is the fix.\n```\nrm -rf build"))
    }

    @Test fun cleanForSpeechCapsLongRepliesAtASentence() {
        val long = (1..80).joinToString(" ") { "Sentence number $it is here." }
        val spoken = cleanForSpeech(long)
        assertTrue(spoken.length <= 600)
        assertTrue(spoken.endsWith("."))
        assertTrue(spoken.startsWith("Sentence number 1 is here."))
    }

    @Test fun promptCarriesTheActiveChatCallHistoryAndSessions() {
        val prompt = buildVoiceTurnPrompt(
            sessionTitle = "Android release",
            sessionCwd = "/home/me/app",
            recentSessionMessages = listOf("user" to "Is CI green?", "assistant" to "Yes,\nall   checks pass."),
            callTurns = listOf(
                VoiceCallTurn(1, VoiceCallRole.USER, "How is it going?", timestampMs = 1),
                VoiceCallTurn(2, VoiceCallRole.ASSISTANT, "All good.", timestampMs = 2),
            ),
            spokenInput = "  Ship it  ",
            availableSessions = listOf("Design lead", "Hypertask backend"),
        )
        assertTrue(prompt.contains("1-3 short plain spoken sentences"))
        assertTrue(prompt.contains("Active chat: \"Android release\" in folder /home/me/app."))
        assertTrue(prompt.contains("- user: Is CI green?"))
        assertTrue(prompt.contains("- assistant: Yes, all checks pass."))
        assertTrue(prompt.contains("User: How is it going?\nYou: All good."))
        assertTrue(prompt.contains("- Design lead\n- Hypertask backend"))
        assertTrue(prompt.contains("[[SEND: message]]"))
        assertTrue(prompt.contains("[[SWITCH: chat name]]"))
        assertTrue(prompt.contains("[[HANGUP]]"))
        assertTrue(prompt.endsWith("User: Ship it\nYou:"))
    }

    @Test fun promptAfterASessionSwitchNamesTheNewChat() {
        val switched = reduce(
            reduce(inChat, VoiceCallEvent.Start, VoiceCallEvent.Connected),
            VoiceCallEvent.SessionChanged("h", "s-2", "Design lead", null, 5),
        )
        val prompt = buildVoiceTurnPrompt(
            switched.activeSessionTitle.orEmpty(), switched.activeSessionCwd, emptyList(), switched.turns, "What changed?", emptyList(),
        )
        assertTrue(prompt.contains("Active chat: \"Design lead\"."))
        assertTrue(prompt.contains("Note: Switched to Design lead"))
        assertTrue(prompt.contains("Recent messages in the active chat: none."))
        assertTrue(prompt.contains("Other open chats: none."))
    }

    @Test fun callWalksThroughEveryPhase() {
        var state = reduce(inChat, VoiceCallEvent.Start)
        assertEquals(VoiceCallPhase.CONNECTING, state.phase)
        state = reduce(state, VoiceCallEvent.Connected)
        assertEquals(VoiceCallPhase.LISTENING, state.phase)
        state = reduce(state, VoiceCallEvent.Partial("is the"))
        assertEquals("is the", state.partialTranscript)
        state = reduce(state, VoiceCallEvent.UserSaid("Is the build green?", 10))
        assertEquals(VoiceCallPhase.THINKING, state.phase)
        assertEquals("", state.partialTranscript)
        assertEquals(VoiceCallRole.USER, state.turns.last().role)
        assertEquals("Android release", state.turns.last().sessionTitle)
        state = reduce(state, VoiceCallEvent.Reply("Yes, it is green.", 20))
        assertEquals(VoiceCallPhase.SPEAKING, state.phase)
        assertEquals(VoiceCallTurn(2, VoiceCallRole.ASSISTANT, "Yes, it is green.", "Android release", 20), state.turns.last())
        state = reduce(state, VoiceCallEvent.BargeIn)
        assertEquals(VoiceCallPhase.LISTENING, state.phase)
        state = reduce(state, VoiceCallEvent.ToggleMute)
        assertEquals(VoiceCallPhase.MUTED, state.phase)
        assertTrue(state.muted)
        val ignored = reduce(state, VoiceCallEvent.UserSaid("not heard", 30), VoiceCallEvent.Partial("nope"))
        assertEquals(state, ignored)
        state = reduce(state, VoiceCallEvent.ToggleMute)
        assertEquals(VoiceCallPhase.LISTENING, state.phase)
        state = reduce(state, VoiceCallEvent.HangUp)
        assertEquals(VoiceCallPhase.IDLE, state.phase)
        assertFalse(state.phase.active)
    }

    @Test fun mutingWhileThinkingRestsInMutedAfterTheReply() {
        val state = reduce(
            inChat,
            VoiceCallEvent.Start, VoiceCallEvent.Connected, VoiceCallEvent.UserSaid("Hello", 1), VoiceCallEvent.ToggleMute,
        )
        assertEquals(VoiceCallPhase.THINKING, state.phase)
        assertEquals(VoiceCallPhase.SPEAKING, reduce(state, VoiceCallEvent.Reply("Hi", 2)).phase)
        assertEquals(VoiceCallPhase.MUTED, reduce(state, VoiceCallEvent.Reply("Hi", 2), VoiceCallEvent.SpeakingDone).phase)
        assertEquals(VoiceCallPhase.MUTED, reduce(state, VoiceCallEvent.Reply(" ", 2)).phase)
    }

    @Test fun failedTurnLeavesANoticeAndKeepsListening() {
        val state = reduce(
            inChat,
            VoiceCallEvent.Start, VoiceCallEvent.Connected, VoiceCallEvent.UserSaid("Hello", 1),
            VoiceCallEvent.TurnFailed("The voice agent took too long to answer", 2),
        )
        assertEquals(VoiceCallPhase.LISTENING, state.phase)
        assertEquals(VoiceCallRole.NOTICE, state.turns.last().role)
        assertEquals(listOf(1L, 2L), state.turns.map { it.id })
    }

    @Test fun fatalFailureShowsAnErrorAndRestartClearsIt() {
        val failed = reduce(inChat, VoiceCallEvent.Start, VoiceCallEvent.Failed("Deepgram rejected the API key", keyMissing = true))
        assertEquals(VoiceCallPhase.ERROR, failed.phase)
        assertTrue(failed.phase.active)
        assertEquals("Deepgram rejected the API key", failed.error)
        assertTrue(failed.keyMissing)
        val restarted = reduce(failed, VoiceCallEvent.Start)
        assertEquals(VoiceCallPhase.CONNECTING, restarted.phase)
        assertNull(restarted.error)
        assertFalse(restarted.keyMissing)
    }

    @Test fun startDuringACallChangesNothing() {
        val live = reduce(inChat, VoiceCallEvent.Start, VoiceCallEvent.Connected, VoiceCallEvent.UserSaid("Hi", 1))
        assertEquals(live, reduce(live, VoiceCallEvent.Start))
    }

    @Test fun sessionSwitchDuringACallAddsANoticeButTheFirstPickDoesNot() {
        val idle = VoiceCallUiState()
        val picked = reduce(idle, VoiceCallEvent.SessionChanged("h", "s-1", "Android release", "/app", 1))
        assertTrue(picked.turns.isEmpty())
        val live = reduce(picked, VoiceCallEvent.Start, VoiceCallEvent.Connected)
        val same = reduce(live, VoiceCallEvent.SessionChanged("h", "s-1", "Android release", "/app", 2))
        assertTrue(same.turns.isEmpty())
        val switched = reduce(live, VoiceCallEvent.SessionChanged("h", "s-2", "Design lead", null, 3))
        assertEquals("s-2", switched.activeSessionId)
        assertEquals(VoiceCallPhase.LISTENING, switched.phase)
        assertEquals(VoiceCallTurn(1, VoiceCallRole.NOTICE, "Switched to Design lead", "Design lead", 3), switched.turns.single())
    }

    @Test fun drawerAndSettingsAreExclusive() {
        val drawer = reduce(inChat, VoiceCallEvent.ToggleDrawer)
        assertTrue(drawer.drawerOpen)
        val settings = reduce(drawer, VoiceCallEvent.ToggleSettings)
        assertTrue(settings.settingsOpen)
        assertFalse(settings.drawerOpen)
        assertFalse(reduce(settings, VoiceCallEvent.ToggleSettings).settingsOpen)
    }

    @Test fun voicesAndSpeedsMatchTheDesktop() {
        assertEquals(listOf("aura-2-thalia-en", "aura-2-apollo-en", "aura-2-helena-en", "aura-2-orion-en"), VoiceCallVoice.entries.map { it.id })
        assertEquals(VoiceCallVoice.THALIA, VoiceCallVoice.fromId("unknown"))
        assertEquals(listOf(0.85f, 1.0f, 1.15f, 1.3f, 1.5f), VoiceCallSpeed.entries.map { it.value })
        assertEquals(1.15f, reduce(inChat, VoiceCallEvent.SpeedChosen(1.2f)).speed)
        assertEquals("aura-2-orion-en", reduce(inChat, VoiceCallEvent.VoiceChosen("aura-2-orion-en")).voiceId)
        assertEquals("aura-2-thalia-en", reduce(inChat, VoiceCallEvent.VoiceChosen("nope")).voiceId)
    }

    @Test fun speakUrlStreamsRawLinear16At24k() {
        assertEquals(
            "https://api.deepgram.com/v1/speak?model=aura-2-helena-en&encoding=linear16&sample_rate=24000&container=none",
            DeepgramTtsPlayer.speakUrl("aura-2-helena-en"),
        )
    }

    @Test fun sessionMatchingPrefersTheClosestTitle() {
        val titles = listOf("Design lead", "Android release", "Hypertask backend")
        assertEquals(1, matchSession("android", titles))
        assertEquals(0, matchSession("Design Lead", titles))
        assertEquals(2, matchSession("the hypertask backend chat", titles))
        assertEquals(2, matchSession("hyper back", titles))
        assertNull(matchSession("weather", titles))
        assertNull(matchSession(" ", titles))
    }

    @Test fun echoOfTheReplyNeverBargesIn() {
        val speaking = "The build is green and all the tests pass."
        assertTrue(isLikelyEcho("the build is green", speaking))
        assertFalse(shouldBargeIn("the build is green", speaking))
        assertTrue(shouldBargeIn("wait stop", speaking))
        assertFalse(shouldBargeIn("stop", speaking))
        assertFalse(isLikelyEcho("something else entirely", speaking))
    }
}
