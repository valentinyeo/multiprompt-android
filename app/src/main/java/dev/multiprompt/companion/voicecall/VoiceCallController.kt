package dev.multiprompt.companion.voicecall

import dev.multiprompt.companion.dictation.CohereTranscribe
import dev.multiprompt.companion.model.TmuxSession
import dev.multiprompt.companion.reader.MultibotProtocol
import dev.multiprompt.companion.reader.MultibotVoiceTranscriptEntry
import dev.multiprompt.companion.reader.MultibotVoiceTurnImage
import dev.multiprompt.companion.reader.hubVersionNotice
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

private const val RECENT_MESSAGES = 6
private const val RECENT_MESSAGE_CHARS = 400
private const val OTHER_SESSIONS = 12
private const val PROMPT_HISTORY_TURNS = 20
private const val CALL_LEVEL_DOTS = 8
private const val HOLD_FLUSH_MS = 2_200L
private const val MISSING_STT_KEY = "Add a Cohere or Deepgram API key in Settings -> Voice."
private val voiceCallClient: OkHttpClient by lazy { OkHttpClient.Builder().build() }
private val voiceRequestCounter = AtomicLong(0L)

internal suspend fun transcribePreferred(
    pcm: ByteArray,
    cohereKey: String?,
    deepgramKey: String?,
    cohere: suspend (String, ByteArray) -> Result<String>,
    deepgram: suspend (String, ByteArray) -> Result<String>,
): Result<String> = when {
    cohereKey != null -> cohere(cohereKey, pcm)
    deepgramKey != null -> deepgram(deepgramKey, pcm)
    else -> Result.failure(IllegalStateException(MISSING_STT_KEY))
}

private suspend fun defaultSttTranscribe(pcm: ByteArray, cohereKey: String?, deepgramKey: String?): Result<String> =
    transcribePreferred(
        pcm = pcm,
        cohereKey = cohereKey,
        deepgramKey = deepgramKey,
        cohere = { key, audio ->
            withContext(Dispatchers.IO) { CohereTranscribe.transcribe(voiceCallClient, key, audio) }
        },
        deepgram = { key, audio ->
            withContext(Dispatchers.IO) { DeepgramListenStt.transcribe(voiceCallClient, key, audio) }
        },
    )

private suspend fun defaultTtsSynthesize(text: String, speed: VoiceSpeed, deepgramKey: String?): Result<ByteArray> {
    val key = deepgramKey ?: return Result.failure(IllegalStateException("Add a Deepgram API key in Settings -> Voice."))
    return withContext(Dispatchers.IO) { DeepgramAuraTts.synthesize(voiceCallClient, key, text, speed) }
}

data class VoiceCallUiState(
    val phase: VoiceCallPhase = VoiceCallPhase.OFF,
    val targetHostId: String? = null,
    val targetSessionId: String? = null,
    val targetSessionTitle: String = "",
    val muted: Boolean = false,
    val drawerOpen: Boolean = false,
    val settingsOpen: Boolean = false,
    val speed: VoiceSpeed = VoiceSpeed.S100,
    val turnPace: VoiceTurnPace = VoiceTurnPace.BALANCED,
    val agentModel: VoiceAgentModel = VoiceAgentModel.DEFAULT,
    val levels: List<Float> = List(8) { 0f },
    val turns: List<VoiceCallTurn> = emptyList(),
    val summaryPosted: Boolean = false,
    val error: String? = null,
) {
    val isActive: Boolean get() = phase.isActive
    val phaseText: String get() = when {
        muted -> "Muted"
        phase == VoiceCallPhase.LISTENING -> "Listening"
        phase == VoiceCallPhase.THINKING -> "Thinking…"
        phase == VoiceCallPhase.SPEAKING -> "Speaking"
        else -> ""
    }
    val hasUserTurns: Boolean get() = turns.any { it.role == VoiceTurnRole.USER && it.text.isNotBlank() }
}

private class VoiceTurnRequest(
    val seq: Long,
    val requestId: String,
    val hostId: String,
    val sessionId: String,
    val sessionTitle: String,
    val history: List<VoiceCallTurn>,
    val utterance: String,
    val agentModel: VoiceAgentModel,
)

private class VoiceTranscriptArchive(
    val hostId: String,
    val sessionId: String,
    val sessionTitle: String,
    val turns: List<MultibotVoiceTranscriptEntry>,
)

private fun VoiceCallUiState.transcriptArchive(): VoiceTranscriptArchive? {
    if (!isActive || summaryPosted || !hasUserTurns) return null
    return VoiceTranscriptArchive(
        hostId = targetHostId ?: return null,
        sessionId = targetSessionId ?: return null,
        sessionTitle = targetSessionTitle,
        turns = turns.map { turn ->
            val role = when (turn.role) {
                VoiceTurnRole.USER -> "user"
                VoiceTurnRole.AGENT -> "assistant"
                VoiceTurnRole.SYSTEM -> "system"
            }
            MultibotVoiceTranscriptEntry(role, turn.text, turn.sessionTitle)
        },
    )
}

class VoiceCallController(
    private val voiceTurn: suspend (
        hostId: String,
        requestId: String,
        targetSessionId: String,
        prompt: String,
        cwd: String?,
        model: String?,
        effort: String?,
        images: List<MultibotVoiceTurnImage>,
    ) -> MultibotProtocol.Event.VoiceTurnReply,
    private val sendPromptToSession: suspend (hostId: String, sessionId: String, text: String) -> Result<Unit>,
    private val saveTranscript: suspend (
        hostId: String,
        sessionId: String,
        sessionTitle: String,
        turns: List<MultibotVoiceTranscriptEntry>,
    ) -> Result<MultibotProtocol.Event.VoiceTranscriptSaved>,
    private val sessionsProvider: () -> List<TmuxSession>,
    private val recentMessagesProvider: (hostId: String, sessionId: String) -> List<Pair<String, String>> = { _, _ -> emptyList() },
    private val loadChatImages: suspend (TmuxSession) -> List<MultibotVoiceTurnImage> = { emptyList() },
    private val cohereApiKey: () -> String? = { null },
    private val deepgramApiKey: () -> String? = { null },
    private val loadSpeed: () -> VoiceSpeed = { VoiceSpeed.S100 },
    private val saveSpeed: (VoiceSpeed) -> Unit = {},
    private val loadTurnPace: () -> VoiceTurnPace = { VoiceTurnPace.BALANCED },
    private val saveTurnPace: (VoiceTurnPace) -> Unit = {},
    private val loadAgentModel: () -> VoiceAgentModel = { VoiceAgentModel.DEFAULT },
    private val saveAgentModel: (VoiceAgentModel) -> Unit = {},
    private val audioRouter: VoiceCallAudioRouter = NoOpVoiceCallAudioRouter,
    private val recorderFactory: () -> VoiceCallRecorder? = { AndroidVoiceCallRecorder.create() },
    private val speakerFactory: () -> VoiceCallSpeaker = { AndroidVoiceCallSpeaker() },
    sttTranscribe: (suspend (ByteArray) -> Result<String>)? = null,
    ttsSynthesize: (suspend (String, VoiceSpeed) -> Result<ByteArray>)? = null,
    private val holdWait: suspend () -> Unit = { delay(HOLD_FLUSH_MS) },
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val lock = Any()
    private val _state = MutableStateFlow(
        VoiceCallUiState(speed = loadSpeed(), turnPace = loadTurnPace(), agentModel = loadAgentModel()),
    )
    val state: StateFlow<VoiceCallUiState> = _state.asStateFlow()
    private val stt: suspend (ByteArray) -> Result<String> = sttTranscribe ?: { pcm ->
        defaultSttTranscribe(pcm, cohereApiKey(), deepgramApiKey())
    }
    private val tts: suspend (String, VoiceSpeed) -> Result<ByteArray> = ttsSynthesize ?: { text, speed ->
        defaultTtsSynthesize(text, speed, deepgramApiKey())
    }
    private var duplex = DuplexProcessor()
    private var recorder: VoiceCallRecorder? = null
    private var speaker: VoiceCallSpeaker? = null
    private var audioJob: Job? = null
    private var turnJob: Job? = null
    private var ttsJob: Job? = null
    private val sttJobs = mutableListOf<Job>()
    private var summaryJob: Job? = null
    private var lastSpoken = ""
    private var pendingRequestId: String? = null
    private var requestSeq = 0L
    private var summarySending = false
    private var turnHeld = false
    private var holdSeq = 0L
    private var holdJob: Job? = null
    private var speechActive = false

    fun start(initialTarget: TmuxSession?): Boolean {
        if (_state.value.isActive) return true
        val target = initialTarget ?: sessionsProvider().firstOrNull(::isCallableSession)
        if (target == null) {
            fail("Open a session to start a voice call.")
            return false
        }
        if (cohereApiKey() == null && deepgramApiKey() == null) {
            fail(MISSING_STT_KEY)
            return false
        }
        runCatching { audioRouter.enterCall() }
        val newRecorder = runCatching { recorderFactory() }.getOrNull()
        if (newRecorder == null || !runCatching { newRecorder.start() }.getOrDefault(false)) {
            runCatching { newRecorder?.release() }
            runCatching { audioRouter.leaveCall() }
            fail("The microphone could not be initialized")
            return false
        }
        val newSpeaker = runCatching { speakerFactory() }.getOrNull()
        synchronized(lock) {
            recorder = newRecorder
            speaker = newSpeaker
            val turnPace = loadTurnPace()
            duplex = DuplexProcessor(newRecorder.aecState, turnPace)
            lastSpoken = ""
            pendingRequestId = null
            summarySending = false
            requestSeq += 1
            turnJob?.cancel()
            turnJob = null
            ttsJob?.cancel()
            ttsJob = null
            sttJobs.forEach { it.cancel() }
            sttJobs.clear()
            clearHold()
            speechActive = false
            summaryJob?.cancel()
            summaryJob = null
            _state.value = VoiceCallUiState(
                phase = VoiceCallPhase.LISTENING,
                targetHostId = target.hostId,
                targetSessionId = sessionIdOf(target),
                targetSessionTitle = target.title,
                speed = loadSpeed(),
                turnPace = turnPace,
                agentModel = loadAgentModel(),
            )
        }
        audioJob?.cancel()
        audioJob = scope.launch(Dispatchers.IO) {
            val buffer = ByteArray(FRAME_BYTES)
            while (isActive) {
                val count = runCatching { newRecorder.read(buffer) }.getOrElse { -1 }
                if (count < 0) break
                if (count == 0) {
                    delay(5)
                    continue
                }
                val frame = if (count == buffer.size) buffer.copyOf() else buffer.copyOf(count)
                val events = synchronized(lock) { duplex.stepFrame(frame) }
                handleDuplexEvents(events)
            }
        }
        return true
    }

    fun submitUtterance(rawTranscript: String) {
        if (!_state.value.isActive) return
        val spoken = synchronized(lock) { lastSpoken }
        if (transcriptEchoesSpokenText(rawTranscript, spoken)) return
        val text = stripEchoPrefix(rawTranscript, spoken).trim()
        if (text.isEmpty()) return
        if (isPureFiller(text)) {
            restartHoldTimer()
            return
        }
        var wasSpeaking = false
        val request = synchronized(lock) {
            val before = _state.value
            if (!before.isActive) return
            val continued = when {
                turnHeld -> before.turns.indexOfLast { it.role == VoiceTurnRole.USER }
                before.phase == VoiceCallPhase.THINKING && before.turns.lastOrNull()?.role == VoiceTurnRole.USER ->
                    before.turns.lastIndex
                else -> -1
            }
            clearHold()
            wasSpeaking = resetReply()
            val utterance = if (continued >= 0) stitchContinuation(before.turns[continued].text, text) else text
            updateState { state ->
                state.copy(
                    turns = if (continued >= 0) {
                        state.turns.mapIndexed { index, turn -> if (index == continued) turn.copy(text = utterance) else turn }
                    } else {
                        state.turns + VoiceCallTurn(VoiceTurnRole.USER, utterance, state.targetSessionTitle)
                    },
                )
            }
            if (looksIncompleteUtterance(utterance)) {
                turnHeld = true
                startHoldTimer()
                null
            } else {
                claimLastUserTurn()
            }
        }
        if (wasSpeaking) runCatching { speaker?.stop() }
        request?.let(::sendTurn)
    }

    private fun claimLastUserTurn(): VoiceTurnRequest? = synchronized(lock) {
        val state = _state.value
        val hostId = state.targetHostId ?: return@synchronized null
        val sessionId = state.targetSessionId ?: return@synchronized null
        val index = state.turns.indexOfLast { it.role == VoiceTurnRole.USER }
        if (index < 0) return@synchronized null
        requestSeq += 1
        val requestId = "voice-${voiceRequestCounter.incrementAndGet()}"
        pendingRequestId = requestId
        _state.value = state.copy(phase = VoiceCallPhase.THINKING, error = null)
        VoiceTurnRequest(
            seq = requestSeq,
            requestId = requestId,
            hostId = hostId,
            sessionId = sessionId,
            sessionTitle = state.targetSessionTitle,
            history = state.turns.take(index).takeLast(PROMPT_HISTORY_TURNS),
            utterance = state.turns[index].text,
            agentModel = state.agentModel,
        )
    }

    private fun sendTurn(request: VoiceTurnRequest) {
        val target = findSession(request.hostId, request.sessionId)
        val cwd = target?.workingDirectory?.trim()?.ifEmpty { null }
        val context = target?.let { sessionContext(request.hostId, it) }
            ?: VoiceSessionContext(id = request.sessionId, title = request.sessionTitle, working = false, unread = false)
        val others = otherSessions(request.hostId, request.sessionId)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val images = target?.let { chatImages(it) }.orEmpty()
            val prompt = VoiceCallPrompt.buildPrompt(
                context.copy(attachedImages = images.mapNotNull { it.label }),
                others,
                request.history,
                request.utterance,
            )
            val outcome: Result<MultibotProtocol.Event.VoiceTurnReply> = try {
                Result.success(
                    voiceTurn(
                        request.hostId,
                        request.requestId,
                        request.sessionId,
                        prompt,
                        cwd,
                        request.agentModel.wireModel,
                        request.agentModel.wireEffort,
                        images,
                    ),
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                Result.failure(failure)
            }
            finishVoiceTurn(request.seq, request.requestId, outcome)
        }
        synchronized(lock) {
            if (requestSeq != request.seq) {
                job.cancel()
                return
            }
            turnJob = job
        }
        job.start()
    }

    private suspend fun chatImages(session: TmuxSession): List<MultibotVoiceTurnImage> {
        val images = runCatching { loadChatImages(session) }.getOrDefault(emptyList())
        currentCoroutineContext().ensureActive()
        return images
    }

    private fun clearHold() {
        synchronized(lock) {
            holdSeq += 1
            holdJob?.cancel()
            holdJob = null
            turnHeld = false
        }
    }

    private fun startHoldTimer() {
        synchronized(lock) {
            holdSeq += 1
            val seq = holdSeq
            holdJob?.cancel()
            val job = scope.launch(start = CoroutineStart.LAZY) {
                holdWait()
                flushHeldTurn(seq)
            }
            holdJob = job
            job.start()
        }
    }

    private fun restartHoldTimer() {
        synchronized(lock) { if (holdJob != null) startHoldTimer() }
    }

    private fun flushHeldTurn(seq: Long) {
        val request = synchronized(lock) {
            if (holdSeq != seq || !turnHeld || !_state.value.isActive) return
            if (speechActive) {
                startHoldTimer()
                return
            }
            holdJob = null
            turnHeld = false
            claimLastUserTurn()
        }
        request?.let(::sendTurn)
    }

    private fun holdForUser(seq: Long) {
        synchronized(lock) {
            if (requestSeq != seq) return
            turnHeld = true
            _state.value = _state.value.copy(phase = VoiceCallPhase.LISTENING)
            duplex.setSpeaking(false)
        }
    }

    private fun handleSpeechActive(active: Boolean) {
        synchronized(lock) {
            speechActive = active && !_state.value.muted
            if (!active) restartHoldTimer()
        }
    }

    fun end() {
        val currentRecorder: VoiceCallRecorder?
        val currentSpeaker: VoiceCallSpeaker?
        val archive: VoiceTranscriptArchive?
        synchronized(lock) {
            archive = _state.value.transcriptArchive()
            _state.value = _state.value.copy(phase = VoiceCallPhase.OFF)
            audioJob?.cancel()
            audioJob = null
            turnJob?.cancel()
            turnJob = null
            ttsJob?.cancel()
            ttsJob = null
            sttJobs.forEach { it.cancel() }
            sttJobs.clear()
            clearHold()
            speechActive = false
            summaryJob?.cancel()
            summaryJob = null
            summarySending = false
            pendingRequestId = null
            lastSpoken = ""
            requestSeq += 1
            currentRecorder = recorder
            recorder = null
            currentSpeaker = speaker
            speaker = null
            duplex = DuplexProcessor()
        }
        runCatching { currentSpeaker?.stop() }
        runCatching { currentSpeaker?.release() }
        runCatching { currentRecorder?.stop() }
        runCatching { currentRecorder?.release() }
        runCatching { audioRouter.leaveCall() }
        updateState {
            it.copy(
                phase = VoiceCallPhase.OFF,
                levels = List(CALL_LEVEL_DOTS) { 0f },
                muted = false,
                drawerOpen = false,
                settingsOpen = false,
            )
        }
        if (archive != null) {
            scope.launch { saveTranscript(archive.hostId, archive.sessionId, archive.sessionTitle, archive.turns) }
        }
    }

    fun toggleMute() {
        val muted = !_state.value.muted
        updateState { it.copy(muted = muted, levels = if (muted) List(CALL_LEVEL_DOTS) { 0f } else it.levels) }
        synchronized(lock) {
            duplex.setMuted(muted)
            if (muted) speechActive = false
        }
    }

    fun cycleSpeed() {
        val next = _state.value.speed.next()
        updateState { it.copy(speed = next) }
        saveSpeed(next)
    }

    fun cycleTurnPace() {
        val next = synchronized(lock) {
            val pace = _state.value.turnPace.next()
            _state.value = _state.value.copy(turnPace = pace)
            duplex.setTurnPace(pace)
            pace
        }
        saveTurnPace(next)
    }

    fun cycleAgentModel() {
        val next = synchronized(lock) {
            val model = _state.value.agentModel.next()
            _state.value = _state.value.copy(agentModel = model)
            model
        }
        saveAgentModel(next)
    }

    fun toggleDrawer() {
        updateState { it.copy(drawerOpen = !it.drawerOpen) }
    }

    fun setDrawerOpen(open: Boolean) {
        updateState { it.copy(drawerOpen = open) }
    }

    fun toggleSettings() {
        updateState { it.copy(settingsOpen = !it.settingsOpen) }
    }

    fun followSession(session: TmuxSession) {
        if (_state.value.isActive) {
            pinSession(session.hostId, session)
            pushTurn(VoiceTurnRole.SYSTEM, "Switched call to ${session.displayName}")
        }
        updateState { it.copy(settingsOpen = false) }
    }

    fun sendSummary() {
        val snapshot = _state.value
        val hostId = snapshot.targetHostId ?: return
        val sessionId = snapshot.targetSessionId ?: return
        val title = snapshot.targetSessionTitle
        val summary = VoiceCallPrompt.formatCallHandoff(title, snapshot.turns) ?: return
        val already = synchronized(lock) {
            if (_state.value.summaryPosted || summarySending) {
                true
            } else {
                summarySending = true
                false
            }
        }
        if (already) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val result: Result<Unit> = try {
                sendPromptToSession(hostId, sessionId, summary)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                Result.failure(failure)
            } finally {
                synchronized(lock) { summarySending = false }
            }
            if (result.isSuccess) {
                updateState { it.copy(summaryPosted = true) }
                pushTurn(VoiceTurnRole.SYSTEM, "Sent summary to $title")
            } else {
                pushTurn(VoiceTurnRole.SYSTEM, "Could not send summary to $title")
            }
        }
        synchronized(lock) { summaryJob = job }
        job.start()
    }

    fun noteKeyPress() {
        synchronized(lock) { duplex.noteKeyPress() }
    }

    internal fun handleBargeIn() {
        if (!_state.value.isActive) return
        cancelReply()
        updateState { it.copy(phase = it.phase.bargeIn()) }
    }

    internal fun handleUtteranceAudio(pcm: ByteArray) {
        if (!_state.value.isActive || _state.value.muted) return
        val job = synchronized(lock) {
            sttJobs.removeAll { it.isCompleted }
            val previous = sttJobs.lastOrNull()
            scope.launch(start = CoroutineStart.LAZY) { transcribeInOrder(pcm, previous) }.also { sttJobs.add(it) }
        }
        job.start()
    }

    private suspend fun transcribeInOrder(pcm: ByteArray, previous: Job?) {
        val result: Result<String> = try {
            stt(pcm)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            Result.failure(failure)
        }
        previous?.join()
        currentCoroutineContext().ensureActive()
        val transcript = result.getOrNull()
        if (transcript != null) {
            if (transcript.isNotBlank()) submitUtterance(transcript)
        } else if (_state.value.isActive) {
            val message = result.exceptionOrNull()?.message?.takeIf { it.isNotBlank() } ?: "Transcription failed."
            updateState { it.copy(error = message) }
        }
    }

    override fun close() {
        end()
        scope.cancel()
    }

    private suspend fun finishVoiceTurn(
        seq: Long,
        requestId: String,
        outcome: Result<MultibotProtocol.Event.VoiceTurnReply>,
    ) {
        if (!isCurrent(seq)) return
        synchronized(lock) { if (pendingRequestId == requestId) pendingRequestId = null }
        val event = outcome.getOrNull()
        if (event == null) {
            val failure = outcome.exceptionOrNull()
            failTurn(seq, failure?.hubVersionNotice() ?: "Voice reply failed: ${failure?.message ?: "connection lost"}")
            return
        }
        val error = event.error?.trim()?.takeIf { it.isNotEmpty() }
        if (error != null) {
            failTurn(seq, "Voice reply failed: $error")
            return
        }
        if (!isCurrent(seq)) return
        updateState { it.copy(error = null) }
        val parsed = VoiceCallPrompt.parseReply(event.reply)
        if (parsed.waitForUser && parsed.spoken.isBlank() && parsed.actions.isEmpty()) {
            holdForUser(seq)
            return
        }
        if (parsed.spoken.isNotEmpty()) {
            if (!isCurrent(seq)) return
            pushTurn(VoiceTurnRole.AGENT, parsed.spoken)
        }
        for (action in parsed.actions) {
            if (!isCurrent(seq)) return
            runAction(action)
        }
        if (!isCurrent(seq)) return
        speakReply(parsed.spoken, seq)
    }

    private suspend fun runAction(action: VoiceCallAction) {
        val snapshot = _state.value
        val preferredHost = snapshot.targetHostId
        val note = when (action) {
            is VoiceCallAction.SendToSession -> {
                val session = findSession(preferredHost, action.sessionId)
                if (session == null) {
                    "Could not find session ${action.sessionId}"
                } else {
                    val result = sendPrompt(session.hostId, sessionIdOf(session), action.text)
                    if (result.isSuccess) "Sent to ${session.title}" else "Could not send to ${session.title}"
                }
            }
            is VoiceCallAction.SwitchSession -> {
                val session = findSession(preferredHost, action.sessionId)
                if (session == null) {
                    "Could not find session ${action.sessionId}"
                } else {
                    pinSession(session.hostId, session)
                    "Switched call to ${session.title}"
                }
            }
            is VoiceCallAction.HandoffToMain -> {
                val targetHost = _state.value.targetHostId
                val targetId = _state.value.targetSessionId
                if (targetHost == null || targetId == null) {
                    "Could not find the call's session"
                } else {
                    val title = _state.value.targetSessionTitle
                    val result = sendPrompt(targetHost, targetId, "From our call: ${action.summary}")
                    if (result.isSuccess) {
                        updateState { it.copy(summaryPosted = true) }
                        "Sent summary to $title"
                    } else {
                        "Could not send summary to $title"
                    }
                }
            }
        }
        pushTurn(VoiceTurnRole.SYSTEM, note)
    }

    private suspend fun sendPrompt(hostId: String, sessionId: String, text: String): Result<Unit> = try {
        sendPromptToSession(hostId, sessionId, text)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Throwable) {
        Result.failure(failure)
    }

    private fun speakReply(spoken: String, seq: Long) {
        synchronized(lock) { lastSpoken = spoken }
        val ready = synchronized(lock) { speaker }
        if (spoken.isEmpty() || ready == null) {
            if (isCurrent(seq)) {
                updateState { it.copy(phase = VoiceCallPhase.LISTENING) }
                synchronized(lock) { duplex.setSpeaking(false) }
            }
            return
        }
        val speed = _state.value.speed
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val result: Result<ByteArray> = try {
                tts(spoken, speed)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                Result.failure(failure)
            }
            finishSpeech(seq, result)
        }
        synchronized(lock) { ttsJob = job }
        job.start()
    }

    private fun finishSpeech(seq: Long, result: Result<ByteArray>) {
        val audio = result.getOrNull()
        val failure = result.exceptionOrNull()
        var playback: Pair<VoiceCallSpeaker, ByteArray>? = null
        val active = synchronized(lock) {
            if (requestSeq != seq) {
                false
            } else {
                ttsJob = null
                val currentSpeaker = speaker
                if (audio == null || audio.isEmpty() || currentSpeaker == null) {
                    val state = _state.value
                    _state.value = state.copy(
                        phase = VoiceCallPhase.LISTENING,
                        error = failure?.message?.takeIf { it.isNotBlank() } ?: state.error,
                    )
                    duplex.setSpeaking(false)
                    false
                } else {
                    _state.value = _state.value.copy(phase = _state.value.phase.startSpeaking())
                    duplex.setSpeaking(true)
                    playback = currentSpeaker to audio
                    true
                }
            }
        }
        if (active) playback?.let { (target, pcm) -> target.playPcm24k(pcm) { finishSpeaking(seq) } }
    }

    private fun finishSpeaking(seq: Long) {
        if (!isCurrent(seq)) return
        updateState { it.copy(phase = it.phase.finishSpeaking()) }
        synchronized(lock) { duplex.setSpeaking(false) }
    }

    private fun cancelReply() {
        if (resetReply()) runCatching { speaker?.stop() }
    }

    private fun resetReply(): Boolean = synchronized(lock) {
        pendingRequestId = null
        turnJob?.cancel()
        turnJob = null
        ttsJob?.cancel()
        ttsJob = null
        requestSeq += 1
        val wasSpeaking = _state.value.phase == VoiceCallPhase.SPEAKING
        duplex.setSpeaking(false)
        updateState { if (it.isActive) it.copy(phase = VoiceCallPhase.LISTENING) else it }
        wasSpeaking
    }

    private fun failTurn(seq: Long, message: String) {
        synchronized(lock) {
            if (requestSeq != seq) return@synchronized
            val state = _state.value
            _state.value = state.copy(
                phase = VoiceCallPhase.LISTENING,
                error = message,
                turns = state.turns + VoiceCallTurn(VoiceTurnRole.SYSTEM, message, state.targetSessionTitle),
            )
            duplex.setSpeaking(false)
        }
    }

    internal fun handleDuplexEvents(events: List<DuplexEvent>) {
        for (event in events) {
            when (event) {
                is DuplexEvent.Level -> if (!_state.value.muted) pushLevel(event.value)
                DuplexEvent.BargeIn -> handleBargeIn()
                is DuplexEvent.SpeechActive -> handleSpeechActive(event.active)
                is DuplexEvent.UtteranceReady -> handleUtteranceAudio(event.pcm)
            }
        }
    }

    private fun pushLevel(level: Float) {
        val bounded = if (level.isFinite() && level > 0.01f) level.coerceIn(0f, 1f) else 0f
        updateState { state ->
            if (bounded == 0f && state.levels.all { it == 0f }) state
            else state.copy(levels = state.levels.drop(1) + bounded)
        }
    }

    private fun pinSession(hostId: String, session: TmuxSession) {
        updateState {
            it.copy(
                targetHostId = hostId,
                targetSessionId = sessionIdOf(session),
                targetSessionTitle = session.title,
            )
        }
    }

    private fun pushTurn(role: VoiceTurnRole, text: String) {
        updateState { state ->
            state.copy(turns = state.turns + VoiceCallTurn(role, text, state.targetSessionTitle))
        }
    }

    private fun updateState(transform: (VoiceCallUiState) -> VoiceCallUiState) {
        synchronized(lock) { _state.value = transform(_state.value) }
    }

    private fun isCurrent(seq: Long): Boolean = synchronized(lock) { requestSeq == seq }

    private fun fail(message: String) {
        updateState { it.copy(error = message) }
    }

    private fun sessionIdOf(session: TmuxSession): String = session.multibotSessionId.ifBlank { session.name }

    private fun isCallableSession(session: TmuxSession): Boolean =
        session.isMultibot && session.multibotAgent != "shell" && !session.multibotArchived

    private fun findSession(preferredHost: String?, id: String): TmuxSession? {
        val sessions = sessionsProvider()
        val preferred = sessions.firstOrNull {
            preferredHost != null && it.hostId == preferredHost && (sessionIdOf(it) == id || it.name == id)
        }
        return preferred ?: sessions.firstOrNull { sessionIdOf(it) == id || it.name == id }
    }

    private fun sessionContext(hostId: String, session: TmuxSession): VoiceSessionContext {
        val id = sessionIdOf(session)
        val messages = recentMessagesProvider(hostId, id)
            .filter { it.second.isNotBlank() }
            .takeLast(RECENT_MESSAGES)
            .map { (role, text) -> role.trim() to text.trim().take(RECENT_MESSAGE_CHARS) }
        val recent = if (messages.isEmpty()) {
            val preview = session.preview.trim()
            if (preview.isNotEmpty()) listOf("assistant" to preview.take(RECENT_MESSAGE_CHARS)) else emptyList()
        } else {
            messages
        }
        return VoiceSessionContext(
            id = id,
            title = session.title,
            working = session.multibotWorking,
            unread = session.multibotNeedsAttention,
            recentMessages = recent,
        )
    }

    private fun otherSessions(hostId: String?, targetId: String): List<VoiceSessionContext> {
        val contexts = sessionsProvider()
            .filter(::isCallableSession)
            .filter { !(it.hostId == hostId && sessionIdOf(it) == targetId) }
            .map { session ->
                val updatedAt = session.multibotUpdatedAtMs.takeIf { it > 0L } ?: (session.lastActivityEpochSeconds * 1000L)
                updatedAt to VoiceSessionContext(
                    id = sessionIdOf(session),
                    title = session.title,
                    working = session.multibotWorking,
                    unread = session.multibotNeedsAttention,
                )
            }
            .sortedWith(
                compareByDescending<Pair<Long, VoiceSessionContext>> { it.second.working || it.second.unread }
                    .thenByDescending { it.first }
            )
        return contexts.take(OTHER_SESSIONS).map { it.second }
    }
}
