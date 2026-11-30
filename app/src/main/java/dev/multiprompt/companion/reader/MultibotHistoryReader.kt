package dev.multiprompt.companion.reader

import dev.multiprompt.companion.model.TmuxSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class MultibotHistoryReader(
    private val connection: MultibotConnection,
    private val session: TmuxSession,
    private val pollGate: ChatPollGate,
    private val onWorking: (Boolean) -> Unit,
    private val onStatus: (ReaderStatus) -> Unit,
    private val onPromptFailed: (String) -> Unit = {},
) : ChatHistorySource, AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(ChatHistoryState())
    override val state = _state.asStateFlow()
    override val hostClosed = MutableStateFlow<Set<String>>(emptySet()).asStateFlow()
    override val hostError = MutableStateFlow<String?>(null).asStateFlow()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var nearTop = false

    init {
        pollGate.launchIn(scope) {
            try {
                while (isActive) {
                    onStatus(ReaderStatus.Connecting)
                    try {
                        coroutineScope {
                            val pages = launch {
                                for (unused in wake) {
                                    val history = state.value.history
                                    if (!nearTop || !state.value.loaded || !history.more || history.start <= 0) continue
                                    try {
                                        val page = connection.readOlderHistory(session, history.start, knownProbe = history.probe.takeIf { it.isNotBlank() })
                                        _state.update { it.copy(history = it.history.applyMultibot(session.hostId, page, older = true), connectionError = null) }
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (failure: Exception) {
                                        _state.update { it.copy(connectionError = failure.message ?: "Could not load older messages") }
                                    }
                                }
                            }
                            try {
                                connection.watchSession(session) { event ->
                                    when (event) {
                                        is MultibotProtocol.Event.History -> {
                                            _state.update { it.copy(history = it.history.applyMultibot(session.hostId, event), loaded = true, connected = true, retrying = false, connectionError = null) }
                                            onWorking(session.multibotWorking)
                                        }
                                        is MultibotProtocol.Event.HistoryAppend -> {
                                            _state.update { it.copy(history = it.history.appendMultibot(event), connected = true, retrying = false, connectionError = null) }
                                            event.working?.let(onWorking)
                                        }
                                        is MultibotProtocol.Event.PromptStatus -> when (event.status) {
                                            "queued" -> _state.update { it.copy(history = it.history.queueMultibot(MultibotQueuedPrompt(event.messageId, ""))) }
                                            "sent", "canceled", "cancelled", "not_found" ->
                                                _state.update { it.copy(history = it.history.dropQueuedMultibot(event.messageId)) }
                                            "failed" -> {
                                                _state.update { it.copy(history = it.history.dropQueuedMultibot(event.messageId)) }
                                                onPromptFailed(event.detail.ifBlank { "Prompt failed on server" })
                                            }
                                            else -> Unit
                                        }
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
}
