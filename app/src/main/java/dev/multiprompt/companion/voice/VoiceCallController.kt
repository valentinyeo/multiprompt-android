package dev.multiprompt.companion.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import dev.multiprompt.companion.dictation.AudioLevel
import dev.multiprompt.companion.dictation.DeepgramEndpoint
import dev.multiprompt.companion.dictation.DeepgramTranscript
import dev.multiprompt.companion.dictation.DeepgramTranscriptParser
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.toByteString

class VoiceCallController(
    context: Context,
    private val apiKey: () -> String?,
    private val voiceTurn: suspend (hostId: String, sessionId: String, prompt: String) -> Result<String>,
    private val sendToSession: suspend (hostId: String, sessionId: String, text: String) -> Result<Unit>,
    private val switchSession: (query: String) -> String?,
    private val openSessionTitles: () -> List<String>,
    private val beforeStart: () -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
) : AutoCloseable {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val client = OkHttpClient.Builder().pingInterval(15, TimeUnit.SECONDS).build()
    private val route = CallAudioRoute(appContext)
    private val speaker: VoiceSpeaker = DeepgramTtsPlayer(client, apiKey)
    private val _state = MutableStateFlow(
        VoiceCallUiState(
            voiceId = VoiceCallVoice.fromId(prefs.getString(VOICE_KEY, null)).id,
            speed = VoiceCallSpeed.nearest(prefs.getFloat(SPEED_KEY, VoiceCallSpeed.DEFAULT.value)).value,
        ),
    )
    val state: StateFlow<VoiceCallUiState> = _state.asStateFlow()

    @Volatile private var recentMessages: List<Pair<String, String>> = emptyList()
    @Volatile private var callGeneration = 0
    @Volatile private var socket: WebSocket? = null
    @Volatile private var socketOpen = false
    private var mic: CallMicSource? = null
    private var micJob: Job? = null
    private var turnJob: Job? = null
    private var speakJob: Job? = null
    private var commitJob: Job? = null
    private var speechToken = 0
    private var lastSpoken = ""
    private var echoGuardUntil = 0L
    private var reconnects = 0
    private val finals = mutableListOf<String>()

    private fun dispatch(event: VoiceCallEvent) = _state.update { VoiceCallMachine.reduce(it, event) }

    fun toggle() = if (_state.value.phase.active) hangUp() else start()

    fun start() {
        val current = _state.value
        if (current.phase.active && current.phase != VoiceCallPhase.ERROR) return
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            _state.update { it.copy(needsMicPermission = true) }
            return
        }
        stopMedia()
        val key = apiKey() ?: run {
            dispatch(VoiceCallEvent.Failed("Add a Deepgram API key to start a voice call", keyMissing = true))
            return
        }
        beforeStart()
        dispatch(VoiceCallEvent.Start)
        val generation = callGeneration
        val source = try {
            CallMicSource.create()
        } catch (_: SecurityException) {
            null
        }
        if (source == null || !runCatching { source.start() }.getOrDefault(false)) {
            source?.release()
            fail("The microphone could not be started")
            return
        }
        mic = source
        route.enter()
        openSocket(key, 0, generation)
        micJob = scope.launch(Dispatchers.IO) { pump(source, generation) }
            .also { job -> job.invokeOnCompletion { runCatching { source.release() } } }
    }

    fun onMicPermissionResult(granted: Boolean) {
        _state.update { it.copy(needsMicPermission = false) }
        if (granted) start() else dispatch(VoiceCallEvent.Failed("Allow microphone access to start a voice call"))
    }

    fun hangUp() {
        stopMedia()
        dispatch(VoiceCallEvent.HangUp)
    }

    fun toggleMute() {
        dispatch(VoiceCallEvent.ToggleMute)
        if (_state.value.muted) {
            cancelCommit()
            finals.clear()
        }
    }

    fun toggleDrawer() = dispatch(VoiceCallEvent.ToggleDrawer)

    fun toggleSettings() = dispatch(VoiceCallEvent.ToggleSettings)

    fun setVoice(id: String) {
        dispatch(VoiceCallEvent.VoiceChosen(id))
        prefs.edit().putString(VOICE_KEY, _state.value.voiceId).apply()
    }

    fun setSpeed(value: Float) {
        dispatch(VoiceCallEvent.SpeedChosen(value))
        prefs.edit().putFloat(SPEED_KEY, _state.value.speed).apply()
    }

    fun interrupt() {
        if (_state.value.phase != VoiceCallPhase.SPEAKING) return
        stopSpeaking()
        dispatch(VoiceCallEvent.BargeIn)
    }

    fun updateActiveSession(hostId: String, sessionId: String, title: String, cwd: String?, recentMessages: List<Pair<String, String>>) {
        this.recentMessages = recentMessages.takeLast(MAX_CONTEXT_MESSAGES).map { (role, text) -> role to text.take(MAX_CONTEXT_CHARS) }
        val current = _state.value
        if (current.activeHostId == hostId && current.activeSessionId == sessionId &&
            current.activeSessionTitle == title && current.activeSessionCwd == cwd
        ) return
        dispatch(VoiceCallEvent.SessionChanged(hostId, sessionId, title, cwd, clock()))
    }

    private suspend fun pump(source: CallMicSource, generation: Int) {
        val buffer = ByteArray(FRAME_BYTES)
        var lastAudioAt = clock()
        var lastLevel = 0f
        while (currentCoroutineContext().isActive && generation == callGeneration) {
            val count = try {
                source.read(buffer)
            } catch (_: Exception) {
                -1
            }
            if (count < 0) {
                scope.launch { if (generation == callGeneration) fail("The microphone could not be read") }
                return
            }
            if (count == 0) {
                delay(10)
                continue
            }
            val level = AudioLevel.of(buffer, count)
            if (abs(level - lastLevel) >= LEVEL_STEP) {
                lastLevel = level
                dispatch(VoiceCallEvent.Level(level))
            }
            val active = socket?.takeIf { socketOpen } ?: continue
            if (_state.value.muted) {
                if (clock() - lastAudioAt >= KEEP_ALIVE_MS) {
                    active.send(KEEP_ALIVE)
                    lastAudioAt = clock()
                }
            } else {
                active.send(buffer.toByteString(0, count))
                lastAudioAt = clock()
            }
        }
    }

    private fun openSocket(key: String, hostIndex: Int, generation: Int) {
        val request = Request.Builder()
            .url(DeepgramEndpoint.callUrl(hostIndex))
            .header("Authorization", "Token $key")
            .build()
        socketOpen = false
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                scope.launch {
                    if (socket !== webSocket) return@launch
                    socketOpen = true
                    dispatch(VoiceCallEvent.Connected)
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val result = DeepgramTranscriptParser.parse(text) ?: return
                scope.launch { if (socket === webSocket) onTranscript(result) }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                scope.launch { if (socket === webSocket) lostSocket(key, generation, true, null, null, hostIndex) }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                scope.launch {
                    if (socket === webSocket) lostSocket(key, generation, socketOpen, response?.code, t, hostIndex)
                }
            }
        })
    }

    private fun lostSocket(key: String, generation: Int, opened: Boolean, code: Int?, cause: Throwable?, hostIndex: Int) {
        socket = null
        socketOpen = false
        if (generation != callGeneration || !_state.value.phase.active) return
        when {
            DeepgramEndpoint.shouldTryNextHost(hostIndex, code, opened, false) -> openSocket(key, hostIndex + 1, generation)
            opened && reconnects < MAX_RECONNECTS -> {
                reconnects++
                openSocket(key, 0, generation)
            }
            else -> fail(DeepgramEndpoint.failureMessage(code, cause))
        }
    }

    private fun onTranscript(result: DeepgramTranscript) {
        val state = _state.value
        if (state.muted || !state.phase.active) return
        val speaking = state.phase == VoiceCallPhase.SPEAKING
        if ((speaking || clock() < echoGuardUntil) && isLikelyEcho(result.text, lastSpoken)) return
        if (speaking) {
            if (!shouldBargeIn(result.text, lastSpoken)) return
            stopSpeaking()
            dispatch(VoiceCallEvent.BargeIn)
        }
        cancelCommit()
        if (result.isFinal) finals += result.text
        val heard = if (result.isFinal) finals.toList() else finals + result.text
        dispatch(VoiceCallEvent.Partial(heard.joinToString(" ")))
        if (!result.isFinal) return
        if (result.speechFinal) {
            commit()
        } else {
            commitJob = scope.launch {
                delay(COMMIT_SILENCE_MS)
                commitJob = null
                commit()
            }
        }
    }

    private fun commit() {
        val text = finals.joinToString(" ").trim()
        finals.clear()
        if (text.isEmpty()) return
        val before = _state.value
        dispatch(VoiceCallEvent.UserSaid(text, clock()))
        if (_state.value.phase != VoiceCallPhase.THINKING) return
        runTurn(text, before.turns)
    }

    private fun runTurn(spoken: String, history: List<VoiceCallTurn>) {
        turnJob?.cancel()
        val state = _state.value
        val hostId = state.activeHostId
        val sessionId = state.activeSessionId
        if (hostId == null || sessionId == null) {
            dispatch(VoiceCallEvent.TurnFailed("Open a Multibot chat so the call knows what to talk about", clock()))
            return
        }
        val prompt = buildVoiceTurnPrompt(
            sessionTitle = state.activeSessionTitle.orEmpty(),
            sessionCwd = state.activeSessionCwd,
            recentSessionMessages = recentMessages,
            callTurns = history.takeLast(MAX_CALL_TURNS),
            spokenInput = spoken,
            availableSessions = openSessionTitles().filter { it != state.activeSessionTitle }.take(MAX_SESSIONS),
        )
        val generation = callGeneration
        turnJob = scope.launch {
            val result = voiceTurn(hostId, sessionId, prompt)
            if (generation != callGeneration) return@launch
            result.fold(
                onSuccess = { deliver(it) },
                onFailure = { dispatch(VoiceCallEvent.TurnFailed(it.message ?: "The voice agent did not answer", clock())) },
            )
        }
    }

    private fun deliver(raw: String) {
        val (text, actions) = parseVoiceActions(raw)
        val spoken = cleanForSpeech(text)
        dispatch(VoiceCallEvent.Reply(spoken, clock()))
        val work = actions.filterNot { it == VoiceCallAction.HangUp }
        if (work.isNotEmpty()) scope.launch { work.forEach { perform(it) } }
        val endCall = VoiceCallAction.HangUp in actions
        if (_state.value.phase == VoiceCallPhase.SPEAKING) {
            speak(spoken) { if (endCall) hangUp() }
        } else if (endCall) {
            hangUp()
        }
    }

    private suspend fun perform(action: VoiceCallAction) {
        val state = _state.value
        when (action) {
            is VoiceCallAction.SendToSession -> {
                val hostId = state.activeHostId
                val sessionId = state.activeSessionId
                val outcome = if (hostId == null || sessionId == null) {
                    "No chat to send to"
                } else {
                    sendToSession(hostId, sessionId, action.prompt).fold(
                        onSuccess = { "Sent to ${state.activeSessionTitle.orEmpty()}: ${action.prompt}" },
                        onFailure = { "Could not send: ${it.message ?: "unknown error"}" },
                    )
                }
                dispatch(VoiceCallEvent.ActionDone(outcome, clock()))
            }
            is VoiceCallAction.SwitchSession -> if (switchSession(action.query) == null) {
                dispatch(VoiceCallEvent.ActionDone("No open chat matches \"${action.query}\"", clock()))
            }
            VoiceCallAction.HangUp -> Unit
        }
    }

    private fun speak(text: String, afterwards: () -> Unit) {
        stopSpeaking()
        val token = ++speechToken
        val state = _state.value
        lastSpoken = text
        speakJob = scope.launch {
            val failure = try {
                speaker.speak(text, state.voiceId, state.speed)
                null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (problem: Exception) {
                problem
            }
            if (token != speechToken) return@launch
            speakJob = null
            echoGuardUntil = clock() + ECHO_GUARD_MS
            failure?.let { dispatch(VoiceCallEvent.TurnFailed(it.message ?: "The reply could not be played", clock())) }
            dispatch(VoiceCallEvent.SpeakingDone)
            afterwards()
        }
    }

    private fun stopSpeaking() {
        speechToken++
        speakJob?.cancel()
        speakJob = null
        speaker.stop()
        echoGuardUntil = clock() + ECHO_GUARD_MS
    }

    private fun cancelCommit() {
        commitJob?.cancel()
        commitJob = null
    }

    private fun fail(message: String) {
        stopMedia()
        dispatch(VoiceCallEvent.Failed(message))
    }

    private fun stopMedia() {
        callGeneration++
        cancelCommit()
        finals.clear()
        turnJob?.cancel()
        turnJob = null
        stopSpeaking()
        lastSpoken = ""
        micJob?.cancel()
        micJob = null
        mic?.let { runCatching { it.stop() } }
        mic = null
        socket?.let { active ->
            runCatching { active.send(CLOSE_STREAM) }
            active.close(1000, "Call ended")
        }
        socket = null
        socketOpen = false
        reconnects = 0
        route.leave()
    }

    override fun close() {
        stopMedia()
        dispatch(VoiceCallEvent.HangUp)
        scope.cancel()
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
    }

    private companion object {
        const val PREFS = "voice_call_prefs"
        const val VOICE_KEY = "voice_id"
        const val SPEED_KEY = "speed"
        const val FRAME_BYTES = 3_200
        const val LEVEL_STEP = 0.06f
        const val KEEP_ALIVE_MS = 4_000L
        const val KEEP_ALIVE = """{"type":"KeepAlive"}"""
        const val CLOSE_STREAM = """{"type":"CloseStream"}"""
        const val COMMIT_SILENCE_MS = 700L
        const val ECHO_GUARD_MS = 1_500L
        const val MAX_RECONNECTS = 3
        const val MAX_CONTEXT_MESSAGES = 8
        const val MAX_CONTEXT_CHARS = 600
        const val MAX_CALL_TURNS = 12
        const val MAX_SESSIONS = 12
    }
}
