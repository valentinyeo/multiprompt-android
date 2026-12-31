package dev.multiprompt.companion.voicecall

import dev.multiprompt.companion.model.TmuxSession
import dev.multiprompt.companion.reader.MultibotProtocol
import dev.multiprompt.companion.reader.MultibotVoiceTranscriptEntry
import dev.multiprompt.companion.reader.MultibotVoiceTurnImage
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCallControllerTest {
    private class FakeRecorder(
        private val startResult: Boolean = true,
    ) : VoiceCallRecorder {
        var starts = 0
        var stops = 0
        var releases = 0
        var reads = 0

        override fun start(): Boolean {
            starts += 1
            return startResult
        }

        override fun read(buffer: ByteArray): Int {
            reads += 1
            return -1
        }

        override fun stop() {
            stops += 1
        }

        override fun release() {
            releases += 1
        }
    }

    private class ScriptedRecorder(private val frames: List<ByteArray>) : VoiceCallRecorder {
        val go = CountDownLatch(1)
        val done = CountDownLatch(1)
        private var next = 0

        override fun start(): Boolean = true

        override fun read(buffer: ByteArray): Int {
            go.await()
            if (next == frames.size) {
                done.countDown()
                return -1
            }
            val frame = frames[next++]
            frame.copyInto(buffer)
            return frame.size
        }

        override fun stop() = Unit

        override fun release() = Unit
    }

    private class FakeSpeaker(private val autoFinish: Boolean = true) : VoiceCallSpeaker {
        val played = mutableListOf<ByteArray>()
        var pending: (() -> Unit)? = null
        var stops = 0
        var releases = 0
        @Volatile var playbackRms = 0f

        override fun currentPlaybackRms(): Float = playbackRms

        override fun playPcm24k(pcm: ByteArray, onFinished: () -> Unit) {
            played.add(pcm.copyOf())
            if (autoFinish) onFinished() else pending = onFinished
        }

        override fun stop() {
            stops += 1
        }

        override fun release() {
            releases += 1
        }
    }

    private class FakeRouter : VoiceCallAudioRouter {
        val events = mutableListOf<String>()

        override fun enterCall() {
            events += "enter"
        }

        override fun leaveCall() {
            events += "leave"
        }
    }

    private fun session(
        hostId: String = "host-1",
        name: String = "mb-a",
        sessionId: String = "sess-a",
        title: String = "Release train",
        agent: String = "claude",
        archived: Boolean = false,
    ): TmuxSession = TmuxSession(
        hostId = hostId,
        name = name,
        windows = 1,
        attachedClients = 0,
        lastActivityEpochSeconds = 100L,
        title = title,
        multibotSessionId = sessionId,
        multibotAgent = agent,
        multibotArchived = archived,
    )

    private fun controller(
        sessions: List<TmuxSession>,
        recorder: VoiceCallRecorder = FakeRecorder(),
        speaker: FakeSpeaker = FakeSpeaker(),
        cohereKey: String? = "cohere-key",
        deepgramKey: String? = "deepgram-key",
        loadSpeed: () -> VoiceSpeed = { VoiceSpeed.S100 },
        saveSpeed: (VoiceSpeed) -> Unit = {},
        loadTurnPace: () -> VoiceTurnPace = { VoiceTurnPace.BALANCED },
        saveTurnPace: (VoiceTurnPace) -> Unit = {},
        loadAgentModel: () -> VoiceAgentModel = { VoiceAgentModel.DEFAULT },
        saveAgentModel: (VoiceAgentModel) -> Unit = {},
        holdWait: suspend () -> Unit = { awaitCancellation() },
        voiceTurn: suspend (String, String, String, String, String?, String?, String?, List<MultibotVoiceTurnImage>) -> MultibotProtocol.Event.VoiceTurnReply = { _, requestId, _, _, _, _, _, _ ->
            MultibotProtocol.Event.VoiceTurnReply(requestId, "Ready.")
        },
        sendPrompt: suspend (String, String, String) -> Result<Unit> = { _, _, _ -> Result.success(Unit) },
        saveTranscript: suspend (String, String, String, List<MultibotVoiceTranscriptEntry>) -> Result<MultibotProtocol.Event.VoiceTranscriptSaved> = { _, sessionId, _, turns ->
            Result.success(MultibotProtocol.Event.VoiceTranscriptSaved(sessionId, "vc-1", turns.size, 1L))
        },
        stt: (suspend (ByteArray) -> Result<String>)? = { Result.success("Hello there") },
        tts: (suspend (String, VoiceSpeed) -> Result<ByteArray>)? = { _, _ -> Result.success(byteArrayOf(1, 0, 2, 0)) },
        audioRouter: VoiceCallAudioRouter = NoOpVoiceCallAudioRouter,
        loadChatImages: suspend (TmuxSession) -> List<MultibotVoiceTurnImage> = { emptyList() },
    ): VoiceCallController = VoiceCallController(
        voiceTurn = voiceTurn,
        sendPromptToSession = sendPrompt,
        saveTranscript = saveTranscript,
        sessionsProvider = { sessions },
        loadChatImages = loadChatImages,
        cohereApiKey = { cohereKey },
        deepgramApiKey = { deepgramKey },
        loadSpeed = loadSpeed,
        saveSpeed = saveSpeed,
        loadTurnPace = loadTurnPace,
        saveTurnPace = saveTurnPace,
        loadAgentModel = loadAgentModel,
        saveAgentModel = saveAgentModel,
        holdWait = holdWait,
        audioRouter = audioRouter,
        recorderFactory = { recorder },
        speakerFactory = { speaker },
        sttTranscribe = stt,
        ttsSynthesize = tts,
        dispatcher = Dispatchers.Unconfined,
    )

    @Test
    fun startPinsExplicitTargetAndFallsBackToFirstCallableSession() {
        val first = session(sessionId = "sess-a", name = "mb-a", title = "Release train")
        val second = session(sessionId = "sess-b", name = "mb-b", title = "Design review")

        val explicit = controller(listOf(first, second))
        try {
            assertTrue(explicit.start(first))
            val state = explicit.state.value
            assertEquals(VoiceCallPhase.LISTENING, state.phase)
            assertEquals("host-1", state.targetHostId)
            assertEquals("sess-a", state.targetSessionId)
            assertEquals("Release train", state.targetSessionTitle)
        } finally {
            explicit.close()
        }

        val shell = session(sessionId = "sess-shell", name = "shell", title = "Shell", agent = "shell")
        val archived = session(sessionId = "sess-arch", name = "arch", title = "Archived", archived = true)
        val plain = TmuxSession(hostId = "host-1", name = "plain", windows = 1, attachedClients = 0, lastActivityEpochSeconds = 1L)
        val fallback = controller(listOf(shell, archived, plain, second, first))
        try {
            assertTrue(fallback.start(null))
            assertEquals("sess-b", fallback.state.value.targetSessionId)
            assertEquals("Design review", fallback.state.value.targetSessionTitle)
        } finally {
            fallback.close()
        }
    }

    @Test
    fun startFailsCleanlyWithoutCallableSessionOrSttKey() {
        val recorder = FakeRecorder()
        val noSession = controller(emptyList(), recorder = recorder)
        try {
            assertFalse(noSession.start(null))
            val state = noSession.state.value
            assertEquals(VoiceCallPhase.OFF, state.phase)
            assertEquals("Open a session to start a voice call.", state.error)
            assertEquals(0, recorder.starts)
        } finally {
            noSession.close()
        }

        val live = session()
        val noKeys = controller(listOf(live), recorder = recorder, cohereKey = null, deepgramKey = null)
        try {
            assertFalse(noKeys.start(live))
            val state = noKeys.state.value
            assertEquals(VoiceCallPhase.OFF, state.phase)
            assertEquals("Add a Cohere or Deepgram API key in Settings -> Voice.", state.error)
            assertEquals(0, recorder.starts)
        } finally {
            noKeys.close()
        }
    }

    @Test
    fun followSessionWhileActiveRepinsAndAppendsSystemTurn() {
        val current = session(sessionId = "sess-a", name = "mb-a", title = "Release train")
        val switched = session(sessionId = "sess-b", name = "mb-b", title = "Design review")
        val call = controller(listOf(current, switched))
        try {
            assertTrue(call.start(current))
            call.toggleSettings()
            assertTrue(call.state.value.settingsOpen)

            call.followSession(switched)

            val state = call.state.value
            assertTrue(state.isActive)
            assertEquals(VoiceCallPhase.LISTENING, state.phase)
            assertEquals("sess-b", state.targetSessionId)
            assertEquals("Design review", state.targetSessionTitle)
            assertFalse(state.settingsOpen)
            assertEquals(VoiceTurnRole.SYSTEM, state.turns.last().role)
            assertEquals("Switched call to Design review", state.turns.last().text)
        } finally {
            call.close()
        }
    }

    @Test
    fun submitUtteranceSkipsEchoAndAppendsUserAndAgentTurns() {
        val live = session()
        val requests = mutableListOf<List<String>>()
        val speaker = FakeSpeaker()
        val call = controller(
            sessions = listOf(live),
            speaker = speaker,
            voiceTurn = { hostId, requestId, targetSessionId, prompt, _, _, _, _ ->
                requests += listOf(hostId, requestId, targetSessionId, prompt)
                MultibotProtocol.Event.VoiceTurnReply(requestId, "The deploy is green.")
            },
        )
        try {
            assertTrue(call.start(live))
            call.submitUtterance("Check the deploy")

            assertEquals(1, requests.size)
            val request = requests.single()
            assertEquals("host-1", request[0])
            assertTrue(request[1].startsWith("voice-"))
            assertEquals("sess-a", request[2])
            assertTrue(request[3].contains("Check the deploy"))
            assertTrue(request[3].contains("Release train"))

            val turns = call.state.value.turns
            assertEquals(2, turns.size)
            assertEquals(VoiceTurnRole.USER, turns[0].role)
            assertEquals("Check the deploy", turns[0].text)
            assertEquals(VoiceTurnRole.AGENT, turns[1].role)
            assertEquals("The deploy is green.", turns[1].text)
            assertEquals(VoiceCallPhase.LISTENING, call.state.value.phase)
            assertEquals(1, speaker.played.size)

            call.submitUtterance("The deploy is green.")

            assertEquals(1, requests.size)
            assertEquals(2, call.state.value.turns.size)
        } finally {
            call.close()
        }
    }

    @Test
    fun submitUtteranceRunsActionsSynthesizesAtCurrentSpeedAndFinishesPlayback() {
        val current = session(sessionId = "sess-a", name = "mb-a", title = "Release train")
        val other = session(sessionId = "sess-b", name = "mb-b", title = "Design review")
        val sent = mutableListOf<Triple<String, String, String>>()
        val ttsCalls = mutableListOf<Pair<String, VoiceSpeed>>()
        val speaker = FakeSpeaker()
        val call = controller(
            sessions = listOf(current, other),
            speaker = speaker,
            loadSpeed = { VoiceSpeed.S125 },
            voiceTurn = { _, requestId, _, _, _, _, _, _ ->
                MultibotProtocol.Event.VoiceTurnReply(
                    requestId,
                    "Working on it.\nACTION: SEND_TO_SESSION sess-b | Please check the build\n" +
                        "ACTION: SWITCH_SESSION sess-b\nACTION: HANDOFF_TO_MAIN | Deploy is green",
                )
            },
            sendPrompt = { hostId, sessionId, text ->
                sent += Triple(hostId, sessionId, text)
                Result.success(Unit)
            },
            tts = { text, speed ->
                ttsCalls += text to speed
                Result.success(byteArrayOf(5, 0, 6, 0))
            },
        )
        try {
            assertTrue(call.start(current))
            call.submitUtterance("Send an update")

            assertEquals(
                listOf(
                    Triple("host-1", "sess-b", "Please check the build"),
                    Triple("host-1", "sess-b", "From our call: Deploy is green"),
                ),
                sent,
            )
            val state = call.state.value
            assertEquals(VoiceCallPhase.LISTENING, state.phase)
            assertEquals("sess-b", state.targetSessionId)
            assertTrue(state.summaryPosted)
            assertEquals(
                listOf(VoiceTurnRole.USER, VoiceTurnRole.AGENT, VoiceTurnRole.SYSTEM, VoiceTurnRole.SYSTEM, VoiceTurnRole.SYSTEM),
                state.turns.map { it.role },
            )
            assertTrue(state.turns[2].text.contains("Sent to Design review"))
            assertTrue(state.turns[3].text.contains("Switched call to Design review"))
            assertTrue(state.turns[4].text.contains("Sent summary to Design review"))
            assertEquals(listOf("Working on it." to VoiceSpeed.S125), ttsCalls)
            assertEquals(1, speaker.played.size)
            assertArrayEquals(byteArrayOf(5, 0, 6, 0), speaker.played.single())
        } finally {
            call.close()
        }
    }

    @Test
    fun playbackHoldsSpeakingPhaseUntilFinished() {
        val live = session()
        val speaker = FakeSpeaker(autoFinish = false)
        val call = controller(listOf(live), speaker = speaker)
        try {
            assertTrue(call.start(live))
            call.submitUtterance("Ping")

            assertEquals(VoiceCallPhase.SPEAKING, call.state.value.phase)
            assertEquals(1, speaker.played.size)
            val finish = speaker.pending
            assertNotNull(finish)
            finish?.invoke()
            assertEquals(VoiceCallPhase.LISTENING, call.state.value.phase)
        } finally {
            call.close()
        }
    }

    @Test
    fun toggleMuteUpdatesStateAndIgnoresUtteranceAudio() {
        val live = session()
        var sttCalls = 0
        val call = controller(
            listOf(live),
            stt = {
                sttCalls += 1
                Result.success("Hello there")
            },
        )
        try {
            assertTrue(call.start(live))
            call.toggleMute()
            assertTrue(call.state.value.muted)
            assertEquals("Muted", call.state.value.phaseText)
            assertTrue(call.state.value.levels.all { it == 0f })

            call.handleUtteranceAudio(byteArrayOf(1, 0, 2, 0))
            assertEquals(0, sttCalls)

            call.toggleMute()
            assertFalse(call.state.value.muted)
            assertEquals("Listening", call.state.value.phaseText)
        } finally {
            call.close()
        }
    }

    @Test
    fun cycleSpeedPersistsEachChange() {
        val live = session()
        val saved = mutableListOf<VoiceSpeed>()
        val call = controller(listOf(live), saveSpeed = { saved += it })
        try {
            assertTrue(call.start(live))
            call.cycleSpeed()
            assertEquals(VoiceSpeed.S125, call.state.value.speed)
            call.cycleSpeed()
            assertEquals(VoiceSpeed.S140, call.state.value.speed)
            call.cycleSpeed()
            assertEquals(VoiceSpeed.S150, call.state.value.speed)
            call.cycleSpeed()
            assertEquals(VoiceSpeed.S100, call.state.value.speed)
            assertEquals(
                listOf(VoiceSpeed.S125, VoiceSpeed.S140, VoiceSpeed.S150, VoiceSpeed.S100),
                saved,
            )
        } finally {
            call.close()
        }
    }

    @Test
    fun cycleTurnPacePersistsEachChangeAndLoadsTheSavedPace() {
        val live = session()
        val saved = mutableListOf<VoiceTurnPace>()
        val call = controller(listOf(live), saveTurnPace = { saved += it })
        try {
            assertEquals(VoiceTurnPace.BALANCED, call.state.value.turnPace)
            assertTrue(call.start(live))
            repeat(3) { call.cycleTurnPace() }
            assertEquals(listOf(VoiceTurnPace.PATIENT, VoiceTurnPace.SNAPPY, VoiceTurnPace.BALANCED), saved)
            assertEquals(VoiceTurnPace.BALANCED, call.state.value.turnPace)
        } finally {
            call.close()
        }

        val patient = controller(listOf(live), loadTurnPace = { VoiceTurnPace.PATIENT })
        try {
            assertTrue(patient.start(live))
            assertEquals(VoiceTurnPace.PATIENT, patient.state.value.turnPace)
        } finally {
            patient.close()
        }
    }

    @Test
    fun cycleAgentModelPersistsEachChangeAndLoadsTheSavedModel() {
        val live = session()
        var saved = VoiceAgentModel.DEFAULT
        val call = controller(listOf(live), loadAgentModel = { saved }, saveAgentModel = { saved = it })
        try {
            assertEquals(VoiceAgentModel.OPUS_MEDIUM, call.state.value.agentModel)
            assertTrue(call.start(live))
            call.cycleAgentModel()
            assertEquals(VoiceAgentModel.SONNET_LOW, saved)
            assertEquals(VoiceAgentModel.SONNET_LOW, call.state.value.agentModel)
            call.end()
            assertTrue(call.start(live))
            assertEquals(VoiceAgentModel.SONNET_LOW, call.state.value.agentModel)
            call.cycleAgentModel()
            assertEquals(VoiceAgentModel.OPUS_MEDIUM, saved)
        } finally {
            call.close()
        }

        val sonnet = controller(listOf(live), loadAgentModel = { VoiceAgentModel.SONNET_LOW })
        try {
            assertEquals(VoiceAgentModel.SONNET_LOW, sonnet.state.value.agentModel)
        } finally {
            sonnet.close()
        }
    }

    @Test
    fun voiceTurnForwardsTargetFolderAndSelectedModel() {
        val target = session().copy(workingDirectory = " /repo ")
        val other = session(sessionId = "sess-b", name = "mb-b").copy(workingDirectory = "/other")
        val sent = mutableListOf<List<String?>>()
        val call = controller(
            sessions = listOf(other, target),
            voiceTurn = { _, requestId, _, _, cwd, model, effort, _ ->
                sent += listOf(cwd, model, effort)
                MultibotProtocol.Event.VoiceTurnReply(requestId, "Ready.")
            },
        )
        try {
            assertTrue(call.start(target))
            call.submitUtterance("Check the deploy")
            assertEquals(listOf(listOf<String?>("/repo", "opus", "medium")), sent)
            call.cycleAgentModel()
            call.submitUtterance("Read the changelog")
            assertEquals(listOf<String?>("/repo", "sonnet", "low"), sent.last())
            assertEquals(2, sent.size)
        } finally {
            call.close()
        }
    }

    @Test
    fun voiceTurnSendsNoFolderWhenTheTargetHasNone() {
        val target = session().copy(workingDirectory = "  ")
        val folders = mutableListOf<String?>()
        val call = controller(
            sessions = listOf(target),
            voiceTurn = { _, requestId, _, _, cwd, _, _, _ ->
                folders += cwd
                MultibotProtocol.Event.VoiceTurnReply(requestId, "Ready.")
            },
        )
        try {
            assertTrue(call.start(target))
            call.submitUtterance("Check the deploy")
            assertEquals(listOf<String?>(null), folders)
        } finally {
            call.close()
        }
    }

    @Test
    fun chatImagesFromTheCallSessionReachTheVoiceTurnAndPrompt() {
        val target = session()
        val other = session(sessionId = "sess-b", name = "mb-b", title = "Design review")
        val screenshot = MultibotVoiceTurnImage("image/png", "iVBORw0KGgo=", "screenshot pasted in composer")
        val asked = mutableListOf<TmuxSession>()
        val sent = mutableListOf<List<MultibotVoiceTurnImage>>()
        val prompts = mutableListOf<String>()
        val call = controller(
            sessions = listOf(other, target),
            voiceTurn = { _, requestId, _, prompt, _, _, _, images ->
                prompts += prompt
                sent += images
                MultibotProtocol.Event.VoiceTurnReply(requestId, "I see a login page.")
            },
            loadChatImages = { session ->
                asked += session
                listOf(screenshot)
            },
        )
        try {
            assertTrue(call.start(target))
            call.submitUtterance("What is on screen?")
            assertEquals(listOf(target), asked)
            assertEquals(listOf(listOf(screenshot)), sent)
            assertTrue(prompts.single().contains("(shown in order above): screenshot pasted in composer."))
        } finally {
            call.close()
        }
    }

    @Test
    fun failedChatImagesStillSendTheTurn() {
        val sent = mutableListOf<List<MultibotVoiceTurnImage>>()
        val call = controller(
            sessions = listOf(session()),
            voiceTurn = { _, requestId, _, _, _, _, _, images ->
                sent += images
                MultibotProtocol.Event.VoiceTurnReply(requestId, "Ready.")
            },
            loadChatImages = { error("link lost") },
        )
        try {
            assertTrue(call.start(session()))
            call.submitUtterance("What is on screen?")
            assertEquals(listOf(emptyList<MultibotVoiceTurnImage>()), sent)
            assertEquals("Ready.", call.state.value.turns.last().text)
        } finally {
            call.close()
        }
    }

    @Test
    fun hangingUpWhileImagesLoadSendsNoTurn() {
        val images = CompletableDeferred<List<MultibotVoiceTurnImage>>()
        var turns = 0
        val call = controller(
            sessions = listOf(session()),
            voiceTurn = { _, requestId, _, _, _, _, _, _ ->
                turns += 1
                MultibotProtocol.Event.VoiceTurnReply(requestId, "Ready.")
            },
            loadChatImages = { images.await() },
        )
        try {
            assertTrue(call.start(session()))
            call.submitUtterance("What is on screen?")
            assertEquals(VoiceCallPhase.THINKING, call.state.value.phase)
            call.end()
            images.complete(emptyList())
            assertEquals(0, turns)
        } finally {
            call.close()
        }
    }

    private class TurnGate {
        val prompts = mutableListOf<String>()
        private val replies = mutableListOf<CompletableDeferred<String>>()

        suspend fun ask(requestId: String, prompt: String): MultibotProtocol.Event.VoiceTurnReply {
            val reply = CompletableDeferred<String>()
            prompts += prompt
            replies += reply
            return MultibotProtocol.Event.VoiceTurnReply(requestId, reply.await())
        }

        fun reply(index: Int, text: String) {
            replies[index].complete(text)
        }
    }

    private class HoldGate {
        val waits = mutableListOf<CompletableDeferred<Unit>>()

        suspend fun await() {
            val wait = CompletableDeferred<Unit>()
            waits += wait
            wait.await()
        }
    }

    private fun gatedController(
        turns: TurnGate,
        holds: HoldGate = HoldGate(),
        speaker: FakeSpeaker = FakeSpeaker(),
        stt: suspend (ByteArray) -> Result<String> = { Result.success("Hello there") },
        tts: suspend (String, VoiceSpeed) -> Result<ByteArray> = { _, _ -> Result.success(byteArrayOf(1, 0, 2, 0)) },
    ): VoiceCallController = controller(
        sessions = listOf(session()),
        speaker = speaker,
        voiceTurn = { _, requestId, _, prompt, _, _, _, _ -> turns.ask(requestId, prompt) },
        stt = stt,
        tts = tts,
        holdWait = holds::await,
    )

    private fun userTurns(call: VoiceCallController): List<String> =
        call.state.value.turns.filter { it.role == VoiceTurnRole.USER }.map { it.text }

    @Test
    fun wordsAddedWhileThinkingJoinTheUnansweredTurn() {
        val turns = TurnGate()
        val speaker = FakeSpeaker()
        val call = gatedController(turns, speaker = speaker)
        try {
            assertTrue(call.start(session()))
            call.submitUtterance("Tell Beta to run the tests")
            assertEquals(1, turns.prompts.size)

            call.submitUtterance("um")
            assertEquals(1, turns.prompts.size)
            assertEquals(VoiceCallPhase.THINKING, call.state.value.phase)

            call.submitUtterance("before it ships the release")
            val whole = "Tell Beta to run the tests before it ships the release"
            assertEquals(listOf(whole), userTurns(call))
            assertEquals(2, turns.prompts.size)
            assertTrue(turns.prompts[1].endsWith("User: $whole\nAssistant: "))
            assertEquals(2, turns.prompts[1].split("Tell Beta to run the tests").size)
            assertEquals(VoiceCallPhase.THINKING, call.state.value.phase)

            turns.reply(0, "Half an answer.")
            assertTrue(speaker.played.isEmpty())
            turns.reply(1, "Will do.")
            assertEquals(listOf(whole, "Will do."), call.state.value.turns.map { it.text })
            assertEquals(1, speaker.played.size)

            call.submitUtterance("Thanks")
            assertEquals(listOf(whole, "Thanks"), userTurns(call))
        } finally {
            call.close()
        }
    }

    @Test
    fun unfinishedFragmentIsHeldUntilTheRestArrives() {
        val turns = TurnGate()
        val holds = HoldGate()
        val call = gatedController(turns, holds)
        try {
            assertTrue(call.start(session()))
            call.submitUtterance("I was thinking we should maybe and")
            assertTrue(turns.prompts.isEmpty())
            assertEquals(VoiceCallPhase.LISTENING, call.state.value.phase)
            assertEquals(listOf("I was thinking we should maybe and"), userTurns(call))
            assertEquals(1, holds.waits.size)

            call.submitUtterance("switch to Beta")
            val whole = "I was thinking we should maybe and switch to Beta"
            assertEquals(listOf(whole), userTurns(call))
            assertEquals(1, turns.prompts.size)
            assertTrue(turns.prompts.single().endsWith("User: $whole\nAssistant: "))

            holds.waits.forEach { it.complete(Unit) }
            assertEquals(1, turns.prompts.size)
        } finally {
            call.close()
        }
    }

    @Test
    fun heldFragmentIsSentOnlyAfterRealSilence() {
        val turns = TurnGate()
        val holds = HoldGate()
        val call = gatedController(turns, holds)
        try {
            assertTrue(call.start(session()))
            call.submitUtterance("Tell Beta to run the tests and")
            call.handleDuplexEvents(listOf(DuplexEvent.SpeechActive(true)))
            holds.waits.last().complete(Unit)
            assertTrue(turns.prompts.isEmpty())
            assertEquals(2, holds.waits.size)

            call.handleDuplexEvents(listOf(DuplexEvent.SpeechActive(false)))
            assertEquals(3, holds.waits.size)
            call.submitUtterance("um")
            assertEquals(4, holds.waits.size)
            assertTrue(turns.prompts.isEmpty())

            holds.waits.last().complete(Unit)
            assertEquals(1, turns.prompts.size)
            assertTrue(turns.prompts.single().endsWith("User: Tell Beta to run the tests and\nAssistant: "))
            assertEquals(listOf("Tell Beta to run the tests and"), userTurns(call))
            assertEquals(VoiceCallPhase.THINKING, call.state.value.phase)
        } finally {
            call.close()
        }
    }

    @Test
    fun mutingMidSpeechStillLetsAHeldFragmentGo() {
        val turns = TurnGate()
        val holds = HoldGate()
        val call = gatedController(turns, holds)
        try {
            assertTrue(call.start(session()))
            call.submitUtterance("Tell Beta to")
            call.handleDuplexEvents(listOf(DuplexEvent.SpeechActive(true)))
            call.toggleMute()
            holds.waits.last().complete(Unit)
            assertEquals(1, turns.prompts.size)
        } finally {
            call.close()
        }
    }

    @Test
    fun loneFillerIsIgnoredAndHangingUpDropsAHeldFragment() {
        val turns = TurnGate()
        val holds = HoldGate()
        val call = gatedController(turns, holds)
        try {
            assertTrue(call.start(session()))
            call.submitUtterance("um")
            assertTrue(call.state.value.turns.isEmpty())
            assertTrue(holds.waits.isEmpty())
            assertEquals(VoiceCallPhase.LISTENING, call.state.value.phase)

            call.submitUtterance("Tell Beta to")
            assertEquals(1, holds.waits.size)
            call.end()
            holds.waits.last().complete(Unit)
            assertTrue(turns.prompts.isEmpty())
            assertEquals(VoiceCallPhase.OFF, call.state.value.phase)

            assertTrue(call.start(session()))
            call.submitUtterance("Hello there")
            assertEquals(listOf("Hello there"), userTurns(call))
        } finally {
            call.close()
        }
    }

    @Test
    fun waitReplyStaysSilentAndJoinsTheNextWords() {
        val turns = TurnGate()
        val holds = HoldGate()
        val speaker = FakeSpeaker()
        val call = gatedController(turns, holds, speaker)
        try {
            assertTrue(call.start(session()))
            call.submitUtterance("The thing I want from Beta is")
            turns.reply(0, "[[WAIT]]")
            assertEquals(VoiceCallPhase.LISTENING, call.state.value.phase)
            assertEquals(1, call.state.value.turns.size)
            assertTrue(speaker.played.isEmpty())
            assertTrue(holds.waits.isEmpty())

            call.submitUtterance("a full test run")
            val whole = "The thing I want from Beta is a full test run"
            assertEquals(listOf(whole), userTurns(call))
            assertEquals(2, turns.prompts.size)
            assertTrue(turns.prompts[1].endsWith("User: $whole\nAssistant: "))
        } finally {
            call.close()
        }
    }

    @Test
    fun overlappingTranscriptsBothSurviveInSpokenOrder() {
        val turns = TurnGate()
        val first = CompletableDeferred<String>()
        val second = CompletableDeferred<String>()
        val call = gatedController(
            turns,
            stt = { pcm -> Result.success(if (pcm[0].toInt() == 1) first.await() else second.await()) },
        )
        try {
            assertTrue(call.start(session()))
            call.handleUtteranceAudio(byteArrayOf(1, 0))
            call.handleUtteranceAudio(byteArrayOf(2, 0))
            second.complete("before the release")
            assertTrue(turns.prompts.isEmpty())
            first.complete("Run the tests")
            assertEquals(listOf("Run the tests before the release"), userTurns(call))
        } finally {
            call.close()
        }
    }

    @Test
    fun bargeInCancelsActiveSpeechAndReturnsToListening() {
        val live = session()
        val speaker = FakeSpeaker(autoFinish = false)
        val call = controller(listOf(live), speaker = speaker)
        try {
            assertTrue(call.start(live))
            call.submitUtterance("Tell me a story")
            assertEquals(VoiceCallPhase.SPEAKING, call.state.value.phase)

            call.handleBargeIn()

            assertEquals(VoiceCallPhase.LISTENING, call.state.value.phase)
            assertEquals(1, speaker.stops)
            speaker.pending?.invoke()
            assertEquals(VoiceCallPhase.LISTENING, call.state.value.phase)
        } finally {
            call.close()
        }
    }

    @Test
    fun replyArrivingWhileTheUserTalksStaysSilent() {
        val turns = TurnGate()
        val speaker = FakeSpeaker()
        val call = gatedController(turns, speaker = speaker)
        try {
            assertTrue(call.start(session()))
            call.submitUtterance("What should Beta do next")
            call.handleDuplexEvents(listOf(DuplexEvent.SpeechActive(true)))
            turns.reply(0, "Beta should run the full test suite.")

            assertEquals(VoiceCallPhase.LISTENING, call.state.value.phase)
            assertEquals("Beta should run the full test suite.", call.state.value.turns.last().text)
            assertTrue(speaker.played.isEmpty())

            call.submitUtterance("Beta should run the full test suite")
            assertEquals(listOf("What should Beta do next", "Beta should run the full test suite"), userTurns(call))
        } finally {
            call.close()
        }
    }

    @Test
    fun speechDownloadedWhileTheUserTalksStaysSilent() {
        val turns = TurnGate()
        val speaker = FakeSpeaker()
        val audio = CompletableDeferred<Result<ByteArray>>()
        val call = gatedController(turns, speaker = speaker, tts = { _, _ -> audio.await() })
        try {
            assertTrue(call.start(session()))
            call.submitUtterance("What should Beta do next")
            turns.reply(0, "Beta should run the full test suite.")
            assertEquals(VoiceCallPhase.THINKING, call.state.value.phase)

            call.handleDuplexEvents(listOf(DuplexEvent.SpeechActive(true)))
            audio.complete(Result.success(byteArrayOf(1, 0, 2, 0)))

            assertEquals(VoiceCallPhase.LISTENING, call.state.value.phase)
            assertNull(call.state.value.error)
            assertTrue(speaker.played.isEmpty())

            call.submitUtterance("Beta should run the full test suite")
            assertEquals(listOf("What should Beta do next", "Beta should run the full test suite"), userTurns(call))
        } finally {
            call.close()
        }
    }

    @Test
    fun cancelledReplyDiscardsADownloadThatStillCompletes() {
        val turns = TurnGate()
        val speaker = FakeSpeaker()
        val downloads = mutableListOf<Continuation<Result<ByteArray>>>()
        val call = gatedController(
            turns,
            speaker = speaker,
            tts = { _, _ -> suspendCoroutine<Result<ByteArray>> { downloads += it } },
        )
        try {
            assertTrue(call.start(session()))
            call.submitUtterance("What should Beta do next")
            turns.reply(0, "Beta should run the full test suite.")
            assertEquals(1, downloads.size)

            call.handleBargeIn()
            assertEquals(VoiceCallPhase.LISTENING, call.state.value.phase)
            call.submitUtterance("Tell Gamma to stop")
            assertEquals(VoiceCallPhase.THINKING, call.state.value.phase)

            downloads.single().resume(Result.success(byteArrayOf(1, 0, 2, 0)))
            assertTrue(speaker.played.isEmpty())
            assertEquals(VoiceCallPhase.THINKING, call.state.value.phase)
        } finally {
            call.close()
        }
    }

    @Test
    fun livePlaybackLoudnessKeepsEchoFromInterruptingTheReply() {
        val echo = ByteArray(FRAME_BYTES) { index -> (if (index % 2 == 0) 900 else 900 shr 8).toByte() }
        val cases = listOf(4000f to VoiceCallPhase.SPEAKING, 0f to VoiceCallPhase.LISTENING)
        for ((playbackRms, phase) in cases) {
            val recorder = ScriptedRecorder(List(12) { echo })
            val speaker = FakeSpeaker(autoFinish = false)
            speaker.playbackRms = playbackRms
            val call = controller(listOf(session()), recorder = recorder, speaker = speaker)
            try {
                assertTrue(call.start(session()))
                call.submitUtterance("Tell me a story")
                assertEquals(VoiceCallPhase.SPEAKING, call.state.value.phase)
                recorder.go.countDown()
                assertTrue(recorder.done.await(5, TimeUnit.SECONDS))
                assertEquals(phase, call.state.value.phase)
            } finally {
                recorder.go.countDown()
                call.close()
            }
        }
    }

    @Test
    fun sendSummaryPostsHandoffOnceAndMarksPosted() {
        val live = session()
        val sent = mutableListOf<Triple<String, String, String>>()
        val call = controller(
            sessions = listOf(live),
            voiceTurn = { _, requestId, _, _, _, _, _, _ ->
                MultibotProtocol.Event.VoiceTurnReply(requestId, "It is green.")
            },
            sendPrompt = { hostId, sessionId, text ->
                sent += Triple(hostId, sessionId, text)
                Result.success(Unit)
            },
        )
        try {
            assertTrue(call.start(live))
            call.submitUtterance("Please check the deploy")
            call.sendSummary()

            assertEquals(1, sent.size)
            val handoff = sent.single()
            assertEquals("host-1", handoff.first)
            assertEquals("sess-a", handoff.second)
            assertTrue(handoff.third.contains("From our call: Topic: Release train"))
            assertTrue(handoff.third.contains("User asked: Please check the deploy"))
            assertTrue(handoff.third.contains("Agent confirmed: It is green."))
            assertTrue(call.state.value.summaryPosted)
            assertEquals("Sent summary to Release train", call.state.value.turns.last().text)

            val turnsAfterFirst = call.state.value.turns.size
            call.sendSummary()
            assertEquals(1, sent.size)
            assertEquals(turnsAfterFirst, call.state.value.turns.size)
        } finally {
            call.close()
        }
    }

    @Test
    fun startRoutesAudioBeforeRecorderInitializationAndRestoresOnEnd() {
        val live = session()
        val router = FakeRouter()
        val order = mutableListOf<String>()
        val recorder = FakeRecorder()
        val call = VoiceCallController(
            voiceTurn = { _, requestId, _, _, _, _, _, _ -> MultibotProtocol.Event.VoiceTurnReply(requestId, "Ready.") },
            sendPromptToSession = { _, _, _ -> Result.success(Unit) },
            saveTranscript = { _, _, _, _ -> Result.failure(IllegalStateException("unused")) },
            sessionsProvider = { listOf(live) },
            cohereApiKey = { "cohere-key" },
            deepgramApiKey = { "deepgram-key" },
            audioRouter = router,
            recorderFactory = {
                order += "recorder"
                assertEquals(listOf("enter"), router.events)
                recorder
            },
            speakerFactory = { FakeSpeaker() },
            sttTranscribe = { Result.success("Hello there") },
            ttsSynthesize = { _, _ -> Result.success(byteArrayOf(1, 0, 2, 0)) },
            dispatcher = Dispatchers.Unconfined,
        )
        try {
            assertTrue(call.start(live))
            assertEquals(listOf("recorder"), order)
            assertEquals(listOf("enter"), router.events)
            call.end()
            assertEquals(listOf("enter", "leave"), router.events)
        } finally {
            call.close()
        }
    }

    @Test
    fun failedRecorderStartReleasesAudioRoute() {
        val live = session()
        val router = FakeRouter()
        val failing = FakeRecorder(startResult = false)
        val call = controller(listOf(live), recorder = failing, audioRouter = router)
        try {
            assertFalse(call.start(live))
            assertEquals(listOf("enter", "leave"), router.events)
            assertEquals(1, failing.releases)
        } finally {
            call.close()
        }
    }

    @Test
    fun errorClearsWhenNextUtteranceIsSubmitted() {
        val live = session()
        var attempt = 0
        val call = controller(
            listOf(live),
            stt = {
                attempt += 1
                if (attempt == 1) Result.failure(IllegalStateException("Transcription failed"))
                else Result.success("Hello there")
            },
        )
        try {
            assertTrue(call.start(live))
            call.handleUtteranceAudio(byteArrayOf(1, 0, 2, 0))
            assertEquals("Transcription failed", call.state.value.error)
            call.submitUtterance("Check this")
            assertNull(call.state.value.error)
            assertEquals(VoiceCallPhase.LISTENING, call.state.value.phase)
        } finally {
            call.close()
        }
    }

    @Test
    fun olderHubNoticeReplacesTheRawVoiceError() {
        val live = session()
        val notice = "Voice mode needs a newer contabo hub. Update or restart the server hub, then retry."
        val call = controller(
            sessions = listOf(live),
            voiceTurn = { _, _, _, _, _, _, _, _ ->
                throw MultibotProtocol.DaemonError("bad_request", "unknown variant `voice_turn`", notice)
            },
        )
        try {
            assertTrue(call.start(live))
            call.submitUtterance("Are you there?")
            assertEquals(notice, call.state.value.error)
        } finally {
            call.close()
        }
    }

    @Test
    fun endResetsStateAndReleasesAudio() {
        val live = session()
        val recorder = FakeRecorder()
        val speaker = FakeSpeaker()
        var voiceTurns = 0
        val call = controller(
            sessions = listOf(live),
            recorder = recorder,
            speaker = speaker,
            voiceTurn = { _, requestId, _, _, _, _, _, _ ->
                voiceTurns += 1
                MultibotProtocol.Event.VoiceTurnReply(requestId, "Ready.")
            },
        )
        try {
            assertTrue(call.start(live))
            call.toggleDrawer()
            call.toggleSettings()
            call.toggleMute()
            call.submitUtterance("Check in after mute")

            call.end()

            val state = call.state.value
            assertEquals(VoiceCallPhase.OFF, state.phase)
            assertFalse(state.isActive)
            assertFalse(state.muted)
            assertFalse(state.drawerOpen)
            assertFalse(state.settingsOpen)
            assertTrue(state.levels.all { it == 0f })
            assertEquals(1, recorder.stops)
            assertEquals(1, recorder.releases)
            assertTrue(speaker.stops >= 1)
            assertEquals(1, speaker.releases)

            val turns = state.turns.size
            val turnsBefore = voiceTurns
            call.submitUtterance("After end")
            assertEquals(turnsBefore, voiceTurns)
            assertEquals(turns, call.state.value.turns.size)
        } finally {
            call.close()
        }
    }

    @Test
    fun cohereSttIsPreferredAndDeepgramIsOnlyTheUnconfiguredFallback() = runBlocking {
        val pcm = byteArrayOf(1, 0, 2, 0)
        val calls = mutableListOf<String>()

        val preferred = transcribePreferred(
            pcm = pcm,
            cohereKey = "cohere-key",
            deepgramKey = "deepgram-key",
            cohere = { key, audio ->
                calls += "cohere:$key:${audio.size}"
                Result.success("from cohere")
            },
            deepgram = { key, _ ->
                calls += "deepgram:$key"
                Result.success("from deepgram")
            },
        )
        assertEquals("from cohere", preferred.getOrThrow())
        assertEquals(listOf("cohere:cohere-key:4"), calls)

        calls.clear()
        val fallback = transcribePreferred(
            pcm = pcm,
            cohereKey = null,
            deepgramKey = "deepgram-key",
            cohere = { _, _ ->
                calls += "cohere"
                Result.success("from cohere")
            },
            deepgram = { key, _ ->
                calls += "deepgram:$key"
                Result.success("from deepgram")
            },
        )
        assertEquals("from deepgram", fallback.getOrThrow())
        assertEquals(listOf("deepgram:deepgram-key"), calls)

        calls.clear()
        val cohereFailure = transcribePreferred(
            pcm = pcm,
            cohereKey = "cohere-key",
            deepgramKey = "deepgram-key",
            cohere = { _, _ ->
                calls += "cohere"
                Result.failure(IllegalStateException("cohere down"))
            },
            deepgram = { _, _ ->
                calls += "deepgram"
                Result.success("from deepgram")
            },
        )
        assertTrue(cohereFailure.isFailure)
        assertEquals(listOf("cohere"), calls)

        val missing = transcribePreferred(
            pcm = pcm,
            cohereKey = null,
            deepgramKey = null,
            cohere = { _, _ -> Result.success("from cohere") },
            deepgram = { _, _ -> Result.success("from deepgram") },
        )
        assertEquals(
            "Add a Cohere or Deepgram API key in Settings -> Voice.",
            missing.exceptionOrNull()?.message,
        )
    }

    private data class SavedTranscript(
        val hostId: String,
        val sessionId: String,
        val sessionTitle: String,
        val turns: List<MultibotVoiceTranscriptEntry>,
    )

    @Test
    fun hangUpArchivesSpokenTurnsOnceWithoutSendingPrompt() {
        val current = session(sessionId = "sess-a", name = "mb-a", title = "Release train")
        val switched = session(sessionId = "sess-b", name = "mb-b", title = "Design review")
        val saved = mutableListOf<SavedTranscript>()
        val prompts = mutableListOf<String>()
        val call = controller(
            listOf(current, switched),
            sendPrompt = { _, _, text ->
                prompts += text
                Result.success(Unit)
            },
            saveTranscript = { hostId, sessionId, title, turns ->
                saved += SavedTranscript(hostId, sessionId, title, turns)
                Result.success(MultibotProtocol.Event.VoiceTranscriptSaved(sessionId, "vc-1", turns.size, 1L))
            },
        )
        assertTrue(call.start(current))
        call.submitUtterance("Is the release live?")
        call.followSession(switched)
        assertTrue(saved.isEmpty())

        call.end()
        call.close()

        assertEquals(
            listOf(
                SavedTranscript(
                    "host-1",
                    "sess-b",
                    "Design review",
                    listOf(
                        MultibotVoiceTranscriptEntry("user", "Is the release live?", "Release train"),
                        MultibotVoiceTranscriptEntry("assistant", "Ready.", "Release train"),
                        MultibotVoiceTranscriptEntry("system", "Switched call to Design review", "Design review"),
                    ),
                ),
            ),
            saved,
        )
        assertTrue(prompts.isEmpty())
        assertEquals(VoiceCallPhase.OFF, call.state.value.phase)
    }

    @Test
    fun hangUpSkipsArchiveWithoutSpokenTurnsOrAfterSummary() {
        val current = session(sessionId = "sess-a", name = "mb-a", title = "Release train")
        val switched = session(sessionId = "sess-b", name = "mb-b", title = "Design review")
        var saves = 0
        val call = controller(
            listOf(current, switched),
            saveTranscript = { _, sessionId, _, turns ->
                saves += 1
                Result.success(MultibotProtocol.Event.VoiceTranscriptSaved(sessionId, "vc-1", turns.size, 1L))
            },
        )
        try {
            assertTrue(call.start(current))
            call.end()
            assertEquals(0, saves)

            assertTrue(call.start(current))
            call.followSession(switched)
            call.end()
            assertEquals(0, saves)

            assertTrue(call.start(current))
            call.submitUtterance("Is the release live?")
            call.sendSummary()
            assertTrue(call.state.value.summaryPosted)
            call.end()
            assertEquals(0, saves)
        } finally {
            call.close()
        }
    }
}
