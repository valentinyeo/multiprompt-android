package dev.multiprompt.companion.reader

import dev.multiprompt.companion.BuildConfig
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.MultibotProactiveConfig
import dev.multiprompt.companion.model.TmuxSession
import dev.multiprompt.companion.ssh.SshRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

class MultibotDisconnected(message: String, cause: Throwable? = null) : java.io.IOException(message, cause)

private const val PROJECT_CLONE_TIMEOUT_MS = 300_000L
private const val VOICE_TURN_TIMEOUT_MS = 35_000L
private const val SECRET_STAGE_TIMEOUT_MS = 30_000L
private const val USAGE_LIMITS_TIMEOUT_MS = 30_000L
private const val STAGE_SECRETS_FAILED_CODE = "stage_secrets_failed"
internal const val SECRET_STAGE_TIMED_OUT = "The server did not answer in time. The secret was not sent."
internal const val SECRET_STAGE_NOT_CONNECTED = "Could not secure the secret: not connected to its server."

class SecretStageFailed(message: String) : java.io.IOException(message)

private val DAEMON_MISSING_HINTS = listOf("missing", "not found", "no such file", "cannot execute", "permission denied", "command not", "127")

internal fun isRoomEvent(event: MultibotProtocol.Event): Boolean = when (event) {
    is MultibotProtocol.Event.Rooms, is MultibotProtocol.Event.RoomCreated, is MultibotProtocol.Event.RoomUpdated,
    is MultibotProtocol.Event.RoomDeleted, is MultibotProtocol.Event.RoomHistory,
    is MultibotProtocol.Event.RoomMessageAppend -> true
    else -> false
}

internal fun looksLikeMissingDaemon(evidence: String): Boolean {
    val text = evidence.lowercase()
    return DAEMON_MISSING_HINTS.any { text.contains(it) }
}

private suspend fun openDaemon(repository: SshRepository, host: HostProfile, relayHost: HostProfile?): MultibotTransport {
    if (!host.isBridged) return repository.openMultibot(host)
    val command = requireNotNull(MultibotProtocol.bridgeCommand(host.bridgeMachine.orEmpty())) { "Laptop name is not valid" }
    return repository.openMultibot(relayHost ?: host.copy(bridgeRelayHostId = null, bridgeMachine = null), command)
}

interface MultibotTransport {
    val stdout: ReceiveChannel<ByteArray>
    val stderr: ReceiveChannel<ByteArray>
    suspend fun write(bytes: ByteArray)
    suspend fun exitDescription(): String
    suspend fun close()
}

class MultibotConnection internal constructor(
    val hostId: String,
    private val open: suspend () -> MultibotTransport,
    private val timeoutMs: Long = 20_000,
    private val hostLabel: String = hostId,
    private val appVersion: String = BuildConfig.VERSION_NAME,
    private val bridgeMachines: Boolean = false,
) : AutoCloseable {
    constructor(repository: SshRepository, host: HostProfile, relayHost: HostProfile? = null) : this(
        host.id,
        { openDaemon(repository, host, relayHost) },
        hostLabel = host.label,
        bridgeMachines = !host.isBridged,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val connectLock = Mutex()
    private val writeLock = Mutex()
    private val requestLock = Mutex()
    private data class Pending(val accepts: (MultibotProtocol.Event) -> Boolean, val result: CompletableDeferred<MultibotProtocol.Event>)
    @Volatile private var pending: Pending? = null
    @Volatile private var transport: MultibotTransport? = null
    @Volatile var daemonVersion: String? = null
        private set
    private val watchers = ConcurrentHashMap<String, Channel<MultibotProtocol.Event>>()
    private val voiceTurns = ConcurrentHashMap<String, CompletableDeferred<MultibotProtocol.Event.VoiceTurnReply>>()
    private val secretStages = ConcurrentHashMap<String, CompletableDeferred<List<StagedSecretRef>>>()
    private val usageReads = ConcurrentHashMap.newKeySet<CompletableDeferred<MultibotProtocol.Event.UsageLimits>>()
    private val linkIds = AtomicLong()
    private val _activeLink = MutableStateFlow<Long?>(null)
    val activeLink: StateFlow<Long?> = _activeLink.asStateFlow()
    private val _directory = MutableSharedFlow<MultibotProtocol.Event>(extraBufferCapacity = 32)
    val directory: SharedFlow<MultibotProtocol.Event> = _directory.asSharedFlow()
    private val _bridges = MutableStateFlow<List<MultibotProtocol.BridgeMachineInfo>?>(null)
    val bridges: StateFlow<List<MultibotProtocol.BridgeMachineInfo>?> = _bridges.asStateFlow()
    private val _rooms = MutableSharedFlow<MultibotProtocol.Event>(extraBufferCapacity = 32)
    val rooms: SharedFlow<MultibotProtocol.Event> = _rooms.asSharedFlow()
    private val _failure = MutableSharedFlow<Throwable>(extraBufferCapacity = 1)
    val failures: SharedFlow<Throwable> = _failure.asSharedFlow()
    @Volatile private var closed = false
    @Volatile var onPromptAccepted: (sessionId: String) -> Unit = {}

    private suspend fun connect(): MultibotTransport = connectLock.withLock {
        check(!closed) { "Multibot connection is closed" }
        transport?.let { return@withLock it }
        val link = withTimeout(timeoutMs) { open() }
        val hello = CompletableDeferred<MultibotProtocol.Event>()
        pending = Pending({ it is MultibotProtocol.Event.HelloAck }, hello)
        val diagnostics = StringBuilder()
        val stderr = scope.launch {
            for (chunk in link.stderr) synchronized(diagnostics) {
                diagnostics.append(chunk.toString(Charsets.UTF_8))
                if (diagnostics.length > 4096) diagnostics.delete(0, diagnostics.length - 4096)
            }
        }
        transport = link
        scope.launch {
            try {
                val framer = LineAccumulator()
                for (chunk in link.stdout) {
                    for (line in framer.append(chunk)) {
                        val event = MultibotProtocol.decodeEvent(line)
                        if (event !is MultibotProtocol.Event.BridgeMachines || transport === link) dispatch(event)
                    }
                }
                framer.finish()
                val exit = withTimeoutOrNull(1_000) { link.exitDescription() }.orEmpty()
                withTimeoutOrNull(1_000) { stderr.join() }
                val diagnosticsText = synchronized(diagnostics) { diagnostics.toString().trim() }
                if (looksLikeMissingDaemon("$exit $diagnosticsText")) {
                    error("Multibot daemon is missing or stopped on this host. Check ~/.multibot/multibotd ($exit). $diagnosticsText")
                }
                throw MultibotDisconnected("Multibot disconnected. Reconnecting")
            } catch (failure: Exception) {
                if (transport === link) {
                    transport = null
                    daemonVersion = null
                    _activeLink.value = null
                    _bridges.value = null
                    pending?.result?.completeExceptionally(failure)
                    watchers.values.forEach { it.close(failure) }
                    val voiceFailure = if (failure is MultibotDisconnected) failure else MultibotDisconnected("Multibot disconnected. Reconnecting", failure)
                    failVoiceTurns(voiceFailure)
                    failUsageReads(voiceFailure)
                    failSecretStages(SecretStageFailed(SECRET_STAGE_NOT_CONNECTED))
                    _failure.emit(failure)
                }
            } finally {
                stderr.cancel()
                withContext(NonCancellable) { runCatching { link.close() } }
            }
        }
        try {
            write(link, MultibotProtocol.Request.Hello("android", bridgeMachines = bridgeMachines))
            val ack = withTimeout(timeoutMs) { hello.await() } as MultibotProtocol.Event.HelloAck
            MultibotProtocol.validateHelloAck(ack).getOrThrow()
            if (transport === link) {
                daemonVersion = ack.daemonVersion
                _activeLink.value = linkIds.incrementAndGet()
            }
            link
        } catch (failure: Exception) {
            if (transport === link) {
                transport = null
                daemonVersion = null
                _activeLink.value = null
                _bridges.value = null
            }
            withContext(NonCancellable) { runCatching { link.close() } }
            if (failure is MultibotProtocol.IncompatibleProtocol) throw failure
            if (failure is kotlinx.coroutines.CancellationException && failure !is TimeoutCancellationException) throw failure
            val evidence = "${failure.message.orEmpty()} ${synchronized(diagnostics) { diagnostics.toString().trim() }}"
            throw if (looksLikeMissingDaemon(evidence)) {
                IllegalStateException("Multibot daemon could not start on this host. Check that ~/.multibot/multibotd is installed and compatible. $evidence", failure)
            } else {
                MultibotDisconnected("Multibot disconnected. Reconnecting", failure)
            }
        } finally {
            if (pending?.result === hello) pending = null
        }
    }

    private fun failVoiceTurns(failure: Throwable) {
        for (key in voiceTurns.keys.toList()) voiceTurns.remove(key)?.completeExceptionally(failure)
    }

    private fun failUsageReads(failure: Throwable) {
        for (read in usageReads.toList()) if (usageReads.remove(read)) read.completeExceptionally(failure)
    }

    private fun failSecretStages(failure: Throwable) {
        for (key in secretStages.keys.toList()) secretStages.remove(key)?.completeExceptionally(failure)
    }

    private fun handleSecretStageEvent(event: MultibotProtocol.Event): Boolean {
        if (event is MultibotProtocol.Event.SecretsStaged) {
            secretStages.remove(event.requestId)?.complete(event.references)
            return true
        }
        if (event !is MultibotProtocol.Event.Error) return false
        if (event.code == STAGE_SECRETS_FAILED_CODE) {
            val requestId = secretStages.keys.firstOrNull { event.message.startsWith("$it: ") } ?: return true
            secretStages.remove(requestId)?.completeExceptionally(SecretStageFailed(event.message.removePrefix("$requestId: ")))
            return true
        }
        if (rejectedRequestVariant(event.code, event.message) != STAGE_SECRETS_VARIANT) return false
        val notice = formatDaemonErrorNotice(hostLabel, daemonVersion, appVersion, event.code, event.message)
        failSecretStages(MultibotProtocol.DaemonError(event.code, event.message, notice))
        return true
    }

    private suspend fun dispatch(event: MultibotProtocol.Event) {
        if (handleSecretStageEvent(event)) return
        if (event is MultibotProtocol.Event.VoiceTurnReply) {
            voiceTurns.remove(event.requestId)?.complete(event)
            return
        }
        if (event is MultibotProtocol.Event.UsageLimits) {
            _directory.emit(event)
            for (read in usageReads.toList()) if (usageReads.remove(read)) read.complete(event)
            return
        }
        val waiter = pending
        if (event is MultibotProtocol.Event.Error) {
            val notice = formatDaemonErrorNotice(hostLabel, daemonVersion, appVersion, event.code, event.message)
            val failure = MultibotProtocol.DaemonError(event.code, event.message, notice)
            if (rejectedRequestVariant(event.code, event.message) == VOICE_TURN_VARIANT) {
                failVoiceTurns(failure)
                return
            }
            when (rejectedRequestVariant(event.code, event.message)) {
                GET_USAGE_LIMITS_VARIANT -> {
                    failUsageReads(failure)
                    return
                }
                SET_AGENT_USAGE_LIMITS_VARIANT -> return
            }
            if (waiter != null) waiter.result.completeExceptionally(failure)
            return
        }
        if (waiter != null && waiter.accepts(event)) {
            waiter.result.complete(event)
            if (event is MultibotProtocol.Event.SessionSpawned || event is MultibotProtocol.Event.SessionUpdated ||
                event is MultibotProtocol.Event.SessionArchived || event is MultibotProtocol.Event.HarnessSwitched ||
                event is MultibotProtocol.Event.SessionForked ||
                event is MultibotProtocol.Event.Harnesses) _directory.emit(event)
            if (isRoomEvent(event)) _rooms.emit(event)
            return
        }
        when (event) {
            is MultibotProtocol.Event.History -> deliver(event.sessionId, event)
            is MultibotProtocol.Event.HistoryAppend -> deliver(event.sessionId, event)
            is MultibotProtocol.Event.PromptStatus -> deliver(event.sessionId, event)
            is MultibotProtocol.Event.PromptQueueSnapshot -> deliver(event.sessionId, event)
            is MultibotProtocol.Event.PermissionRequest -> deliver(event.prompt.sessionId, event)
            is MultibotProtocol.Event.PermissionResolved -> deliver(event.sessionId, event)
            is MultibotProtocol.Event.SessionUpdated, is MultibotProtocol.Event.SessionArchived, is MultibotProtocol.Event.Sessions,
            is MultibotProtocol.Event.SessionSpawned, is MultibotProtocol.Event.HarnessSwitched,
            is MultibotProtocol.Event.SessionForked -> _directory.emit(event)
            is MultibotProtocol.Event.ProjectDirs, is MultibotProtocol.Event.Harnesses -> _directory.emit(event)
            is MultibotProtocol.Event.BridgeMachines -> {
                _bridges.value = event.machines
                _directory.emit(event)
            }
            is MultibotProtocol.Event.Rooms, is MultibotProtocol.Event.RoomCreated, is MultibotProtocol.Event.RoomUpdated,
            is MultibotProtocol.Event.RoomDeleted, is MultibotProtocol.Event.RoomHistory,
            is MultibotProtocol.Event.RoomMessageAppend -> _rooms.emit(event)
            else -> Unit
        }
    }

    private suspend fun deliver(sessionId: String, event: MultibotProtocol.Event) {
        val watcher = watchers[sessionId] ?: return
        try { watcher.send(event) } catch (_: kotlinx.coroutines.channels.ClosedSendChannelException) { }
    }

    private suspend fun write(link: MultibotTransport, request: MultibotProtocol.Request) = writeLock.withLock {
        link.write(MultibotProtocol.encodeRequest(request).toByteArray(Charsets.UTF_8))
    }

    private suspend fun request(
        request: MultibotProtocol.Request,
        timeoutMs: Long = this.timeoutMs,
        accepts: (MultibotProtocol.Event) -> Boolean,
    ): MultibotProtocol.Event = requestLock.withLock {
        val link = connect()
        val result = CompletableDeferred<MultibotProtocol.Event>()
        pending = Pending(accepts, result)
        try {
            write(link, request)
            withTimeout(timeoutMs) { result.await() }
        } catch (rejected: MultibotProtocol.DaemonError) {
            throw rejected
        } catch (cancelled: CancellationException) {
            if (cancelled is TimeoutCancellationException) disconnect()
            throw cancelled
        } catch (failure: Exception) {
            disconnect()
            throw failure
        } finally {
            if (pending?.result === result) pending = null
        }
    }

    suspend fun listSessions(limit: Int = 50, includeArchived: Boolean = false): List<MultibotSessionSummary> =
        (request(MultibotProtocol.Request.ListSessions(limit, includeArchived)) { it is MultibotProtocol.Event.Sessions } as MultibotProtocol.Event.Sessions).sessions

    suspend fun listLifecycleSessions(limit: Int = 100): List<MultibotSessionSummary> =
        (request(MultibotProtocol.Request.ListLifecycleSessions(limit)) { it is MultibotProtocol.Event.Sessions } as MultibotProtocol.Event.Sessions).sessions

    suspend fun listProjectDirs(): List<String> = listProjectDirsWithRemotes().directories

    suspend fun listProjectDirsWithRemotes(): MultibotProtocol.Event.ProjectDirs =
        request(MultibotProtocol.Request.ListProjectDirs) { it is MultibotProtocol.Event.ProjectDirs } as MultibotProtocol.Event.ProjectDirs

    suspend fun createProjectDir(name: String, cloneUrl: String? = null): MultibotProtocol.Event.ProjectDirReady {
        require(name.isNotBlank() || cloneUrl != null) { "Project name is empty or invalid" }
        return request(
            MultibotProtocol.Request.CreateProjectDir(name, cloneUrl),
            if (cloneUrl == null) timeoutMs else PROJECT_CLONE_TIMEOUT_MS,
        ) { it is MultibotProtocol.Event.ProjectDirReady } as MultibotProtocol.Event.ProjectDirReady
    }

    suspend fun getRepoFavicon(cwd: String): MultibotProtocol.Event.RepoFavicon {
        require(cwd.isNotBlank())
        return request(MultibotProtocol.Request.GetRepoFavicon(cwd)) {
            it is MultibotProtocol.Event.RepoFavicon && it.cwd == cwd
        } as MultibotProtocol.Event.RepoFavicon
    }

    suspend fun searchHistory(
        session: TmuxSession,
        query: String,
        requestId: String = UUID.randomUUID().toString(),
    ): MultibotProtocol.Event.SearchResults {
        require(session.hostId == hostId && session.isMultibot)
        require(query.isNotBlank()) { "Search needs at least one character" }
        return request(MultibotProtocol.Request.SearchHistory(requestId, session.multibotSessionId, session.multibotSourcePath, session.multibotAgent, query)) {
            it is MultibotProtocol.Event.SearchResults && it.requestId == requestId
        } as MultibotProtocol.Event.SearchResults
    }

    suspend fun renameSession(session: TmuxSession, title: String): MultibotProtocol.Event.SessionUpdated {
        require(session.hostId == hostId && session.isMultibot)
        require(title.isNotBlank())
        return request(MultibotProtocol.Request.RenameSession(session.multibotSessionId, session.multibotAgent, session.multibotSourcePath, title)) {
            it is MultibotProtocol.Event.SessionUpdated && it.session.id == session.multibotSessionId
        } as MultibotProtocol.Event.SessionUpdated
    }

    suspend fun archiveSession(session: TmuxSession, killProcess: Boolean = false): MultibotProtocol.Event.SessionArchived {
        require(session.hostId == hostId && session.isMultibot)
        return request(MultibotProtocol.Request.ArchiveSession(session.multibotSessionId, session.multibotAgent, session.multibotSourcePath, killProcess)) {
            it is MultibotProtocol.Event.SessionArchived && it.sessionId == session.multibotSessionId && it.archived
        } as MultibotProtocol.Event.SessionArchived
    }

    suspend fun unarchiveSession(sessionId: String): MultibotProtocol.Event.SessionArchived =
        request(MultibotProtocol.Request.UnarchiveSession(sessionId)) {
            it is MultibotProtocol.Event.SessionArchived && it.sessionId == sessionId && !it.archived
        } as MultibotProtocol.Event.SessionArchived

    suspend fun watchDirectory() { requestLock.withLock { write(connect(), MultibotProtocol.Request.WatchDirectory) } }
    suspend fun unwatchDirectory() { transport?.let { write(it, MultibotProtocol.Request.UnwatchDirectory) } }

    suspend fun setSessionOptions(session: TmuxSession, options: MultibotSessionOptions) {
        require(session.hostId == hostId && session.isMultibot && session.multibotAgent != "shell")
        val wire = MultibotProtocol.Request.SetSessionOptions(
            sessionId = session.multibotSessionId,
            agent = session.multibotAgent,
            sourcePath = session.multibotSourcePath.takeIf { it.isNotBlank() },
            options = options,
        )
        requestLock.withLock { write(connect(), wire) }
    }

    suspend fun setProactive(
        session: TmuxSession,
        proactive: MultibotProactiveConfig?,
        runNow: Boolean = false,
    ): MultibotProtocol.Event.SessionUpdated {
        require(session.hostId == hostId && session.isMultibot && session.multibotAgent != "shell")
        val wire = MultibotProtocol.Request.SetProactive(
            sessionId = session.multibotSessionId,
            agent = session.multibotAgent,
            sourcePath = session.multibotSourcePath.takeIf { it.isNotBlank() },
            proactive = proactive,
            runNow = runNow,
        )
        return request(wire) {
            it is MultibotProtocol.Event.SessionUpdated && it.session.id == session.multibotSessionId
        } as MultibotProtocol.Event.SessionUpdated
    }

    suspend fun watchSession(session: TmuxSession, onEvent: (MultibotProtocol.Event) -> Unit) {
        require(session.hostId == hostId && session.isMultibot && session.multibotAgent != "shell")
        val events = Channel<MultibotProtocol.Event>(32)
        watchers.put(session.multibotSessionId, events)?.close()
        try {
            val initial = request(MultibotProtocol.Request.WatchSession(session.multibotSessionId, session.multibotSourcePath, session.multibotAgent)) {
                it is MultibotProtocol.Event.History && it.sessionId == session.multibotSessionId
            }
            onEvent(initial)
            for (event in events) onEvent(event)
        } finally {
            val removed = watchers.remove(session.multibotSessionId, events)
            events.cancel()
            if (removed) {
                withContext(NonCancellable) { withTimeoutOrNull(2_000) { runCatching { unwatchSession(session.multibotSessionId) } } }
            }
        }
    }

    suspend fun unwatchSession(sessionId: String) { transport?.let { write(it, MultibotProtocol.Request.UnwatchSession(sessionId)) } }

    suspend fun voiceTurn(
        requestId: String,
        targetSessionId: String,
        prompt: String,
        timeoutMs: Long = VOICE_TURN_TIMEOUT_MS,
        cwd: String? = null,
        model: String? = null,
        effort: String? = null,
        images: List<MultibotVoiceTurnImage> = emptyList(),
    ): MultibotProtocol.Event.VoiceTurnReply {
        val deferred = CompletableDeferred<MultibotProtocol.Event.VoiceTurnReply>()
        voiceTurns[requestId] = deferred
        try {
            requestLock.withLock {
                write(connect(), MultibotProtocol.Request.VoiceTurn(requestId, targetSessionId, prompt, cwd, model, effort, images))
            }
            return withTimeout(timeoutMs) { deferred.await() }
        } finally {
            voiceTurns.remove(requestId, deferred)
        }
    }

    suspend fun stageSecrets(secrets: List<SecretInput>, timeoutMs: Long = SECRET_STAGE_TIMEOUT_MS): List<StagedSecretRef> {
        require(secrets.isNotEmpty())
        val requestId = "secrets-${UUID.randomUUID()}"
        val deferred = CompletableDeferred<List<StagedSecretRef>>()
        secretStages[requestId] = deferred
        try {
            try {
                requestLock.withLock { write(connect(), MultibotProtocol.Request.StageSecrets(requestId, secrets)) }
            } catch (failure: Exception) {
                if (failure is CancellationException && failure !is TimeoutCancellationException) throw failure
                throw SecretStageFailed(SECRET_STAGE_NOT_CONNECTED)
            }
            return withTimeoutOrNull(timeoutMs) { deferred.await() } ?: throw SecretStageFailed(SECRET_STAGE_TIMED_OUT)
        } finally {
            secretStages.remove(requestId, deferred)
        }
    }

    private fun activeTransport(): MultibotTransport =
        transport?.takeIf { _activeLink.value != null } ?: throw MultibotDisconnected("Multibot is not connected")

    suspend fun requestUsageLimits(
        refresh: Boolean = false,
        timeoutMs: Long = USAGE_LIMITS_TIMEOUT_MS,
    ): MultibotProtocol.Event.UsageLimits {
        val read = CompletableDeferred<MultibotProtocol.Event.UsageLimits>()
        usageReads.add(read)
        try {
            write(activeTransport(), MultibotProtocol.Request.GetUsageLimits(refresh))
            return withTimeoutOrNull(timeoutMs) { read.await() }
                ?: throw java.io.IOException("$hostLabel did not send its usage limits in time.")
        } finally {
            usageReads.remove(read)
        }
    }

    suspend fun setAgentUsageLimitsVisible(enabled: Boolean) =
        write(activeTransport(), MultibotProtocol.Request.SetAgentUsageLimitsVisible(enabled))

    suspend fun saveVoiceTranscript(
        sessionId: String,
        sessionTitle: String,
        turns: List<MultibotVoiceTranscriptEntry>,
    ): MultibotProtocol.Event.VoiceTranscriptSaved =
        request(MultibotProtocol.Request.SaveVoiceTranscript(sessionId, sessionTitle, turns)) {
            it is MultibotProtocol.Event.VoiceTranscriptSaved && it.sessionId == sessionId
        } as MultibotProtocol.Event.VoiceTranscriptSaved

    suspend fun sendPrompt(
        session: TmuxSession,
        text: String,
        clientRequestId: String = UUID.randomUUID().toString(),
        options: MultibotSessionOptions? = null,
    ): MultibotProtocol.Event.SendAccepted {
        require(session.hostId == hostId && session.isMultibot && session.multibotAgent != "shell")
        require(text.isNotBlank()) { "Message is empty or invalid" }
        val accepted = request(MultibotProtocol.Request.SendPrompt(clientRequestId, session.multibotSessionId, session.multibotAgent,
            session.workingDirectory.takeIf { it.isNotBlank() }, text, options)) {
            it is MultibotProtocol.Event.SendAccepted && it.sessionId == session.multibotSessionId &&
                (it.clientRequestId == null || it.clientRequestId == clientRequestId)
        } as MultibotProtocol.Event.SendAccepted
        onPromptAccepted(session.multibotSessionId)
        return accepted
    }

    suspend fun steerSession(session: TmuxSession, text: String, options: MultibotSessionOptions? = null): MultibotProtocol.Event.PromptStatus {
        require(session.hostId == hostId && session.isMultibot && session.multibotAgent != "shell")
        return request(MultibotProtocol.Request.SteerSession(session.multibotSessionId, session.multibotAgent,
            session.workingDirectory.takeIf { it.isNotBlank() }, text, options)) {
            it is MultibotProtocol.Event.PromptStatus && it.sessionId == session.multibotSessionId
        } as MultibotProtocol.Event.PromptStatus
    }

    suspend fun cancelQueuedPrompt(session: TmuxSession, messageId: String): MultibotProtocol.Event.PromptStatus {
        require(session.hostId == hostId && session.isMultibot)
        return request(MultibotProtocol.Request.CancelQueuedPrompt(session.multibotSessionId, messageId)) {
            it is MultibotProtocol.Event.PromptStatus && it.sessionId == session.multibotSessionId && it.messageId == messageId
        } as MultibotProtocol.Event.PromptStatus
    }

    suspend fun forceSendQueuedPrompt(session: TmuxSession, messageId: String): MultibotProtocol.Event.PromptStatus {
        require(session.hostId == hostId && session.isMultibot)
        return request(MultibotProtocol.Request.ForceSendQueuedPrompt(session.multibotSessionId, messageId)) {
            it is MultibotProtocol.Event.PromptStatus && it.sessionId == session.multibotSessionId && it.messageId == messageId
        } as MultibotProtocol.Event.PromptStatus
    }

    suspend fun rewindSession(session: TmuxSession, messageId: String): MultibotProtocol.Event.SessionRewound {
        require(session.hostId == hostId && session.isMultibot && MultibotRewind.supports(session.multibotAgent))
        require(messageId.isNotBlank())
        return request(
            MultibotProtocol.Request.RewindSession(
                sessionId = session.multibotSessionId,
                agent = session.multibotAgent,
                sourcePath = session.multibotSourcePath,
                messageId = messageId,
            ),
        ) {
            it is MultibotProtocol.Event.SessionRewound &&
                it.sessionId == session.multibotSessionId &&
                it.agent == session.multibotAgent
        } as MultibotProtocol.Event.SessionRewound
    }

    suspend fun interruptSession(session: TmuxSession): MultibotProtocol.Event.SessionInterrupted {
        require(session.hostId == hostId && session.isMultibot && session.multibotAgent != "shell")
        return request(MultibotProtocol.Request.InterruptSession(session.multibotSessionId, session.multibotAgent)) {
            it is MultibotProtocol.Event.SessionInterrupted && it.sessionId == session.multibotSessionId
        } as MultibotProtocol.Event.SessionInterrupted
    }

    suspend fun spawnSession(
        agent: String,
        cwd: String,
        title: String? = null,
        initialPrompt: String? = null,
        options: MultibotSessionOptions? = null,
    ): MultibotProtocol.Event.SessionSpawned = request(MultibotProtocol.Request.SpawnSession(agent, cwd, title, initialPrompt, options)) {
        it is MultibotProtocol.Event.SessionSpawned
    } as MultibotProtocol.Event.SessionSpawned

    suspend fun readOlderHistory(session: TmuxSession, beforeOffset: Long, maxBytes: Int = 524_288, knownProbe: String? = null): MultibotProtocol.Event.History {
        require(session.hostId == hostId)
        return request(MultibotProtocol.Request.ReadHistory(session.multibotSessionId, session.multibotSourcePath, session.multibotAgent,
            beforeOffset = beforeOffset, maxBytes = maxBytes, knownProbe = knownProbe)) {
            it is MultibotProtocol.Event.History && it.sessionId == session.multibotSessionId
        } as MultibotProtocol.Event.History
    }

    suspend fun listCommands(agent: String, cwd: String?): List<MultibotSlashCommand> =
        (request(MultibotProtocol.Request.ListCommands(agent, cwd)) { it is MultibotProtocol.Event.Commands } as MultibotProtocol.Event.Commands).items

    suspend fun listHarnessesCatalog(): MultibotProtocol.Event.Harnesses =
        request(MultibotProtocol.Request.ListHarnesses) { it is MultibotProtocol.Event.Harnesses } as MultibotProtocol.Event.Harnesses

    suspend fun listHarnesses(): List<MultibotHarnessChoice> = listHarnessesCatalog().choices

    suspend fun switchHarness(
        session: MultibotSessionSummary,
        target: MultibotHarnessChoice,
        context: MultibotHandoverContext,
    ): MultibotProtocol.Event.HarnessSwitched = request(MultibotProtocol.Request.SwitchHarness(session, target, context)) {
        it is MultibotProtocol.Event.HarnessSwitched && it.previous.id == session.id
    } as MultibotProtocol.Event.HarnessSwitched

    suspend fun forkSession(
        session: TmuxSession,
        context: MultibotHandoverContext,
        title: String? = null,
        options: MultibotSessionOptions? = null,
    ): MultibotProtocol.Event.SessionForked {
        require(session.hostId == hostId && session.isMultibot && session.multibotAgent != "shell")
        return request(MultibotProtocol.Request.ForkSession(session.toMultibotSummary(), context, title, options)) {
            it is MultibotProtocol.Event.SessionForked && it.sourceId == session.multibotSessionId
        } as MultibotProtocol.Event.SessionForked
    }

    suspend fun sendCrossSession(fromSessionId: String, targetSessionId: String, text: String): MultibotProtocol.Event.SendAccepted {
        require(text.isNotBlank()) { "Message is empty or invalid" }
        return request(MultibotProtocol.Request.SendCrossSession(fromSessionId, targetSessionId, text)) {
            it is MultibotProtocol.Event.SendAccepted && it.sessionId == targetSessionId
        } as MultibotProtocol.Event.SendAccepted
    }

    suspend fun respondPermission(
        session: TmuxSession,
        requestId: String,
        decision: MultibotPermissionDecision,
    ): MultibotProtocol.Event.PermissionResolved {
        require(session.hostId == hostId && session.isMultibot)
        require(requestId.isNotBlank()) { "Approval request is missing its id" }
        return request(MultibotProtocol.Request.RespondPermission(session.multibotSessionId, requestId, decision)) {
            it is MultibotProtocol.Event.PermissionResolved && it.sessionId == session.multibotSessionId && it.requestId == requestId
        } as MultibotProtocol.Event.PermissionResolved
    }

    suspend fun listRooms(): List<RoomSummary> =
        (request(MultibotProtocol.Request.ListRooms) { it is MultibotProtocol.Event.Rooms } as MultibotProtocol.Event.Rooms).rooms

    suspend fun createRoom(name: String, memberSessionIds: List<String>): RoomSummary {
        require(name.isNotBlank()) { "Room name is empty or invalid" }
        require(memberSessionIds.isNotEmpty()) { "Pick at least one chat" }
        return (request(MultibotProtocol.Request.CreateRoom(name.trim(), memberSessionIds)) {
            it is MultibotProtocol.Event.RoomCreated
        } as MultibotProtocol.Event.RoomCreated).room
    }

    suspend fun updateRoomMembers(roomId: String, name: String? = null, memberSessionIds: List<String>): RoomSummary {
        require(roomId.isNotBlank() && memberSessionIds.isNotEmpty()) { "Pick at least one chat" }
        return (request(MultibotProtocol.Request.UpdateRoomMembers(roomId, name?.trim(), memberSessionIds)) {
            it is MultibotProtocol.Event.RoomUpdated && it.room.id == roomId
        } as MultibotProtocol.Event.RoomUpdated).room
    }

    suspend fun deleteRoom(roomId: String): String {
        require(roomId.isNotBlank())
        return (request(MultibotProtocol.Request.DeleteRoom(roomId)) {
            it is MultibotProtocol.Event.RoomDeleted && it.roomId == roomId
        } as MultibotProtocol.Event.RoomDeleted).roomId
    }

    suspend fun getRoomHistory(roomId: String, limit: Int? = null): List<RoomMessage> {
        require(roomId.isNotBlank())
        return (request(MultibotProtocol.Request.GetRoomHistory(roomId, limit)) {
            it is MultibotProtocol.Event.RoomHistory && it.roomId == roomId
        } as MultibotProtocol.Event.RoomHistory).messages
    }

    suspend fun sendRoomMessage(roomId: String, text: String): RoomMessage {
        require(roomId.isNotBlank())
        require(text.isNotBlank()) { "Message is empty or invalid" }
        return (request(MultibotProtocol.Request.SendRoomMessage(roomId, text)) {
            it is MultibotProtocol.Event.RoomMessageAppend && it.roomId == roomId
        } as MultibotProtocol.Event.RoomMessageAppend).message
    }

    suspend fun disconnect() {
        val link = transport
        transport = null
        daemonVersion = null
        _activeLink.value = null
        _bridges.value = null
        val failure = MultibotDisconnected("Multibot disconnected. Reconnecting")
        pending?.result?.completeExceptionally(failure)
        watchers.values.forEach { it.close(failure) }
        failVoiceTurns(failure)
        failUsageReads(failure)
        failSecretStages(SecretStageFailed(SECRET_STAGE_NOT_CONNECTED))
        withContext(NonCancellable) { runCatching { link?.close() } }
    }

    override fun close() {
        closed = true
        scope.launch { disconnect(); scope.cancel() }
    }
}
