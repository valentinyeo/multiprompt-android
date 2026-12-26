package dev.multiprompt.companion.reader

import dev.multiprompt.companion.model.TmuxSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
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
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext

internal const val MIN_VISIBLE_MESSAGES = 25

internal fun needsSparseBackfill(messages: List<MultibotMessage>): Boolean =
    messages.count(::isReadable) < MIN_VISIBLE_MESSAGES

private fun isReadable(message: MultibotMessage): Boolean =
    (message.role == "user" || message.role == "assistant") &&
        (message.text.isNotBlank() || message.todos.isNotEmpty() || message.blocks.any { block ->
            when (block) {
                is MultibotMessageBlock.ToolUse -> false
                is MultibotMessageBlock.Text -> block.text.isNotBlank()
                else -> true
            }
        })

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
    private val manualOlderRequested = AtomicBoolean(false)
    @Volatile private var autoBackfillPages = 0
    @Volatile private var stalledStart: Long? = null

    init {
        pollGate.launchIn(scope) {
            try {
                while (isActive) {
                    onStatus(ReaderStatus.Connecting)
                    try {
                        coroutineScope {
                            val pages = launch {
                                for (unused in wake) loadOlderPages()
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
                                            wake.trySend(Unit)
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
                        val message = failure.userMessage() ?: "Multibot daemon disconnected"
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

    private fun nextOlderTrigger(): OlderTrigger? {
        val current = _state.value
        if (!current.loaded) return null
        val requested = manualOlderRequested.getAndSet(false)
        val history = current.history
        return when {
            !history.more || history.start <= 0 -> null
            requested -> OlderTrigger.MANUAL
            history.start == stalledStart -> null
            nearTop -> OlderTrigger.NEAR_TOP
            autoBackfillPages < MAX_AUTO_BACKFILL_PAGES && needsSparseBackfill(history.multibotMessages) -> OlderTrigger.BACKFILL
            else -> null
        }
    }

    private suspend fun loadOlderPages() {
        var consecutiveErrors = 0
        while (coroutineContext.isActive) {
            val trigger = nextOlderTrigger() ?: return
            if (trigger == OlderTrigger.MANUAL) consecutiveErrors = 0
            if (trigger == OlderTrigger.BACKFILL) autoBackfillPages++
            if (loadOlderPage(_state.value.history.start)) {
                consecutiveErrors = 0
                delay(PAGE_PAUSE_MS)
            } else {
                consecutiveErrors++
                if (consecutiveErrors > MAX_OLDER_RETRIES) return
                delay(RETRY_BACKOFF_MS)
            }
        }
    }

    private suspend fun loadOlderPage(start: Long): Boolean {
        _state.update { it.copy(loadingOlder = true, olderError = null) }
        try {
            val page = connection.readOlderHistory(session, start)
            val advanced = (page.oldestOffset ?: 0L) < start
            if (!advanced) stalledStart = page.oldestOffset
            _state.update {
                if (it.history.start != start) it
                else it.copy(
                    history = it.history.applyMultibot(session.hostId, page, older = true),
                    olderError = if (advanced) null else OLDER_FAILED,
                )
            }
            return true
        } catch (timeout: TimeoutCancellationException) {
            _state.update { it.copy(olderError = OLDER_FAILED) }
            return false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            _state.update { it.copy(olderError = failure.userMessage() ?: OLDER_FAILED) }
            return false
        } finally {
            _state.update { it.copy(loadingOlder = false) }
        }
    }

    override fun nudge(): Boolean = wake.trySend(Unit).isSuccess
    override fun nearTop(value: Boolean) {
        nearTop = value
        if (value) wake.trySend(Unit)
    }

    override fun requestOlder() {
        manualOlderRequested.set(true)
        wake.trySend(Unit)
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

    private enum class OlderTrigger { MANUAL, NEAR_TOP, BACKFILL }

    private companion object {
        const val RETRY_BACKOFF_MS = 1_000L
        const val MAX_OLDER_RETRIES = 2
        const val MAX_AUTO_BACKFILL_PAGES = 6
        const val PAGE_PAUSE_MS = 150L
        const val OLDER_FAILED = "Could not load earlier messages"
    }
}
