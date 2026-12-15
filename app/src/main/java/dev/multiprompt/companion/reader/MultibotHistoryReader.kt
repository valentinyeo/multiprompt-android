package dev.multiprompt.companion.reader

import dev.multiprompt.companion.model.TmuxSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.coroutineContext

class MultibotHistoryReader(
    private val connection: MultibotConnection,
    private val session: TmuxSession,
    private val pollGate: ChatPollGate,
    private val onWorking: (Boolean) -> Unit,
    private val onStatus: (ReaderStatus) -> Unit,
    private val onPromptFailed: (String) -> Unit = {},
    private val onPermission: (MultibotProtocol.Event) -> Unit = {},
) : ChatHistorySource, AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(ChatHistoryState())
    override val state = _state.asStateFlow()
    override val hostClosed = MutableStateFlow<Set<String>>(emptySet()).asStateFlow()
    override val hostError = MutableStateFlow<String?>(null).asStateFlow()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var nearTop = false

    init {
        pollGate.launchIn(scope) {
            try {
                while (isActive) {
                    onStatus(ReaderStatus.Connecting)
                    try {
                        coroutineScope {
                            val pages = launch {
                                for (unused in wake) loadOlderWhileAtTop()
                            }
                            try {
                                connection.watchSession(session) { event ->
                                    when (event) {
                                        is MultibotProtocol.Event.History -> {
                                            _state.update {
                                                it.copy(
                                                    history = it.history.applyMultibot(session.hostId, event, keepOlder = true),
                                                    loaded = true,
                                                    connected = true,
                                                    retrying = false,
                                                    connectionError = null,
                                                )
                                            }
                                            onWorking(session.multibotWorking)
                                            if (nearTop) wake.trySend(Unit)
                                        }
                                        is MultibotProtocol.Event.HistoryAppend -> {
                                            _state.update { it.copy(history = it.history.appendMultibot(event), connected = true, retrying = false, connectionError = null) }
                                            event.working?.let(onWorking)
                                        }
                                        is MultibotProtocol.Event.PromptQueueSnapshot ->
                                            _state.update { it.copy(history = it.history.replaceQueuedMultibot(event.items)) }
                                        is MultibotProtocol.Event.PromptStatus -> when (event.status) {
                                            "queued" -> _state.update { it.copy(history = it.history.queueMultibot(MultibotQueuedPrompt(event.messageId, event.preview.orEmpty()))) }
                                            "sent", "forcing", "canceled", "cancelled", "not_found" ->
                                                _state.update { it.copy(history = it.history.dropQueuedMultibot(event.messageId)) }
                                            "failed" -> {
                                                _state.update { it.copy(history = it.history.dropQueuedMultibot(event.messageId)) }
                                                onPromptFailed(event.detail.ifBlank { "Prompt failed on server" })
                                            }
                                            else -> Unit
                                        }
                                        is MultibotProtocol.Event.PermissionRequest, is MultibotProtocol.Event.PermissionResolved -> onPermission(event)
                                        else -> Unit
                                    }
                                    onStatus(ReaderStatus.Live)
                                }
                            } finally { pages.cancel() }
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        val message = failure.message ?: "Multibot daemon disconnected"
                        _state.update { it.copy(connected = false, retrying = true, connectionError = message) }
                        onStatus(ReaderStatus.Failed(message))
                        withTimeoutOrNull(3_000) { wake.receive() }
                    }
                }
            } finally {
                _state.update { it.copy(connected = false) }
            }
        }
    }

    private fun canLoadOlder(): Boolean {
        val current = _state.value
        return nearTop && current.loaded && current.history.more && current.history.start > 0
    }

    private suspend fun loadOlderWhileAtTop() {
        var consecutiveErrors = 0
        while (coroutineContext.isActive && canLoadOlder()) {
            val history = _state.value.history
            val page = try {
                connection.readOlderHistory(session, history.start)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                _state.update { it.copy(connectionError = failure.message ?: "Could not load older messages") }
                consecutiveErrors++
                if (consecutiveErrors > MAX_OLDER_RETRIES) return
                delay(RETRY_BACKOFF_MS)
                continue
            }
            consecutiveErrors = 0
            _state.update { it.copy(history = it.history.applyMultibot(session.hostId, page, older = true), connectionError = null) }
            if (_state.value.history.start >= history.start) return
        }
    }

    override fun nudge(): Boolean = wake.trySend(Unit).isSuccess
    override fun nearTop(value: Boolean) {
        nearTop = value
        if (value) wake.trySend(Unit)
    }

    fun recordQueued(queueId: String, text: String) {
        _state.update { it.copy(history = it.history.queueMultibot(MultibotQueuedPrompt(queueId, text))) }
    }

    fun clearQueued(queueId: String) {
        _state.update { it.copy(history = it.history.dropQueuedMultibot(queueId)) }
    }

    fun surfaceFailure(message: String) {
        _state.update { it.copy(messageError = message) }
    }

    override fun close() { scope.cancel() }

    private companion object {
        const val RETRY_BACKOFF_MS = 1_000L
        const val MAX_OLDER_RETRIES = 2
    }
}
