package dev.multiprompt.companion.reader

import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.ssh.SshRepository
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.connectbot.sshlib.SshClient
import org.json.JSONObject

data class ChatHistoryState(
    val history: ChatHistory = ChatHistory(),
    val loaded: Boolean = false,
    val retrying: Boolean = false,
    val replica: MessageReplica? = null,
    val unresolved: List<MessageJournal.Entry> = emptyList(),
    val messageError: String? = null,
    val engine: Pair<Long, String>? = null,
    val connected: Boolean = false,
    val connectionError: String? = null,
    val loadingOlder: Boolean = false,
    val olderError: String? = null,
) {
    val ready: Boolean get() = loaded && connected && !retrying && messageError == null && history.sid.isNotEmpty()
}

sealed interface MessageActionResult {
    data object Applied : MessageActionResult
    data object Unknown : MessageActionResult
    data object BlockedRecovery : MessageActionResult
    data class Rejected(val reason: String) : MessageActionResult
}

class ChatHistoryConnection(
    private val repository: SshRepository,
    private val host: HostProfile,
    private val identity: ChatHistoryProtocol.Identity,
    private val script: ByteArray,
    private val cache: ChatHistoryCache,
    private val journal: MessageJournal? = null,
    private val gate: MessageGate? = null,
    private val connectedExchange: (suspend (suspend (suspend (String) -> String) -> Unit) -> Unit)? = null,
    private val sharedClient: (() -> SshClient?)? = null,
    private val onReply: (SshClient?) -> Unit = {},
    private val beforeAdmission: (suspend () -> Unit)? = null,
    private val stallMillis: Long = ConversationLoad.TIMEOUT_MS,
    internal val pollGate: ChatPollGate,
) : ChatHistorySource, AutoCloseable {
    private sealed interface Command {
        data class Submit(val text: String, val generation: Long, val result: CompletableDeferred<PromptAdmission>, val replaces: String? = null, val messageId: String? = null) : Command
        data class Action(val kind: String, val id: String, val epoch: Long?, val attempt: String?, val generation: Long, val result: CompletableDeferred<MessageActionResult>, val target: MessageJournal.Entry? = null, val line: ((Long, String) -> String)? = null) : Command {
            var mutationIssued = false

            fun interrupted(currentGeneration: Long): MessageActionResult =
                if (generation != currentGeneration && !mutationIssued) MessageActionResult.Rejected("Chat changed") else MessageActionResult.Unknown
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(ChatHistoryState())
    override val state: StateFlow<ChatHistoryState> = _state.asStateFlow()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val retryNudge = Channel<Unit>(Channel.CONFLATED)
    private val resyncs = Channel<CompletableDeferred<Unit>>(Channel.UNLIMITED)
    private val commands = Channel<Command>(Channel.UNLIMITED)
    private val token = Any()
    private val account = listOf(host.id, host.hostname, host.port.toString(), host.username, host.hostKeyType.orEmpty(), host.hostKeyFingerprint.orEmpty(), host.hostKeys.joinToString(",")).joinToString("\u0000")
    private val cacheKey = cacheKey(host, identity)
    private val provider = ChatHistoryProtocol.messageProvider(identity.agent, identity.sid)
    @Volatile private var selected = false
    @Volatile private var lastReply = System.nanoTime()
    @Volatile private var loadStarted = lastReply
    private class StalledChat : Exception("Chat stopped answering")
    private class RetryRequested : Exception("Chat reconnect requested")
    @Volatile private var freshSid: String? = null
    @Volatile private var generation = 0L
    private var hostCarry: Pair<String, MessageReplica>? = null
    private val recovered = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private val recovering = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    @Volatile private var resetFence = false
    @Volatile private var ownedKey: String? = null
    private data class ResetAck(val sid: String, val id: String, val epoch: Long, val generation: Long)
    private var resetAck: ResetAck? = null
    private var resetReply: CompletableDeferred<MessageActionResult>? = null
    private var job: Job? = null
    @Volatile private var resyncing: CompletableDeferred<Unit>? = null
    @Volatile private var nearTop = false
    @Volatile private var awaitingMessages = false
    @Volatile private var deliveryIds: List<String> = emptyList()
    private val hostDrafts = mutableMapOf<String, Map<String, String>>()
    private val sweptRows = mutableSetOf<String>()
    private val _hostClosed = MutableStateFlow<Set<String>>(emptySet())
    override val hostClosed: StateFlow<Set<String>> = _hostClosed.asStateFlow()
    private val _hostError = MutableStateFlow<String?>(null)
    override val hostError: StateFlow<String?> = _hostError.asStateFlow()

    private val visibility = pollGate.onChange(::select)

    private fun key(sid: String) = "$account\u0000$provider\u0000$sid"
    private fun wire(sid: String) = MessageProtocol.Scope(requireNotNull(provider), sid, identity.tmux)
    private fun owns(sid: String) = selected && ownedKey == key(sid) && gate?.owns(key(sid), token) == true
    private class JournalStorageFailure(cause: Exception) : Exception(cause)
    private inline fun <T> journalAccess(block: () -> T): T = try {
        block()
    } catch (failure: Exception) { throw JournalStorageFailure(failure) }
    private fun pending(sid: String) = journalAccess {
        journal?.entries().orEmpty().filter { it.account == account && it.scope.provider == provider && it.scope.sid == sid }
    }

    private fun admit(sid: String, observed: Long, block: () -> MessageJournal.Entry): MessageJournal.Entry? =
        synchronized(this) {
            if (generation != observed || !selected || ownedKey != key(sid)) null
            else gate?.ifOwned(key(sid), token, block)
        }

    private fun markIssued(sid: String, observed: Long, id: String): Boolean = synchronized(this) {
        if (generation != observed || !selected || ownedKey != key(sid)) false
        else gate?.ifOwned(key(sid), token) { journalAccess { requireNotNull(journal).markIssued(id) }; true } ?: false
    }

    @Synchronized private fun select(value: Boolean) {
        if (selected == value) return
        selected = value
        if (value) {
            lastReply = System.nanoTime()
            loadStarted = lastReply
        }
        generation++
        if (!value) {
            resetReply?.complete(MessageActionResult.Unknown)
            resetReply = null
            resetAck = null
            resetFence = freshSid?.let { sid -> runCatching { pending(sid).any { it.operation == "reset" } }.getOrDefault(true) } ?: resetFence
        }
        ownedKey?.let { gate?.release(it, token) }
        ownedKey = null
        if (value) freshSid?.let { bind(it) }
        wake.trySend(Unit)
    }

    @Synchronized private fun bind(sid: String) {
        if (freshSid != sid) {
            ownedKey?.let { gate?.release(it, token) }
            ownedKey = null
            generation++
            resetReply?.complete(MessageActionResult.Unknown)
            resetReply = null
            resetAck = null
            resetFence = runCatching { pending(sid).any { it.operation == "reset" } }.getOrDefault(true)
        }
        freshSid = sid
        if (selected && provider != null && ownedKey != key(sid)) {
            gate?.claim(key(sid), token)
            ownedKey = key(sid)
        } else if (selected && provider != null) {
            gate?.claimIfFree(key(sid), token)
        }
    }

    suspend fun submit(text: String, replaces: String? = null, messageId: String? = null): PromptAdmission {
        if (text.isBlank() || '\u0000' in text) return PromptAdmission.Rejected("Message is empty or invalid")
        val result = CompletableDeferred<PromptAdmission>()
        synchronized(this) {
            if (freshSid == null || !selected || resetFence) return PromptAdmission.Rejected("Chat is not ready")
            if (commands.trySend(Command.Submit(text, generation, result, replaces, messageId)).isFailure) return PromptAdmission.Rejected("Chat is unavailable")
        }
        wake.trySend(Unit)
        return result.await()
    }

    override fun nudge(): Boolean = retryNudge.trySend(Unit).isSuccess

    override fun actionToken(): Long = generation
    suspend fun checkStatus(id: String, observed: Long = generation) = action("status", id, observed = observed)
    override suspend fun replayUnknown(id: String, observed: Long) = action("replay", id, observed = observed)
    suspend fun retryFailed(row: MessageProtocol.Row, confirmed: Boolean, observed: Long = generation): MessageActionResult =
        if (!confirmed) MessageActionResult.Rejected("Retry requires confirmation") else action("retry", row.id, row.epoch, row.attempt, observed)
    override suspend fun dismiss(row: MessageProtocol.Row, observed: Long) = action("dismiss", row.id, row.epoch, row.attempt, observed)
    override suspend fun sendAgain(row: MessageProtocol.Row): PromptAdmission = submit(row.text, row.id)
    suspend fun editWaiting(id: String, text: String): QueuedEdit.Outcome =
        QueuedEdit.run(_state.value.replica?.messages?.get(id), text, { dismiss(it) }, { newText, replaces -> submit(newText, replaces) })
    override suspend fun removeUnknown(id: String, observed: Long) = action("removeUnknown", id, observed = observed)
    override suspend fun recoverReset(id: String, observed: Long): MessageActionResult {
        require(id.isNotEmpty())
        return action("reset", id, observed = observed)
    }

    @Synchronized fun resetConversation(): Deferred<MessageActionResult> {
        if (freshSid == null || !selected) return CompletableDeferred(MessageActionResult.Rejected("Chat is not ready"))
        generation++
        resetFence = true
        val result = CompletableDeferred<MessageActionResult>()
        if (commands.trySend(Command.Action("reset", "", null, null, generation, result)).isFailure) {
            resetFence = freshSid?.let { sid -> runCatching { pending(sid).any { it.operation == "reset" } }.getOrDefault(true) } ?: false
            result.complete(MessageActionResult.Rejected("Chat is unavailable"))
        }
        wake.trySend(Unit)
        return result
    }

    @Synchronized private fun clearUnrecordedReset(command: Command.Action, sid: String) {
        if (command.kind == "reset" && command.generation == generation && freshSid == sid &&
            pending(sid).none { it.operation == "reset" }) resetFence = false
    }

    suspend fun changeHost(change: HostChange): MessageActionResult =
        runCatching { action("host", change.name, line = change::line) }.getOrElse { if (it is CancellationException) throw it else MessageActionResult.Unknown }

    suspend fun changePiModel(model: PiModel): MessageActionResult =
        runCatching { action("host", "pi:${model.reference}", line = { id, sid -> PiModels.line(id, sid, model) }) }
            .getOrElse { if (it is CancellationException) throw it else MessageActionResult.Unknown }

    fun interruptHost(fallback: () -> Unit = {}): Boolean {
        val host = _state.value.replica?.host ?: return false
        val approval = host.request?.takeIf { it.kind == "approval" && it.id !in _hostClosed.value }
        if (approval == null && !host.running) return false
        val line: (Long, String) -> String = if (approval != null) { id, sid -> HostReply.approval(id, sid, approval.id, "cancel") }
            else { id, sid -> HostReply.interrupt(id, sid) }
        if (approval != null) _hostClosed.value = _hostClosed.value + approval.id
        scope.launch {
            val result = runCatching { action("host", approval?.id ?: "interrupt", line = line) }.getOrElse { MessageActionResult.Unknown }
            if (result != MessageActionResult.Applied) {
                if (approval != null) _hostClosed.value = _hostClosed.value - approval.id
                fallback()
            }
        }
        return true
    }

    override fun answerHost(card: PendingQuestion, choices: Set<Int>, other: String): Boolean {
        val request = _state.value.replica?.host?.request?.takeIf { it.id == card.callId && card.host == it.kind } ?: return false
        val line: (Long, String) -> String = when (request.kind) {
            "approval" -> {
                val choice = choices.singleOrNull()?.takeIf { it in HostReply.APPROVAL_LABELS.indices } ?: return false
                val decision = HostReply.decision(choice)
                fun(id: Long, sid: String): String = HostReply.approval(id, sid, request.id, decision)
            }
            "plan" -> {
                val feedback = other.trim().ifEmpty { null }
                if (feedback == null && 0 !in choices) return false
                fun(id: Long, sid: String): String = HostReply.plan(id, sid, request.id, feedback)
            }
            "question" -> {
                val answer = HostReply.answer(card, choices, other)
                if (answer.isEmpty()) return false
                val answers = synchronized(hostDrafts) {
                    (hostDrafts[request.id].orEmpty() + (card.title to answer)).also { hostDrafts[request.id] = it }
                }
                _hostClosed.value = _hostClosed.value + "${request.id}#${card.index}"
                if (request.questions.any { it.question !in answers }) return true
                val ordered = LinkedHashMap<String, String>().apply { request.questions.forEach { put(it.question, answers.getValue(it.question)) } }
                fun(id: Long, sid: String): String = HostReply.question(id, sid, request.id, ordered, false)
            }
            else -> return false
        }
        _hostError.value = null
        _hostClosed.value = _hostClosed.value + request.id
        scope.launch {
            val result = runCatching { action("host", request.id, line = line) }.getOrElse { MessageActionResult.Unknown }
            if (result != MessageActionResult.Applied) {
                synchronized(hostDrafts) { hostDrafts.remove(request.id) }
                _hostClosed.value = _hostClosed.value.filterNot { it == request.id || it.startsWith("${request.id}#") }.toSet()
                _hostError.value = (result as? MessageActionResult.Rejected)?.reason ?: "Could not send the answer"
            }
        }
        return true
    }

    private suspend fun action(kind: String, id: String, epoch: Long? = null, attempt: String? = null, observed: Long = generation, line: ((Long, String) -> String)? = null): MessageActionResult {
        val result = CompletableDeferred<MessageActionResult>()
        synchronized(this) {
            if (observed != generation) return MessageActionResult.Rejected("Chat changed")
            if (freshSid == null || !selected) return MessageActionResult.Rejected("Chat is not ready")
            val target = if (kind == "removeUnknown") _state.value.unresolved.firstOrNull { it.id == id } else null
            if (commands.trySend(Command.Action(kind, id, epoch, attempt, observed, result, target, line)).isFailure) return MessageActionResult.Rejected("Chat is unavailable")
        }
        wake.trySend(Unit)
        return result.await()
    }

    override fun nearTop(value: Boolean) { nearTop = value; if (value) wake.trySend(Unit) }
    override fun awaitingMessages(value: Boolean) { if (value != awaitingMessages) { awaitingMessages = value; if (value) wake.trySend(Unit) } }
    override fun deliveryIds(ids: List<String>) { if (deliveryIds != ids) { deliveryIds = ids; wake.trySend(Unit) } }
    fun resync(): CompletableDeferred<Unit> = CompletableDeferred<Unit>().also {
        if (resyncs.trySend(it).isFailure) it.cancel()
        wake.trySend(Unit)
    }

    private suspend fun connected(block: suspend (suspend (String) -> String) -> Unit) = coroutineScope {
        lastReply = System.nanoTime()
        loadStarted = lastReply
        val own = AtomicReference<SshClient?>()
        val watchdog = launch {
            while (true) {
                val retry = withTimeoutOrNull((stallMillis / 4).coerceAtLeast(1L)) { retryNudge.receive() } != null
                if (retry || (selected && ConversationLoad.expired(System.nanoTime(), loadStarted, lastReply, _state.value.ready, stallMillis))) {
                    own.get()?.let(::disconnectAside)
                    if (retry) throw RetryRequested() else throw StalledChat()
                }
            }
        }
        var readerClient: SshClient? = null
        val tracked: suspend (suspend (String) -> String) -> Unit = { exchange ->
            block { query -> exchange(query).also {
                lastReply = System.nanoTime()
                onReply(readerClient)
            } }
        }
        try {
            val transport = connectedExchange
            if (transport != null) {
                transport(tracked)
            } else {
                val shared = sharedClient?.invoke()
                val client = shared ?: withTimeout(20_000L) { repository.connect(host) }.also { own.set(it) }
                readerClient = client
                try {
                    repository.streamChatHistory(client, script, tracked)
                } finally {
                    if (shared == null) disconnectAside(client)
                }
            }
        } finally {
            watchdog.cancel()
        }
    }

    private fun disconnectAside(client: SshClient) {
        thread(isDaemon = true, name = "chat-disconnect") { runCatching { runBlocking { client.disconnect() } } }
    }

    fun start() {
        if (job != null) return
        cache.peek(cacheKey)?.let { _state.value = ChatHistoryState(it, loaded = true) }
        val deferredCommands = java.util.ArrayDeque<Command>()
        job = pollGate.launchIn(scope) {
            val restoreGeneration = generation
            runCatching { cache.restore(cacheKey) }.getOrNull()?.let { restored ->
                synchronized(this@ChatHistoryConnection) {
                    if (generation == restoreGeneration && freshSid == null && !ChatHistory.olderThan(_state.value.history, restored)) {
                        val unresolved = runCatching { pending(restored.sid) }
                        _state.value = ChatHistoryState(restored, loaded = true, unresolved = unresolved.getOrNull() ?: _state.value.unresolved,
                            messageError = if (unresolved.isFailure) "Local storage failure; messages cannot be safely sent" else null)
                    }
                }
            }
            var retryDelay = ReconnectBackoff.INITIAL_MS
            var requestId = 0L
            var activeCommand: Command? = null
            while (isActive) {
                var connectionGeneration = generation
                try {
                    connected { exchange ->
                            var replica: MessageReplica? = null
                            var replicaSid: String? = null
                            var wasOlder = false
                            val checked = mutableSetOf<String>()
                            var engine: Pair<Long, String>? = null
                            val snapshots = ChatHistoryProtocol.SnapshotFingerprint()
                            poll@ while (isActive) {
                                if (!selected) {
                                    wake.receive()
                                    continue@poll
                                }
                                if (provider != null && engine != null && freshSid?.let { owns(it) } == false) {
                                    withTimeoutOrNull(2_000L) { wake.receive() }
                                }
                                val historyGeneration = generation
                                var caughtUp = true
                                resyncing = resyncing ?: resyncs.tryReceive().getOrNull()
                                val current = if (resyncing != null) _state.value.history.resetSeed() else _state.value.history
                                val before = if (nearTop && !wasOlder && !current.more) current.start else 0
                                requestId++
                                val reply = exchange(ChatHistoryProtocol.request(requestId, identity,
                                    if (resyncing != null) current.copy(sid = "") else current, before, if (provider == null) deliveryIds else emptyList(), held = provider == null))
                                val repeated = resyncing == null && snapshots.same(reply)
                                val page = if (repeated) ChatHistoryProtocol.repeated(current)
                                    else ChatHistoryProtocol.parse(reply, requestId, identity) ?: error("History unavailable")
                                if (generation != historyGeneration) { replica = null; continue@poll }
                                val next = if (repeated) current else current.apply(page)
                                val clearedBy = if (next.clearedAt > current.clearedAt) next.clearedAt else 0.0
                                if (replicaSid != page.sid) {
                                    replica = null
                                    replicaSid = page.sid
                                }
                                val cycleGeneration = synchronized(this@ChatHistoryConnection) {
                                    if (generation != historyGeneration) null else { bind(page.sid); generation }
                                } ?: continue@poll
                                connectionGeneration = cycleGeneration
                                synchronized(this@ChatHistoryConnection) {
                                    if (generation == cycleGeneration) {
                                        val previous = _state.value
                                        _state.value = if (previous.history.sid == next.sid) previous.copy(history = next, loaded = true)
                                            else ChatHistoryState(next, loaded = true)
                                    }
                                }
                                if (provider != null && engine == null) {
                                    requestId++
                                    engine = MessageProtocol.engine(exchange(JSONObject().put("id", requestId).put("op", "engine_info").toString() + "\n"), requestId)
                                }
                                val messageScope = if (provider != null && engine != null) wire(page.sid) else null
                                if (messageScope != null) {
                                    pending(page.sid)
                                    if (replica == null) {
                                        val pages = mutableListOf<MessageProtocol.SnapshotPage>()
                                        var cursor: Long? = 0
                                        var snapshotId: String? = null
                                        do {
                                            val arguments = JSONObject().put("cursor", cursor)
                                            if (snapshotId != null) arguments.put("snapshot_id", snapshotId)
                                            requestId++
                                            val snapshot = MessageProtocol.snapshot(exchange(MessageProtocol.request(requestId, messageScope, "message_snapshot", arguments)), requestId, messageScope)
                                            if (generation != cycleGeneration || !owns(page.sid)) { replica = null; continue@poll }
                                            if (pages.isNotEmpty()) require(snapshot.id == pages.first().id && snapshot.epoch == pages.first().epoch && snapshot.seq == pages.first().seq)
                                            pages.add(snapshot)
                                            snapshotId = snapshot.id
                                            if (snapshot.next != null) require(snapshot.next == cursor!! + snapshot.items.size && snapshot.next > cursor!!)
                                            cursor = snapshot.next
                                            if (cursor != null) {
                                                while (true) {
                                                    val queued = commands.tryReceive().getOrNull() ?: break
                                                    val queuedGeneration = when (queued) {
                                                        is Command.Submit -> queued.generation
                                                        is Command.Action -> queued.generation
                                                    }
                                                    if (queuedGeneration != cycleGeneration) {
                                                        when (queued) {
                                                            is Command.Submit -> queued.result.complete(PromptAdmission.Rejected("Chat changed"))
                                                            is Command.Action -> queued.result.complete(MessageActionResult.Rejected("Chat changed"))
                                                        }
                                                    } else if (queued is Command.Action && queued.kind in setOf("reset", "removeUnknown")) {
                                                        activeCommand = queued
                                                        val previous = MessageReplica(snapshot.epoch, snapshot.seq)
                                                        val lock = gate?.claimIfOwned(key(page.sid), token)
                                                        if (lock == null) {
                                                            clearUnrecordedReset(queued, page.sid)
                                                            queued.result.complete(MessageActionResult.Rejected("Chat is not ready"))
                                                        } else lock.withLock {
                                                            val outcome = performAction(queued, previous, messageScope, exchange) { ++requestId }
                                                            synchronized(this@ChatHistoryConnection) {
                                                                if (queued.kind == "reset" && outcome == MessageActionResult.Applied && queued.generation == generation && owns(page.sid)) {
                                                                    resetReply = queued.result
                                                                } else {
                                                                    clearUnrecordedReset(queued, page.sid)
                                                                    queued.result.complete(outcome)
                                                                }
                                                            }
                                                        }
                                                        replica = null
                                                        continue@poll
                                                    } else deferredCommands.addLast(queued)
                                                }
                                            }
                                        } while (cursor != null)
                                        val fresh = MessageReplica.snapshot(pages)
                                        val carried = hostCarry?.takeIf { it.first == page.sid }?.second?.takeIf { it.epoch == fresh.epoch && it.cursor <= fresh.cursor }
                                        var built = fresh.copy(host = carried?.host ?: HostStream())
                                        var after = carried?.cursor ?: maxOf(0L, built.cursor - HOST_REPLAY_TAIL)
                                        while ((provider == "claude" || provider == "pi") && after < built.cursor) {
                                            requestId++
                                            val replay = MessageProtocol.events(exchange(MessageProtocol.request(requestId, messageScope, "message_events", JSONObject().put("after", after))), requestId, messageScope, after)
                                            if (generation != cycleGeneration || !owns(page.sid)) { replica = null; continue@poll }
                                            if (replay.epoch != built.epoch || replay.events.isEmpty()) break
                                            built = built.replayHost(replay.events)
                                            after = replay.next
                                            hostCarry = page.sid to built.copy(cursor = minOf(after, built.cursor))
                                        }
                                        replica = built
                                        hostCarry = page.sid to built
                                    }
                                    if (next.clearedAt > 0) {
                                        val swept = sweepCleared(page.sid, cycleGeneration, next.clearedAt, requireNotNull(replica),
                                            clearedBy > 0, messageScope, exchange) { ++requestId }
                                        if (swept == null) {
                                            replica = null
                                            continue@poll
                                        }
                                        replica = swept
                                    }
                                    for (entry in pending(page.sid).filter { it.operation == "submit" && it.id !in checked }) {
                                        requestId++
                                        val status = MessageProtocol.mutation(exchange(MessageProtocol.request(requestId, messageScope, "message_status", JSONObject().put("message_id", entry.messageId))), requestId, messageScope, entry.messageId)
                                        if (generation != cycleGeneration || !owns(page.sid)) { replica = null; continue@poll }
                                        val unsettled = pending(page.sid).none { it.operation == "reset" || (it.operation == "dismiss" && it.messageId == entry.messageId) }
                                        val epoch = entry.epoch
                                        if (status.row == null && unsettled && epoch != null && epoch < replica!!.epoch) {
                                            val dropped = synchronized(this@ChatHistoryConnection) {
                                                if (generation != cycleGeneration || !selected || ownedKey != key(page.sid)) false
                                                else gate?.ifOwned(key(page.sid), token) { journalAccess { journal?.remove(entry.id) }; true } ?: false
                                            }
                                            if (!dropped) { replica = null; continue@poll }
                                            checked.add(entry.id)
                                            continue
                                        }
                                        val lost = status.row == null && entry.text != null && epoch == replica!!.epoch && !resetFence && unsettled
                                        if (lost && !entry.issued && !markIssued(page.sid, cycleGeneration, entry.id)) { replica = null; continue@poll }
                                        if (lost) {
                                            requestId++
                                            val arguments = JSONObject().put("message_id", entry.messageId).put("text", entry.text)
                                            MessageProtocol.requiredMutation(exchange(MessageProtocol.request(requestId, messageScope, "message_submit", arguments)), requestId, messageScope, entry.messageId, entry.text)
                                            if (generation != cycleGeneration || !owns(page.sid)) { replica = null; continue@poll }
                                        }
                                        checked.add(entry.id)
                                        if (lost) { replica = null; continue@poll }
                                    }
                                    requestId++
                                    val pageEvents = MessageProtocol.events(exchange(MessageProtocol.request(requestId, messageScope, "message_events", JSONObject().put("after", replica!!.cursor))), requestId, messageScope, replica!!.cursor)
                                    if (generation != cycleGeneration || !owns(page.sid)) { replica = null; continue@poll }
                                    replica = replica!!.apply(pageEvents)
                                    hostCarry = page.sid to replica!!
                                    if (pageEvents.next < pageEvents.head) { caughtUp = false; wake.trySend(Unit) }
                                }
                                val published = synchronized(this@ChatHistoryConnection) {
                                    if (generation != cycleGeneration || freshSid != page.sid) false
                                    else if (messageScope != null) gate?.ifOwned(key(page.sid), token) {
                                        if (selected && ownedKey == key(page.sid)) {
                                            val materialized = requireNotNull(replica)
                                            val entries = pending(page.sid)
                                            entries.filter { entry ->
                                                val row = materialized.messages[entry.messageId]
                                                entry.sameChat(account, messageScope) && entry.operation == "submit" && row != null && MessageIdentity.same(row.identityText, entry.identityText) &&
                                                    (row.state == MessageProtocol.State.CANCELLED || entries.none {
                                                        it.operation == "dismiss" && !it.notRemovable && it.sameChat(entry.account, entry.scope) && it.messageId == entry.messageId && MessageIdentity.same(it.identityText, entry.identityText)
                                                    })
                                            }.forEach { journalAccess { journal?.remove(it.id) } }
                                            entries.filter { entry ->
                                                val row = materialized.messages[entry.messageId]
                                                entry.sameChat(account, messageScope) && entry.operation == "dismiss" && row != null &&
                                                    (row.state == MessageProtocol.State.CANCELLED || entry.notRemovable) &&
                                                    MessageIdentity.sameOrUnrecorded(entry.text, row.identityText)
                                            }.forEach { journalAccess { journal?.remove(it.id) } }
                                            resetFence = resetFence || pending(page.sid).any { it.operation == "reset" }
                                            val ack = resetAck
                                            if (ack != null && ack.sid == page.sid && ack.generation == cycleGeneration && materialized.epoch >= ack.epoch && pending(page.sid).any { it.id == ack.id && it.operation == "reset" }) {
                                                journalAccess { journal?.remove(ack.id) }
                                                resetAck = null
                                                resetFence = false
                                                resetReply?.complete(MessageActionResult.Applied)
                                                resetReply = null
                                            }
                                            _state.value = ChatHistoryState(next, loaded = true, connected = true, replica = replica, unresolved = pending(page.sid), engine = engine)
                                            if (next != current) runCatching { cache.save(cacheKey, next) }
                                            true
                                        } else false
                                    } ?: false else {
                                        _state.value = ChatHistoryState(next, loaded = true, connected = true, replica = replica, unresolved = pending(page.sid), engine = engine,
                                            messageError = if (provider != null && engine == null) "Shared messaging is unavailable on this host" else null)
                                        if (next != current) runCatching { cache.save(cacheKey, next) }
                                        true
                                    }
                                }
                                if (!published) { replica = null; continue@poll }
                                val shown = _state.value
                                shown.replica?.messages?.values.orEmpty()
                                    .filter { it.id !in recovering && !shown.history.clearedMessage(it) &&
                                        SendRecovery.due(it, recovered[it.id] ?: 0, shown.connected) }
                                    .forEach { row ->
                                        recovering.add(row.id)
                                        recovered.merge(row.id, 1, Int::plus)
                                        scope.launch {
                                            try {
                                                retryFailed(row, confirmed = true)
                                            } finally {
                                                recovering.remove(row.id)
                                            }
                                        }
                                    }
                                resyncing?.complete(Unit)
                                resyncing = null
                                retryDelay = ReconnectBackoff.INITIAL_MS
                                retryNudge.tryReceive()
                                wasOlder = page.mode == "older"
                                while (true) {
                                    if (!caughtUp) {
                                        while (true) deferredCommands.addLast(commands.tryReceive().getOrNull() ?: break)
                                    }
                                    val command = if (caughtUp) {
                                        if (deferredCommands.isEmpty()) commands.tryReceive().getOrNull() else deferredCommands.removeFirst()
                                    } else {
                                        val iterator = deferredCommands.iterator()
                                        var reset: Command? = null
                                        while (iterator.hasNext()) {
                                            val candidate = iterator.next()
                                            if (candidate is Command.Action && candidate.kind in setOf("reset", "removeUnknown")) {
                                                iterator.remove()
                                                reset = candidate
                                                break
                                            }
                                        }
                                        reset ?: if (deferredCommands.isEmpty()) null else deferredCommands.removeFirst()
                                    }
                                    if (command == null) break
                                    activeCommand = command
                                    if (!caughtUp && !(command is Command.Action && command.kind in setOf("reset", "removeUnknown"))) {
                                        when (command) {
                                            is Command.Submit -> command.result.complete(PromptAdmission.Rejected("Chat is catching up"))
                                            is Command.Action -> command.result.complete(MessageActionResult.Rejected(if (command.generation != generation) "Chat changed" else "Chat is catching up"))
                                        }
                                        activeCommand = null
                                        continue
                                    }
                                    val observed = replica
                                    if (messageScope == null || observed == null) {
                                        when (command) {
                                            is Command.Submit -> command.result.complete(PromptAdmission.Rejected("Chat is not ready"))
                                            is Command.Action -> {
                                                clearUnrecordedReset(command, page.sid)
                                                command.result.complete(MessageActionResult.Rejected("Chat is not ready"))
                                            }
                                        }
                                        continue
                                    }
                                    val lock = gate?.claimIfOwned(key(page.sid), token)
                                    if (lock == null) {
                                        when (command) {
                                            is Command.Submit -> command.result.complete(PromptAdmission.Rejected("Chat is no longer selected"))
                                            is Command.Action -> command.result.complete(MessageActionResult.Rejected("Chat is no longer selected"))
                                        }
                                        continue
                                    }
                                    lock.withLock {
                                        if (!owns(page.sid)) {
                                            when (command) {
                                                is Command.Submit -> command.result.complete(PromptAdmission.Rejected("Chat is no longer selected"))
                                                is Command.Action -> command.result.complete(MessageActionResult.Rejected("Chat is no longer selected"))
                                            }
                                        } else when (command) {
                                            is Command.Submit -> {
                                                if (command.generation != generation || resetFence || pending(page.sid).any { it.operation == "reset" }) {
                                                    command.result.complete(PromptAdmission.Rejected("Reset or navigation is pending"))
                                                } else {
                                                    beforeAdmission?.invoke()
                                                    val entry = try { admit(page.sid, command.generation) {
                                                        if (resetFence) error("Reset pending")
                                                        journalAccess { requireNotNull(journal).create(account, messageScope, "submit", messageId = command.messageId, text = command.text, epoch = observed.epoch) }
                                                    } } catch (failure: JournalStorageFailure) { throw failure } catch (_: Exception) { null }
                                                    if (entry == null) command.result.complete(PromptAdmission.Rejected("Could not save message")) else {
                                                        command.result.complete(PromptAdmission.Recorded(entry.id))
                                                        synchronized(this@ChatHistoryConnection) {
                                                            if (command.generation == generation && owns(page.sid)) _state.value = _state.value.copy(unresolved = pending(page.sid))
                                                        }
                                                        if (!resetFence && markIssued(page.sid, command.generation, entry.id)) {
                                                            requestId++
                                                            val arguments = JSONObject().put("message_id", entry.id).put("text", entry.text)
                                                            command.replaces?.let { arguments.put("replaces", it) }
                                                            MessageProtocol.requiredMutation(exchange(MessageProtocol.request(requestId, messageScope, "message_submit", arguments)), requestId, messageScope, entry.id, entry.text)
                                                            replica = null
                                                        }
                                                    }
                                                }
                                            }
                                            is Command.Action -> {
                                                connectionGeneration = command.generation
                                                val result = performAction(command, observed, messageScope, exchange) { ++requestId }
                                                synchronized(this@ChatHistoryConnection) {
                                                    if (command.generation != generation || !owns(page.sid)) {
                                                        command.result.complete(if (result is MessageActionResult.Rejected) result else MessageActionResult.Unknown)
                                                        replica = null
                                                    } else if (command.kind == "reset" && result == MessageActionResult.Applied) {
                                                        resetReply = command.result
                                                        replica = null
                                                        _state.value = _state.value.copy(replica = null)
                                                    } else {
                                                        if (result != MessageActionResult.Applied) clearUnrecordedReset(command, page.sid)
                                                        command.result.complete(result)
                                                        if (command.kind != "host" && (result == MessageActionResult.Applied || command.kind in setOf("dismiss", "removeUnknown", "replay"))) replica = null
                                                    }
                                                }
                                                synchronized(this@ChatHistoryConnection) {
                                                    if (command.generation == generation && owns(page.sid)) _state.value = _state.value.copy(unresolved = pending(page.sid))
                                                }
                                            }
                                        }
                                    }
                                    activeCommand = null
                                    if (replica == null) break
                                }
                                if (!next.more && !(nearTop && next.start > 0)) withTimeoutOrNull(if (awaitingMessages) 250L else 2_000L) { wake.receive() }
                            }
                    }
                } catch (failure: Exception) {
                    val paused = !isActive
                    synchronized(this@ChatHistoryConnection) {
                        val disconnectedSid = freshSid
                        if (!paused && generation == connectionGeneration && (disconnectedSid == null || provider == null || owns(disconnectedSid))) {
                            resetReply?.complete(MessageActionResult.Unknown)
                            resetReply = null
                            resetAck = null
                            freshSid = null
                        }
                        if (!paused) _state.value = _state.value.copy(retrying = true, connected = false,
                            connectionError = if (failure is StalledChat || failure is kotlinx.coroutines.TimeoutCancellationException) ConversationLoad.TIMED_OUT else ConversationLoad.FAILED,
                            messageError = if (failure is JournalStorageFailure) "Local storage failure; messages cannot be safely sent" else _state.value.messageError)
                    }
                    val pending = buildList {
                        activeCommand?.let { add(it) }
                        while (deferredCommands.isNotEmpty()) add(deferredCommands.removeFirst())
                        while (true) add(commands.tryReceive().getOrNull() ?: break)
                    }
                    activeCommand = null
                    for (command in pending) {
                        when (command) {
                            is Command.Submit -> if (paused && command.generation == generation && !command.result.isCompleted) {
                                deferredCommands.addLast(command)
                            } else command.result.complete(PromptAdmission.Rejected("Chat is disconnected"))
                            is Command.Action -> if (paused && command.generation == generation && !command.mutationIssued && !command.result.isCompleted) {
                                deferredCommands.addLast(command)
                            } else command.result.complete(command.interrupted(generation))
                        }
                    }
                    resyncing?.completeExceptionally(failure)
                    resyncing = null
                    while (true) (resyncs.tryReceive().getOrNull() ?: break).completeExceptionally(failure)
                    if (paused) ensureActive()
                    if (failure is RetryRequested) {
                        retryDelay = ReconnectBackoff.INITIAL_MS
                        continue
                    }
                }
                val nudged = withTimeoutOrNull(retryDelay) { retryNudge.receive() } != null
                retryDelay = ReconnectBackoff.afterWait(retryDelay, nudged)
            }
        }.also { owner ->
            owner.invokeOnCompletion {
                while (deferredCommands.isNotEmpty()) {
                    when (val command = deferredCommands.removeFirst()) {
                        is Command.Submit -> command.result.complete(PromptAdmission.Rejected("Chat closed"))
                        is Command.Action -> command.result.complete(MessageActionResult.Rejected("Chat closed"))
                    }
                }
            }
        }
    }

    private suspend fun sweepCleared(sid: String, observed: Long, clearedAt: Double, replica: MessageReplica, forgetSubmits: Boolean,
        wire: MessageProtocol.Scope, exchange: suspend (String) -> String, nextId: () -> Long): MessageReplica? {
        val clearable = replica.messages.values.filter { row ->
            row.created < clearedAt - ChatHistory.CLOCK_SLACK && row.id !in sweptRows &&
                row.state in setOf(MessageProtocol.State.QUEUED, MessageProtocol.State.SENT, MessageProtocol.State.FAILED)
        }
        val journaled = synchronized(this@ChatHistoryConnection) {
            if (generation != observed || !selected || ownedKey != key(sid)) false
            else gate?.ifOwned(key(sid), token) {
                if (forgetSubmits) pending(sid).filter { it.operation == "submit" }.forEach { journalAccess { journal?.remove(it.id) } }
                true
            } ?: false
        }
        if (!journaled) return null
        var swept = replica
        for (row in clearable) {
            if (generation != observed || !owns(sid)) return null
            val id = nextId()
            val response = exchange(MessageProtocol.request(id, wire, "message_dismiss",
                JSONObject().put("message_id", row.id).put("text", row.text)))
            sweptRows.add(row.id)
            if (MessageProtocol.rejectedMutation(response, id)) continue
            val updated = MessageProtocol.mutation(response, id, wire, row.id, row.text).row ?: continue
            if (updated.epoch != swept.epoch) return null
            swept = swept.copy(messages = swept.messages + (updated.id to updated))
        }
        return swept
    }

    private suspend fun performAction(command: Command.Action, replica: MessageReplica, wire: MessageProtocol.Scope,
        exchange: suspend (String) -> String, nextId: () -> Long): MessageActionResult {
        if (command.generation != generation) return MessageActionResult.Rejected("Chat changed")
        if (command.kind == "host") {
            val build = command.line ?: return MessageActionResult.Rejected("Unknown action")
            if (!owns(wire.sid)) return MessageActionResult.Rejected("Chat changed")
            val id = nextId()
            command.mutationIssued = true
            return when (val outcome = HostReply.outcome(exchange(build(id, wire.sid) + "\n"), id)) {
                HostReply.Outcome.Sent, HostReply.Outcome.Gone -> MessageActionResult.Applied
                is HostReply.Outcome.Failed -> MessageActionResult.Rejected(outcome.message)
            }
        }
        val entries = pending(wire.sid)
        val existing = entries.firstOrNull { it.id == command.id } ?: entries.firstOrNull { it.messageId == command.id }
        val row = replica.messages[command.id]
        val args = JSONObject()
        val operation: String
        var entry: MessageJournal.Entry? = null
        when (command.kind) {
            "status" -> {
                if (existing == null || existing.operation != "submit") return MessageActionResult.Rejected("Message is not unknown")
                operation = "message_status"; args.put("message_id", existing.messageId)
            }
            "removeUnknown" -> {
                val target = (entries.firstOrNull { it.id == command.id } ?: command.target)
                    ?.takeIf { it.id == command.id && it.sameChat(account, wire) && it.operation in setOf("submit", "dismiss") }
                    ?: return MessageActionResult.Rejected("Message is not unknown")
                if (target.text == null) return MessageActionResult.Rejected("Message is not unknown")
                val observed = replica.messages[target.messageId]
                if (observed != null && !MessageIdentity.same(observed.identityText, target.identityText)) return MessageActionResult.Rejected("Message changed")
                beforeAdmission?.invoke()
                if (command.generation != generation || !owns(wire.sid)) return MessageActionResult.Rejected("Chat changed")
                val statusId = nextId()
                val status = MessageProtocol.mutation(exchange(MessageProtocol.request(statusId, wire, "message_status", JSONObject().put("message_id", target.messageId))),
                    statusId, wire, target.messageId)
                if (command.generation != generation || !owns(wire.sid)) return MessageActionResult.Rejected("Chat changed")
                if (status.row != null && !MessageIdentity.same(status.row.identityText, target.identityText)) return MessageActionResult.Rejected("Message changed")
                entry = try { admit(wire.sid, command.generation) {
                    val current = pending(wire.sid)
                    val saved = current.firstOrNull { it.id == target.id && it.sameChat(account, wire) && MessageIdentity.same(it.identityText, target.identityText) }
                        ?: target.takeIf { it.operation == "submit" && it == command.target }
                        ?: error("Message changed")
                    current.firstOrNull { it.operation == "dismiss" && it.sameChat(saved.account, saved.scope) && it.messageId == saved.messageId && MessageIdentity.same(it.identityText, saved.identityText) }
                        ?: if (saved.operation == "submit" && !resetFence) journalAccess {
                            requireNotNull(journal).create(account, wire, "dismiss", saved.messageId, saved.text, saved.epoch, null)
                        } else error("Message changed")
                } } catch (failure: JournalStorageFailure) { throw failure } catch (_: IllegalStateException) { null }
                    ?: return MessageActionResult.Rejected("Chat changed")
                operation = "message_dismiss"
                val dismiss = requireNotNull(entry)
                args.put("message_id", dismiss.messageId).put("text", dismiss.text)
            }
            "replay" -> {
                if (existing == null || existing.operation !in setOf("submit", "retry", "dismiss")) return MessageActionResult.Rejected("No recovery operation")
                if (existing.operation == "submit" && entries.any { it.operation == "dismiss" && it.sameChat(existing.account, existing.scope) && it.messageId == existing.messageId && MessageIdentity.same(it.identityText, existing.identityText) })
                    return MessageActionResult.Rejected("Remove confirmation is unknown")
                if (existing.operation == "retry") {
                    val current = replica.messages[existing.messageId]
                        ?: return MessageActionResult.Rejected("Retry cannot be confirmed yet")
                    val safeProbe = current.state in setOf(MessageProtocol.State.ACCEPTED, MessageProtocol.State.STARTED, MessageProtocol.State.CANCELLED)
                    val sameFailedAttempt = current.state == MessageProtocol.State.FAILED && current.attempt == existing.attempt && existing.epoch == replica.epoch
                    if (!safeProbe && !sameFailedAttempt) return MessageActionResult.Rejected("Retry cannot be confirmed yet")
                } else if (existing.operation != "dismiss" && existing.epoch != replica.epoch) return MessageActionResult.Rejected("Message belongs to an earlier reset")
                if (existing.operation == "dismiss" && existing.text != null) {
                    if (command.generation != generation || !owns(wire.sid)) return MessageActionResult.Rejected("Chat changed")
                    val statusId = nextId()
                    val status = MessageProtocol.mutation(exchange(MessageProtocol.request(statusId, wire, "message_status", JSONObject().put("message_id", existing.messageId))),
                        statusId, wire, existing.messageId)
                    if (command.generation != generation || !owns(wire.sid)) return MessageActionResult.Rejected("Chat changed")
                    if (status.row != null && !MessageIdentity.same(status.row.identityText, existing.identityText)) return MessageActionResult.Rejected("Message changed")
                }
                entry = existing
                operation = "message_${existing.operation}"
                args.put("message_id", existing.messageId)
                if (existing.operation == "submit" || (existing.operation == "dismiss" && existing.text != null)) args.put("text", existing.text)
                if (existing.operation == "retry") args.put("retry_id", existing.id)
            }
            "retry", "dismiss" -> {
                if (resetFence || row == null || row.epoch != replica.epoch || row.epoch != command.epoch || row.attempt != command.attempt ||
                    (command.kind == "retry" && row.state != MessageProtocol.State.FAILED) ||
                    (command.kind == "dismiss" && row.state !in setOf(MessageProtocol.State.QUEUED, MessageProtocol.State.SENT, MessageProtocol.State.FAILED))) return MessageActionResult.Rejected("Message changed")
                beforeAdmission?.invoke()
                entry = entries.firstOrNull { it.operation == command.kind && it.messageId == row.id }
                    ?: admit(wire.sid, command.generation) { journalAccess { requireNotNull(journal).create(account, wire, command.kind, row.id, epoch = row.epoch, attempt = row.attempt) } }
                    ?: return MessageActionResult.Rejected("Chat changed")
                operation = "message_${command.kind}"; args.put("message_id", row.id)
                if (command.kind == "retry") args.put("retry_id", entry.id)
            }
            "reset" -> {
                beforeAdmission?.invoke()
                var blocked = false
                entry = synchronized(this) {
                    if (command.generation != generation || !selected || ownedKey != key(wire.sid)) null
                    else gate?.ifOwned(key(wire.sid), token) {
                        val current = pending(wire.sid)
                        if (command.id.isNotEmpty() && current.none { it.id == command.id && it.operation == "reset" }) return@ifOwned null
                        val unresolved = current.filter { it.operation != "reset" }
                        if (unresolved.any { it.issued }) {
                            blocked = true
                            null
                        } else {
                            unresolved.forEach { journalAccess { requireNotNull(journal).remove(it.id) } }
                            current.firstOrNull { it.operation == "reset" && (command.id.isEmpty() || it.id == command.id) }
                                ?: journalAccess { requireNotNull(journal).create(account, wire, "reset", epoch = replica.epoch) }
                        }
                    }
                }
                if (blocked) return MessageActionResult.BlockedRecovery
                if (entry == null) return MessageActionResult.Rejected("Chat changed")
                operation = "message_reset"; args.put("reset_id", requireNotNull(entry).id)
            }
            else -> return MessageActionResult.Rejected("Unknown action")
        }
        if (command.generation != generation || !owns(wire.sid)) return MessageActionResult.Rejected("Chat changed")
        if (command.kind == "removeUnknown") synchronized(this) {
            if (command.generation == generation && selected && ownedKey == key(wire.sid)) gate?.ifOwned(key(wire.sid), token) {
                _state.value = _state.value.copy(unresolved = pending(wire.sid))
            }
        }
        if (entry != null && !markIssued(wire.sid, command.generation, entry.id)) return MessageActionResult.Rejected("Chat changed")
        val id = nextId()
        command.mutationIssued = operation != "message_status"
        val response = exchange(MessageProtocol.request(id, wire, operation, args))
        if (operation == "message_reset") {
            val result = MessageProtocol.reset(response, id)
            synchronized(this) {
                if (command.generation == generation && owns(wire.sid))
                    resetAck = ResetAck(wire.sid, requireNotNull(entry).id, result.epoch, command.generation)
            }
        } else if (operation == "message_dismiss") {
            val dismiss = requireNotNull(entry)
            val rejected = MessageProtocol.rejectedMutation(response, id)
            val result = if (rejected) {
                if (command.generation != generation || !owns(wire.sid)) return MessageActionResult.Unknown
                val statusId = nextId()
                MessageProtocol.mutation(exchange(MessageProtocol.request(statusId, wire, "message_status", JSONObject().put("message_id", dismiss.messageId))),
                    statusId, wire, dismiss.messageId, dismiss.text)
            } else MessageProtocol.requiredMutation(response, id, wire, dismiss.messageId, dismiss.text)
            val row = result.row ?: return MessageActionResult.Unknown
            val cancelled = row.state == MessageProtocol.State.CANCELLED && !rejected
            val handedOff = row.state in setOf(MessageProtocol.State.SENT, MessageProtocol.State.ACCEPTED, MessageProtocol.State.STARTED)
            if (!cancelled && !handedOff) return MessageActionResult.Unknown
            val settled = synchronized(this) {
                if (command.generation != generation || !selected || ownedKey != key(wire.sid)) false
                else gate?.ifOwned(key(wire.sid), token) {
                    if (cancelled) {
                        pending(wire.sid).filter { it.operation == "submit" && it.sameChat(dismiss.account, dismiss.scope) && it.messageId == dismiss.messageId && MessageIdentity.same(it.identityText, row.identityText) }
                            .forEach { journalAccess { journal?.remove(it.id) } }
                        journalAccess { journal?.remove(dismiss.id) }
                    } else journalAccess { requireNotNull(journal).markNotRemovable(dismiss.id) }
                    true
                } ?: false
            }
            if (!settled) return MessageActionResult.Unknown
            if (!cancelled) return MessageActionResult.Rejected("Could not remove message")
        } else {
            val result = if (operation == "message_status") MessageProtocol.mutation(response, id, wire, existing?.messageId, existing?.text)
                else MessageProtocol.requiredMutation(response, id, wire, requireNotNull(entry).messageId, if (operation == "message_submit") entry.text else null)
            if (result.row == null) return MessageActionResult.Unknown
            if (entry != null && entry.operation != "submit") journalAccess { journal?.remove(entry.id) }
        }
        return if (command.generation == generation && owns(wire.sid)) MessageActionResult.Applied else MessageActionResult.Unknown
    }

    override fun close() {
        visibility.close()
        select(false)
        wake.close(); resyncs.close(); commands.close()
        resyncing?.cancel()
        generateSequence { resyncs.tryReceive().getOrNull() }.forEach { it.cancel() }
        generateSequence { commands.tryReceive().getOrNull() }.forEach {
            when (it) {
                is Command.Submit -> it.result.complete(PromptAdmission.Rejected("Chat closed"))
                is Command.Action -> it.result.complete(it.interrupted(generation))
            }
        }
        scope.cancel()
    }

    companion object {
        const val HOST_REPLAY_TAIL = 1_024L

        fun cacheKey(host: HostProfile, identity: ChatHistoryProtocol.Identity): String =
            listOf(host.id, host.hostname, host.port.toString(), host.username,
                identity.agent.name, identity.tmux, identity.cwd).joinToString("\u0000")
    }
}
