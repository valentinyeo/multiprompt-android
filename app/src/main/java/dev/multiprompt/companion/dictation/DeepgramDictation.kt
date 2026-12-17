package dev.multiprompt.companion.dictation

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.content.ContextCompat
import dev.multiprompt.companion.security.SecretStorage
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.toByteString

enum class KeySave { SAVED, NOT_A_KEY, REJECTED }

enum class DictationStatus {
    IDLE,
    CONNECTING,
    LISTENING,
    FINISHING,
    FAILED,
    ;

    val active: Boolean get() = this == CONNECTING || this == LISTENING || this == FINISHING
}

data class DictationState(
    val status: DictationStatus = DictationStatus.IDLE,
    val transcript: String = "",
    val configured: Boolean = false,
    val error: String? = null,
    val sessionKey: String? = null,
    val provider: VoiceProvider = VoiceProvider.DEEPGRAM,
    val deepgramConfigured: Boolean = false,
    val cohereConfigured: Boolean = false,
)

class DeepgramDictation(
    context: Context,
    private val secrets: SecretStorage,
    private val micFactory: () -> MicSource? = { AudioRecordMicSource.create() },
    private val socketFactory: ((Request, WebSocketListener) -> WebSocket)? = null,
    private val usageLog: DictationUsageLog = DictationUsageLog(PreferencesDictationUsageStore(context)),
    keyChecker: (suspend (String) -> Int?)? = null,
    private val cohereTranscriber: (suspend (String, ByteArray) -> Result<String>)? = null,
) : AutoCloseable {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    @Volatile
    private var provider: VoiceProvider = VoiceProvider.fromId(prefs.getString(VOICE_PROVIDER_KEY, null))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = OkHttpClient.Builder()
        .pingInterval(15, TimeUnit.SECONDS)
        .build()
    private val keyCheck: suspend (String) -> Int? = keyChecker ?: ::checkWithDeepgram
    private val finalSegments = mutableListOf<String>()
    private val _state = MutableStateFlow(state())
    val state: StateFlow<DictationState> = _state.asStateFlow()
    private val _level = MutableStateFlow(0f)
    val level: StateFlow<Float> = _level.asStateFlow()

    private class Stream {
        val pendingAudio = ByteArrayOutputStream()
        var open = false
        var finalizeWhenOpen = false
        var closeWhenOpen = false
        var gateClosed = false
    }

    private val liveSockets = mutableMapOf<WebSocket, Stream>()
    private var socket: WebSocket? = null
    private var recorder: MicSource? = null
    private var recordingJob: Job? = null
    private var finishingJob: Job? = null
    private var cohereJob: Job? = null
    private var durationJob: Job? = null
    private var cohereAudio = ByteArrayOutputStream()
    private var cohereRequest = 0
    private var stopping = false
    private var gate: SpeechGate? = null
    private var usageRecorded = true

    fun saveApiKey(value: String): Boolean {
        val key = DeepgramKey.normalize(value) ?: return false
        store(key)
        return true
    }

    suspend fun saveCheckedApiKey(value: String): KeySave {
        val key = DeepgramKey.normalize(value) ?: return KeySave.NOT_A_KEY
        if (DeepgramKey.classify(keyCheck(key)) == DeepgramKey.Check.REJECTED) return KeySave.REJECTED
        store(key)
        return KeySave.SAVED
    }

    @Synchronized
    fun adoptAccountKey(value: String): Boolean {
        if (secrets.get(API_KEY_SECRET_ID) != null) return false
        val key = DeepgramKey.normalize(value) ?: return false
        store(key)
        return true
    }

    fun saveCohereApiKey(value: String): Boolean {
        val key = CohereKey.normalize(value) ?: return false
        storeCohere(key)
        return true
    }

    fun deepgramApiKey(): String? = secrets.get(API_KEY_SECRET_ID)
        ?.toString(Charsets.UTF_8)
        ?.let(DeepgramKey::normalize)

    fun cohereApiKey(): String? = secrets.get(COHERE_API_KEY_SECRET_ID)
        ?.toString(Charsets.UTF_8)
        ?.let(CohereKey::normalize)

    fun currentVoiceProvider(): VoiceProvider = provider

    @Synchronized
    fun adoptCohereAccountKey(value: String): Boolean {
        if (secrets.get(COHERE_API_KEY_SECRET_ID) != null) return false
        val key = CohereKey.normalize(value) ?: return false
        storeCohere(key)
        return true
    }

    @Synchronized
    fun setProvider(value: VoiceProvider) {
        if (value == provider) return
        discard()
        provider = value
        prefs.edit().putString(VOICE_PROVIDER_KEY, value.id).apply()
        _state.value = state()
    }

    @Synchronized
    private fun store(key: String) {
        secrets.put(API_KEY_SECRET_ID, key.toByteArray(Charsets.UTF_8))
        refreshConfigured()
    }

    @Synchronized
    private fun storeCohere(key: String) {
        secrets.put(COHERE_API_KEY_SECRET_ID, key.toByteArray(Charsets.UTF_8))
        refreshConfigured()
    }

    private fun refreshConfigured() {
        val deepgram = secrets.get(API_KEY_SECRET_ID) != null
        val cohere = secrets.get(COHERE_API_KEY_SECRET_ID) != null
        _state.update {
            it.copy(
                configured = configuredFor(it.provider, deepgram, cohere),
                deepgramConfigured = deepgram,
                cohereConfigured = cohere,
                error = null,
            )
        }
    }

    private fun configuredFor(provider: VoiceProvider, deepgram: Boolean, cohere: Boolean): Boolean =
        if (provider == VoiceProvider.COHERE) cohere else deepgram

    private fun state(
        status: DictationStatus = DictationStatus.IDLE,
        transcript: String = "",
        error: String? = null,
        sessionKey: String? = null,
        provider: VoiceProvider = this.provider,
        deepgramConfigured: Boolean = secrets.get(API_KEY_SECRET_ID) != null,
        cohereConfigured: Boolean = secrets.get(COHERE_API_KEY_SECRET_ID) != null,
    ): DictationState = DictationState(
        status = status,
        transcript = transcript,
        configured = configuredFor(provider, deepgramConfigured, cohereConfigured),
        error = error,
        sessionKey = sessionKey,
        provider = provider,
        deepgramConfigured = deepgramConfigured,
        cohereConfigured = cohereConfigured,
    )

    private suspend fun checkWithDeepgram(key: String): Int? = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url("https://${DeepgramEndpoint.HOSTS.last()}/v1/listen?model=nova-3")
                .header("Authorization", "Token $key")
                .post(ByteArray(0).toRequestBody("audio/wav".toMediaType()))
                .build()
            client.newCall(request).execute().use { it.code }
        }.getOrNull()
    }

    @Synchronized
    fun removeApiKey() {
        discard()
        secrets.remove(API_KEY_SECRET_ID)
        _state.value = state()
    }

    @Synchronized
    fun removeCohereApiKey() {
        discard()
        secrets.remove(COHERE_API_KEY_SECRET_ID)
        _state.value = state()
    }

    @Synchronized
    fun start(sessionKey: String) {
        if (_state.value.status.active) return
        _state.value = state(sessionKey = sessionKey)
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            fail("Microphone permission is required")
            return
        }
        if (provider == VoiceProvider.COHERE) startCohere(sessionKey) else startDeepgram(sessionKey)
    }

    private fun startDeepgram(sessionKey: String) {
        val apiKey = secrets.get(API_KEY_SECRET_ID)
            ?.toString(Charsets.UTF_8)
            ?.let { DeepgramKey.normalize(it) ?: it.trim() }
            ?.takeIf(String::isNotBlank)
            ?: run {
                _state.value = state(error = "Add a Deepgram API key", sessionKey = sessionKey)
                return
            }

        finishingJob?.cancel()
        cancelSockets()
        finalSegments.clear()
        stopping = false
        gate = SpeechGate()
        usageRecorded = false
        _state.value = state(status = DictationStatus.LISTENING, sessionKey = sessionKey)
        val mic = openMicrophone() ?: return
        startRecorder(mic, apiKey)
        durationJob = scope.launch {
            delay(SpeechGate.MAX_DURATION_MS.toLong())
            stop()
        }
    }

    private fun startCohere(sessionKey: String) {
        if (cohereKey() == null) {
            _state.value = state(error = COHERE_KEY_MISSING, sessionKey = sessionKey)
            return
        }
        finishingJob?.cancel()
        cohereJob?.cancel()
        cancelSockets()
        finalSegments.clear()
        cohereAudio = ByteArrayOutputStream()
        stopping = false
        gate = null
        usageRecorded = true
        _state.value = state(status = DictationStatus.LISTENING, sessionKey = sessionKey)
        val mic = openMicrophone() ?: return
        startCohereRecorder(mic)
        durationJob = scope.launch {
            delay(SpeechGate.MAX_DURATION_MS.toLong())
            stop()
        }
    }

    private fun openMicrophone(): MicSource? {
        val mic = try {
            micFactory()
        } catch (_: SecurityException) {
            fail("Microphone permission was removed")
            return null
        } catch (_: IllegalArgumentException) {
            null
        }
        recorder = mic
        if (mic == null || !runCatching { mic.start() }.getOrDefault(false)) {
            fail("The microphone could not be initialized")
            return null
        }
        return mic
    }

    @Synchronized
    fun stop() {
        if (!_state.value.status.active || stopping) return
        stopping = true
        stopRecorder()
        recordUsage()
        if (provider == VoiceProvider.COHERE) {
            finishCohere()
            return
        }
        if (liveSockets.isEmpty()) {
            finishWithoutError()
            return
        }
        _state.update { it.copy(status = DictationStatus.FINISHING) }
        socket?.let { active ->
            liveSockets[active]?.let { stream -> finalizeStream(active, stream) }
        }
        finishingJob?.cancel()
        finishingJob = scope.launch {
            delay(FINAL_RESULT_WAIT_MS)
            synchronized(this@DeepgramDictation) {
                liveSockets.forEach { (active, stream) -> closeStream(active, stream) }
            }
            delay(FINAL_RESULT_WAIT_MS)
            synchronized(this@DeepgramDictation) {
                if (stopping) {
                    cancelSockets()
                    finishWithoutError()
                }
            }
        }
    }

    fun onAppBackgrounded() = stop()

    @Synchronized
    fun discard() {
        finishingJob?.cancel()
        finishingJob = null
        cohereJob?.cancel()
        cohereJob = null
        cohereRequest++
        stopRecorder()
        recordUsage()
        cancelSockets()
        stopping = false
        finalSegments.clear()
        cohereAudio = ByteArrayOutputStream()
        _state.value = state()
    }

    private fun startRecorder(mic: MicSource, apiKey: String) {
        recordingJob = scope.launch {
            val buffer = ByteArray(AUDIO_BUFFER_BYTES)
            try {
                while (isActive) {
                    val count = mic.read(buffer)
                    if (count == 0) {
                        delay(10)
                        continue
                    }
                    synchronized(this@DeepgramDictation) {
                        if (recorder !== mic || stopping) return@launch
                        if (count < 0) {
                            fail("The microphone could not be read")
                            return@launch
                        }
                        _level.value = AudioLevel.of(buffer, count)
                        gate?.process(buffer, count)?.forEach { action ->
                            if (recorder === mic && !stopping) handleAction(action, apiKey)
                        }
                    }
                }
            } catch (_: Exception) {
                synchronized(this@DeepgramDictation) {
                    if (recorder === mic && !stopping) fail("The microphone could not be read")
                }
            }
        }
    }

    private fun startCohereRecorder(mic: MicSource) {
        recordingJob = scope.launch {
            val buffer = ByteArray(AUDIO_BUFFER_BYTES)
            try {
                while (isActive) {
                    val count = mic.read(buffer)
                    if (count == 0) {
                        delay(10)
                        continue
                    }
                    synchronized(this@DeepgramDictation) {
                        if (recorder !== mic || stopping) return@launch
                        if (count < 0) {
                            fail("The microphone could not be read")
                            return@launch
                        }
                        _level.value = AudioLevel.of(buffer, count)
                        val room = MAX_COHERE_AUDIO_BYTES - cohereAudio.size()
                        if (room > 0) cohereAudio.write(buffer, 0, minOf(count, room))
                        if (cohereAudio.size() >= MAX_COHERE_AUDIO_BYTES) stop()
                    }
                }
            } catch (_: Exception) {
                synchronized(this@DeepgramDictation) {
                    if (recorder === mic && !stopping) fail("The microphone could not be read")
                }
            }
        }
    }

    private fun finishCohere() {
        val pcm = cohereAudio.toByteArray()
        cohereAudio = ByteArrayOutputStream()
        if (pcm.isEmpty()) {
            finishWithoutError()
            return
        }
        _state.update { it.copy(status = DictationStatus.FINISHING) }
        cohereJob?.cancel()
        val request = ++cohereRequest
        cohereJob = scope.launch {
            val apiKey = cohereKey()
            val result = if (apiKey == null) {
                Result.failure(IllegalStateException(COHERE_KEY_MISSING))
            } else {
                val transcriber: suspend (String, ByteArray) -> Result<String> = cohereTranscriber ?: { key, audio ->
                    withContext(Dispatchers.IO) { CohereTranscribe.transcribe(client, key, audio) }
                }
                try {
                    transcriber(apiKey, pcm)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (problem: Throwable) {
                    Result.failure(problem)
                }
            }
            synchronized(this@DeepgramDictation) {
                if (request != cohereRequest) return@synchronized
                cohereJob = null
                stopping = false
                recordCohereUsage(pcm)
                result
                    .onSuccess { text -> _state.update { it.copy(transcript = text, status = DictationStatus.IDLE, error = null) } }
                    .onFailure { problem -> fail(problem.message ?: "Cohere transcription failed") }
            }
        }
    }

    private fun recordCohereUsage(pcm: ByteArray) {
        val seconds = pcm.size.toDouble() / (SpeechGate.SAMPLE_RATE * 2)
        val total = usageLog.add(seconds)
        Log.i("Dictation", "Uploaded ${seconds}s to Cohere; ${total}s total today")
    }

    private fun cohereKey(): String? = secrets.get(COHERE_API_KEY_SECRET_ID)
        ?.toString(Charsets.UTF_8)
        ?.let(CohereKey::normalize)

    private fun handleAction(action: GateAction, apiKey: String) {
        when (action) {
            GateAction.OpenStream -> openSocket(apiKey, 0, Stream())
            is GateAction.Send -> if (!sendOrBufferAudio(action.bytes)) fail("Dictation audio could not be sent")
            GateAction.KeepAlive -> socket?.let { active ->
                if (liveSockets[active]?.open == true) active.send("""{"type":"KeepAlive"}""")
            }
            GateAction.Finalize -> socket?.let { active ->
                liveSockets[active]?.let { finalizeStream(active, it) }
            }
            GateAction.CloseStream -> socket?.let { active ->
                liveSockets[active]?.let {
                    it.gateClosed = true
                    closeStream(active, it)
                }
                socket = null
            }
            is GateAction.StopDictation -> stop()
        }
    }

    private fun acceptTranscript(result: DeepgramTranscript) {
        if (result.isFinal) finalSegments += result.text
        val finalText = finalSegments.joinToString(" ")
        val combined = if (result.isFinal) {
            finalText
        } else {
            listOf(finalText, result.text).filter(String::isNotBlank).joinToString(" ")
        }
        _state.update { it.copy(transcript = combined) }
    }

    private fun stopRecorder() {
        _level.value = 0f
        val activeRecorder = recorder
        recorder = null
        runCatching { activeRecorder?.stop() }
        runCatching { activeRecorder?.release() }
        recordingJob?.cancel()
        recordingJob = null
        durationJob?.cancel()
        durationJob = null
    }

    private fun recordUsage() {
        if (usageRecorded) return
        usageRecorded = true
        val seconds = gate?.sentSeconds ?: 0.0
        val total = usageLog.add(seconds)
        Log.i("Dictation", "Streamed ${seconds}s this dictation; ${total}s total today")
    }

    private fun fail(message: String) {
        stopRecorder()
        recordUsage()
        cancelSockets()
        cohereAudio = ByteArrayOutputStream()
        cohereRequest++
        cohereJob?.cancel()
        cohereJob = null
        stopping = false
        _state.update { it.copy(status = DictationStatus.FAILED, error = message) }
    }

    private fun sendOrBufferAudio(buffer: ByteArray): Boolean {
        val active = socket ?: return false
        val stream = liveSockets[active] ?: return false
        if (stream.open) return active.send(buffer.toByteString())
        if (stream.pendingAudio.size() + buffer.size > MAX_PENDING_AUDIO_BYTES) return false
        stream.pendingAudio.write(buffer)
        return true
    }

    private fun finalizeStream(active: WebSocket, stream: Stream) {
        if (stream.open) active.send("""{"type":"Finalize"}""") else stream.finalizeWhenOpen = true
    }

    private fun closeStream(active: WebSocket, stream: Stream) {
        if (stream.open) {
            active.send("""{"type":"CloseStream"}""")
            active.close(1000, "Dictation complete")
        } else {
            stream.closeWhenOpen = true
        }
    }

    private fun cancelSockets() {
        val sockets = liveSockets.keys.toList()
        liveSockets.clear()
        socket = null
        sockets.forEach { it.cancel() }
    }

    @Synchronized
    override fun close() {
        discard()
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
        scope.cancel()
    }

    private fun openSocket(apiKey: String, hostIndex: Int, stream: Stream) {
        val request = Request.Builder()
            .url(DeepgramEndpoint.url(hostIndex))
            .header("Authorization", "Token $apiKey")
            .build()
        val listener = Listener(apiKey, hostIndex)
        val active = socketFactory?.invoke(request, listener) ?: client.newWebSocket(request, listener)
        liveSockets[active] = stream
        socket = active
    }

    private inner class Listener(
        private val apiKey: String,
        private val hostIndex: Int,
    ) : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) = synchronized(this@DeepgramDictation) {
            val stream = liveSockets[webSocket] ?: run {
                webSocket.cancel()
                return@synchronized
            }
            stream.open = true
            if (stream.pendingAudio.size() > 0) {
                val sent = webSocket.send(stream.pendingAudio.toByteArray().toByteString())
                stream.pendingAudio.reset()
                if (!sent && !stream.gateClosed) {
                    fail("Dictation audio could not be sent")
                    return@synchronized
                }
            }
            if (stream.finalizeWhenOpen) {
                stream.finalizeWhenOpen = false
                finalizeStream(webSocket, stream)
            }
            if (stream.closeWhenOpen) {
                stream.closeWhenOpen = false
                closeStream(webSocket, stream)
            }
        }

        override fun onMessage(webSocket: WebSocket, text: String) = synchronized(this@DeepgramDictation) {
            if (webSocket in liveSockets) DeepgramTranscriptParser.parse(text)?.let(::acceptTranscript)
            Unit
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = synchronized(this@DeepgramDictation) {
            val stream = liveSockets.remove(webSocket) ?: return@synchronized
            if (socket === webSocket) socket = null
            if (stopping) {
                if (liveSockets.isEmpty()) finishWithoutError()
            } else if (!stream.gateClosed) {
                finishWithoutError()
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = synchronized(this@DeepgramDictation) {
            val stream = liveSockets.remove(webSocket) ?: return@synchronized
            if (socket === webSocket) socket = null
            if (stopping) {
                if (liveSockets.isEmpty()) finishWithoutError()
            } else if (!stream.gateClosed) {
                if (DeepgramEndpoint.shouldTryNextHost(hostIndex, response?.code, stream.open, stopping)) {
                    openSocket(apiKey, hostIndex + 1, stream)
                } else {
                    fail(DeepgramEndpoint.failureMessage(response?.code, t))
                }
            }
        }
    }

    private fun finishWithoutError() {
        stopRecorder()
        recordUsage()
        cancelSockets()
        stopping = false
        cohereAudio = ByteArrayOutputStream()
        _state.update { it.copy(status = DictationStatus.IDLE) }
    }

    private companion object {
        const val API_KEY_SECRET_ID = "deepgram_api_key"
        const val COHERE_API_KEY_SECRET_ID = "cohere_api_key"
        const val COHERE_KEY_MISSING = "Add a Cohere API key in Settings -> Voice"
        const val PREFS = "dictation_prefs"
        const val VOICE_PROVIDER_KEY = "voice_provider"
        const val AUDIO_BUFFER_BYTES = 3_200
        const val MAX_PENDING_AUDIO_BYTES = SpeechGate.SAMPLE_RATE * 2 * 8
        const val MAX_COHERE_AUDIO_BYTES = SpeechGate.SAMPLE_RATE * 2 * 10 * 60
        const val FINAL_RESULT_WAIT_MS = 1_200L
    }
}
