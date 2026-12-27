package dev.multiprompt.companion.ssh

import android.util.Log
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.CreatedSession
import dev.multiprompt.companion.model.AgentHarness
import dev.multiprompt.companion.model.AgentKind
import dev.multiprompt.companion.model.RemoteDirectory
import dev.multiprompt.companion.model.RemoteListing
import dev.multiprompt.companion.model.TmuxSession
import dev.multiprompt.companion.model.DissolvedSession
import dev.multiprompt.companion.security.SecretStorage
import dev.multiprompt.companion.upload.DeviceFile
import dev.multiprompt.companion.account.DeviceKeys
import dev.multiprompt.companion.account.DeviceKeyStore
import dev.multiprompt.companion.reader.TranscriptProtocol
import dev.multiprompt.companion.reader.ChatHistory
import dev.multiprompt.companion.reader.ChatHistoryProtocol
import dev.multiprompt.companion.reader.ChatHistoryCache
import dev.multiprompt.companion.reader.ChatHistoryPrefetch
import dev.multiprompt.companion.reader.ChatUploadedFiles
import dev.multiprompt.companion.reader.UploadedRemoteFile
import java.util.Base64
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.connectbot.sshlib.AuthResult
import org.connectbot.sshlib.ConnectResult
import org.connectbot.sshlib.HostKeyVerifier
import org.connectbot.sshlib.KeyFingerprint
import org.connectbot.sshlib.PublicKey
import org.connectbot.sshlib.SessionExit
import org.connectbot.sshlib.SshClient
import org.connectbot.sshlib.SshClientConfig
import java.io.ByteArrayOutputStream

data class PresentedHostKey(
    val type: String,
    val fingerprint: String,
    val changed: Boolean,
    val publicKey: String? = null,
)

sealed class SshProblem(message: String) : Exception(message) {
    class HostKeyRequired(val presented: PresentedHostKey) :
        SshProblem(
            if (presented.changed) {
                "Host key changed: ${presented.fingerprint}"
            } else {
                "Trust host key ${presented.fingerprint} to continue"
            },
        )

    class Connection(message: String) : SshProblem(message)
    class Authentication(message: String) : SshProblem(message)
    class LinkUnavailable(message: String) : SshProblem(message)

    companion object {
        private const val KEY_REJECTED = " does not accept this phone's login key."
        fun keyRejected(label: String) = "$label$KEY_REJECTED"
        fun isKeyRejected(error: String) = error.endsWith(KEY_REJECTED)
    }
}

class SshRepository(private val secrets: SecretStorage) {
    data class StreamSnapshot(
        val output: String,
        val screenOutput: String,
        val details: TmuxText.RuntimeDetails,
        val pickerOptions: List<TmuxText.ModelPickerOption>,
        val waitingForInput: Boolean,
        val alternateOn: Boolean,
        val confirmationVisible: Boolean,
        val eta: TmuxText.SessionEtaState?,
        val hookState: TmuxText.HookState?,
    )

    data class HostSessions(
        val sessions: List<TmuxSession>,
        val etaStates: Map<String, TmuxText.SessionEtaState> = emptyMap(),
    )

    private val linkScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val links = LinkPool<SshClient>(
        isAlive = { it.isAuthenticated },
        close = { client -> withTimeoutOrNull(LINK_CLOSE_TIMEOUT_MS) { runCatching { client.disconnect() } } },
    )

    suspend fun <T> withServerLink(
        host: HostProfile,
        stallMs: Long? = null,
        block: suspend (SshClient) -> T,
    ): T = withContext(Dispatchers.IO) {
        try {
            links.use(host.id, LinkPolicy.identity(host), stallMs, { openClient(host, pooled = true) }, block)
        } finally {
            linkScope.launch {
                delay(LinkPolicy.IDLE_MS)
                links.sweep()
            }
        }
    }

    fun closeServerLinks() {
        linkScope.launch { links.sweep(idleMs = 0L) }
    }

    suspend fun dropServerLinks() = withContext(Dispatchers.IO) { links.dropAll() }

    suspend fun listSessions(host: HostProfile): HostSessions = withContext(Dispatchers.IO) {
        withTimeout(CONNECTION_TIMEOUT_MS) {
            withServerLink(host, stallMs = LinkPolicy.LIST_STALL_MS) { client ->
                val result = execute(client, TmuxParser.command())
                val sessions = TmuxParser.parse(host.id, result.stdout)
                val etaStates = TmuxParser.parseEtaStates(result.stdout)
                Log.i(
                    LOG_TAG,
                    "tmux stdoutBytes=${result.stdout.toByteArray().size}, " +
                        "stderrBytes=${result.stderr.toByteArray().size}, sessions=${sessions.size}",
                )
                TmuxParser.error(result.stdout)?.let { error ->
                    throw SshProblem.Connection("The VPS cannot run tmux: $error")
                }
                if (!TmuxParser.hasEnvelope(result.stdout)) {
                    val detail = result.stderr.trim().ifBlank { result.stdout.trim() }
                    if (detail.isNotBlank()) {
                        throw SshProblem.Connection("tmux: ${detail.lines().first().take(200)}")
                    }
                    throw SshProblem.Connection("The VPS returned an incomplete tmux response. Refresh to retry.")
                }
                if (sessions.isEmpty() && result.stderr.isNotBlank()) {
                    throw SshProblem.Connection("tmux: ${result.stderr.trim().lines().first().take(200)}")
                }
                HostSessions(sessions = sessions, etaStates = etaStates)
            }
        }
    }

    internal fun deviceLoginKey(): ByteArray? = runCatching { DeviceKeyStore(secrets).privateKey() }.getOrNull()

    suspend fun openMultibot(
        host: HostProfile,
        command: String = dev.multiprompt.companion.reader.MultibotProtocol.COMMAND,
    ): dev.multiprompt.companion.reader.MultibotTransport {
        val client = openClient(host, pooled = true)
        try {
            val session = client.openSession() ?: throw SshProblem.Connection("The SSH server refused the Multibot daemon channel")
            if (!session.requestExec(command)) {
                session.close()
                throw SshProblem.Connection("The host refused Multibot daemon startup; check ~/.multibot/multibotd")
            }
            return object : dev.multiprompt.companion.reader.MultibotTransport {
                override val stdout = session.stdout
                override val stderr = session.stderr
                override suspend fun write(bytes: ByteArray) {
                    if (bytes.size <= FileUpload.CHUNK_BYTES) {
                        session.write(bytes)
                        return
                    }
                    withContext(kotlinx.coroutines.NonCancellable) {
                        for (start in bytes.indices step FileUpload.CHUNK_BYTES) {
                            session.write(bytes.copyOfRange(start, minOf(start + FileUpload.CHUNK_BYTES, bytes.size)))
                        }
                    }
                }
                override suspend fun exitDescription(): String = session.exitInfo.await().toString()
                override suspend fun close() {
                    runCatching { session.close() }
                    runCatching { client.disconnect() }
                }
            }
        } catch (failure: Exception) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { runCatching { client.disconnect() } }
            throw failure
        }
    }

    suspend fun connect(host: HostProfile, keepAlive: Boolean = false): SshClient = openClient(host, pooled = keepAlive)

    private suspend fun openClient(host: HostProfile, pooled: Boolean): SshClient = withContext(Dispatchers.IO) {
        if (host.isBridged) throw SshProblem.Connection("Not available for bridged laptops")
        val probe = PinningHostKeyVerifier(host.hostKeyType, host.hostKeyFingerprint, host.hostKeys)
        val client = SshClient(
            SshClientConfig {
                this.host = host.hostname
                this.port = host.port
                hostKeyVerifier = probe
                clientVersion = "SSH-2.0-multiprompt_android_1"
                if (pooled) {
                    autoDisconnectOnLastChannelClose = false
                    keepAliveIntervalMs = LinkPolicy.KEEPALIVE_MS
                }
            },
        )
        val result = client.connect()
        if (result !is ConnectResult.Success) {
            runCatching { client.disconnect() }
            probe.presented?.let { presented -> throw SshProblem.HostKeyRequired(presented) }
            throw SshProblem.Connection("Could not connect to ${host.label}: $result")
        }

        val hostPrivateKey = secrets.get(host.keySecretId)
        val privateKey = hostPrivateKey ?: deviceLoginKey()
            ?: run {
                client.disconnect()
                throw SshProblem.Authentication("This phone could not read its login key. Refresh to try again.")
            }
        val passphrase = (if (hostPrivateKey != null) host.passphraseSecretId else null)
            ?.let(secrets::get)
            ?.toString(Charsets.UTF_8)
            ?.ifBlank { null }
        val auth = client.authenticatePublicKey(host.username, privateKey, passphrase)
        if (auth !is AuthResult.Success) {
            client.disconnect()
            throw SshProblem.Authentication(SshProblem.keyRejected(host.label))
        }
        client
    }

    suspend fun runDeviceKeyCommand(host: HostProfile, command: String): Boolean = withContext(Dispatchers.IO) {
        require(DeviceKeys.validCommand(command)) { "Invalid device key command" }
        withTimeout(CONNECTION_TIMEOUT_MS) {
            withAuthenticatedClient(host) { client ->
                execute(client, command).requireSuccess("change the device key")
                true
            }
        }
    }

    suspend fun captureSession(client: SshClient, sessionName: String): String {
        val result = execute(client, TmuxCommands.capture(sessionName))
        result.requireSuccess("capture session output")
        return result.stdout.trimEnd()
    }

    suspend fun streamSession(
        client: SshClient,
        sessionName: String,
        agent: AgentKind = AgentKind.OTHER,
        onBytes: () -> Unit = {},
        hosted: Boolean = false,
        onSnapshot: (StreamSnapshot) -> Unit,
    ) = coroutineScope {
        val session = client.openSession()
            ?: throw SshProblem.Connection("The SSH server refused a reader channel")
        try {
            if (!session.requestExec(TmuxCommands.stream(sessionName, hosted))) {
                throw SshProblem.Connection("The SSH server refused the tmux reader")
            }
            val err = async { session.stderr.drain() }
            var alternateOn = false
            var etaState: TmuxText.SessionEtaState? = null
            var hookState: TmuxText.HookState? = null
            val pending = StringBuilder()
            for (chunk in session.stdout) {
                onBytes()
                pending.append(chunk.toString(Charsets.UTF_8))
                while (true) {
                    val end = pending.indexOf("\n")
                    if (end < 0) break
                    val line = pending.substring(0, end).trimEnd('\r')
                    pending.delete(0, end + 1)
                    if (line.startsWith(TmuxCommands.ALT_PREFIX)) {
                        alternateOn = line.removePrefix(TmuxCommands.ALT_PREFIX).trim() == "1"
                        continue
                    }
                    if (line.startsWith(TmuxCommands.ETA_PREFIX)) {
                        val payload = line.removePrefix(TmuxCommands.ETA_PREFIX).trim()
                        val decoded = TmuxText.decodeHex(payload)
                        etaState = decoded
                            .takeIf(String::isNotBlank)
                            ?.let(TmuxText::parseSessionEtaStates)
                            ?.values
                            ?.firstOrNull()
                        hookState = decoded
                            .takeIf(String::isNotBlank)
                            ?.let(TmuxText::parseHookStates)
                            ?.values
                            ?.firstOrNull()
                        continue
                    }
                    if (line.startsWith(TmuxCommands.SNAPSHOT_PREFIX)) {
                        val encoded = line.removePrefix(TmuxCommands.SNAPSHOT_PREFIX)
                        if (encoded.length > MAX_SNAPSHOT_HEX_CHARS) {
                            throw SshProblem.Connection("The tmux snapshot was unexpectedly large")
                        }
                        val rawOutput = TmuxText.leftAligned(TmuxText.decodeSnapshot(encoded))
                        val mobileOutput = TmuxText.withoutActiveComposer(
                            rawOutput,
                            agent,
                        )
                        onSnapshot(
                            StreamSnapshot(
                                output = mobileOutput,
                                screenOutput = rawOutput,
                                details = TmuxText.runtimeDetails(rawOutput),
                                pickerOptions = TmuxText.modelPickerOptions(rawOutput),
                                waitingForInput = TmuxText.isWaitingForInput(rawOutput, agent),
                                alternateOn = alternateOn,
                                confirmationVisible = TmuxText.isModelSwitchConfirmation(rawOutput),
                                eta = etaState,
                                hookState = hookState,
                            ),
                        )
                    }
                }
                if (pending.length > MAX_SNAPSHOT_HEX_CHARS + TmuxCommands.SNAPSHOT_PREFIX.length) {
                    throw SshProblem.Connection("The tmux snapshot was unexpectedly large")
                }
            }
            CommandResult(
                stdout = "",
                stderr = err.await(),
                exit = session.exitInfo.await(),
            ).requireSuccess("keep the session reader connected")
        } finally {
            session.close()
        }
    }

    suspend fun prefetchChatHistories(host: HostProfile, sessions: List<TmuxSession>, script: ByteArray, cache: ChatHistoryCache) =
        withContext(Dispatchers.IO) {
            withServerLink(host) { client ->
                val identities = sessions.map { ChatHistoryProtocol.Identity(it.agent, it.name, it.workingDirectory, it.hostSessionId) }
                streamChatHistory(client, script) { exchange -> ChatHistoryPrefetch.refresh(cache, host, identities, exchange) }
            }
        }

    suspend fun readChatHistory(host: HostProfile, session: TmuxSession, script: ByteArray): ChatHistory? =
        withContext(Dispatchers.IO) {
            withServerLink(host) { client ->
                val identity = ChatHistoryProtocol.Identity(session.agent, session.name, session.workingDirectory, session.hostSessionId)
                var history: ChatHistory? = null
                streamChatHistory(client, script) { exchange ->
                    val page = ChatHistoryProtocol.parse(exchange(ChatHistoryProtocol.request(1, identity, ChatHistory())), 1, identity)
                    history = page?.let { ChatHistory().apply(it) }
                }
                history
            }
        }

    suspend fun streamChatHistory(
        client: SshClient,
        script: ByteArray,
        exchange: suspend (suspend (String) -> String) -> Unit,
    ) = streamChatHistory(client, script, 45_000L, exchange)

    suspend fun streamChatHistory(
        client: SshClient,
        script: ByteArray,
        timeoutMs: Long,
        exchange: suspend (suspend (String) -> String) -> Unit,
    ) = withContext(Dispatchers.IO) {
        coroutineScope {
            val session = client.openSession()
                ?: throw SshProblem.LinkUnavailable("The SSH server refused a history channel")
            try {
                check(session.requestExec(ChatHistoryProtocol.command(script)))
                launch { for (chunk in session.stderr) { } }
                val framer = ChatHistoryProtocol.Framer()
                suspend fun line(): String {
                    var reply: String? = null
                    while (reply == null) {
                        val chunk = session.stdout.receiveCatching().getOrNull()
                            ?: throw SshProblem.Connection("The history reader is unavailable")
                        val replies = framer.feed(chunk)
                        check(replies.size <= 1 && (replies.isEmpty() || !framer.hasPending()))
                        reply = replies.firstOrNull()
                    }
                    return reply
                }
                when (withTimeout(45_000L) { line() }) {
                    ChatHistoryProtocol.HAVE -> Unit
                    ChatHistoryProtocol.NEED -> session.write(Base64.getEncoder().encode(script) + byteArrayOf(10))
                    else -> throw SshProblem.Connection("The history reader did not start")
                }
                exchange { query ->
                    withTimeout(timeoutMs) {
                        session.write(query.toByteArray(Charsets.UTF_8))
                        line()
                    }
                }
            } finally {
                session.close()
            }
        }
    }

    suspend fun streamTranscript(
        client: SshClient,
        initialIdentity: TranscriptProtocol.Identity,
        onResponse: (TranscriptProtocol.Response) -> Unit,
    ) = coroutineScope {
        require(TranscriptProtocol.supports(initialIdentity.agent))
        val session = client.openSession()
            ?: throw SshProblem.Connection("The SSH server refused a transcript channel")
        try {
            if (!session.requestExec("exec python3 ~/.local/share/zigshell/mp_complete.py --serve")) {
                throw SshProblem.Connection("The SSH server refused the transcript helper")
            }
            launch { for (chunk in session.stderr) {  } }
            val framer = TranscriptProtocol.Framer()
            var identity = initialIdentity
            var token: String? = null
            var requestId = 0L
            while (isActive) {
                if (requestId % 15L == 0L) {
                    identity = initialIdentity
                    token = null
                }
                requestId++
                val response = withTimeout(20_000L) {
                    session.write(TranscriptProtocol.request(requestId, identity, token).toByteArray(Charsets.UTF_8))
                    var wire: String? = null
                    while (wire == null) {
                        val chunk = session.stdout.receiveCatching().getOrNull()
                            ?: throw SshProblem.Connection("The transcript helper is unavailable")
                        val frames = framer.feed(chunk)
                        check(frames.size <= 1 && (frames.isEmpty() || !framer.hasPending())) {
                            "Unexpected transcript response"
                        }
                        wire = frames.firstOrNull()
                    }
                    TranscriptProtocol.parse(wire, requestId, identity)
                        ?: throw SshProblem.Connection("Invalid transcript response")
                }
                check(response.status != "same" || token != null) { "Unexpected unchanged transcript" }
                if (response.status == "missing") {
                    identity = initialIdentity
                    token = null
                } else {
                    identity = identity.copy(sid = response.sid)
                    token = response.token
                }
                onResponse(response)
                delay(2_000L)
            }
        } finally {
            session.close()
        }
    }

    suspend fun piModels(host: HostProfile): List<dev.multiprompt.companion.reader.PiModel> = withContext(Dispatchers.IO) {
        withTimeout(PI_MODELS_TIMEOUT_MS) {
            withServerLink(host) { client ->
                coroutineScope {
                    val session = client.openSession()
                        ?: throw SshProblem.Connection("The SSH server refused a model list channel")
                    try {
                        if (!session.requestExec("exec python3 ~/.local/share/zigshell/mp_complete.py --serve")) {
                            throw SshProblem.Connection("The SSH server refused the model list helper")
                        }
                        launch { for (chunk in session.stderr) { } }
                        session.write(dev.multiprompt.companion.reader.PiModels.request(1).toByteArray(Charsets.UTF_8))
                        val framer = TranscriptProtocol.Framer()
                        var wire: String? = null
                        while (wire == null) {
                            val chunk = session.stdout.receiveCatching().getOrNull()
                                ?: throw SshProblem.Connection("The model list helper is unavailable")
                            val frames = framer.feed(chunk)
                            check(frames.size <= 1 && (frames.isEmpty() || !framer.hasPending())) {
                                "Unexpected model list response"
                            }
                            wire = frames.firstOrNull()
                        }
                        dev.multiprompt.companion.reader.PiModels.parse(wire, 1)
                            ?: throw SshProblem.Connection("Invalid model list response")
                    } finally {
                        session.close()
                    }
                }
            }
        }
    }

    suspend fun heldPrompt(
        client: SshClient,
        script: ByteArray,
        sessionName: String,
        record: dev.multiprompt.companion.reader.QueuedMessages.SentPrompt,
        cancel: Boolean,
    ): org.json.JSONObject {
        val op = if (cancel) "cancel_queued" else "send"
        val query = org.json.JSONObject().put("op", op).put("id", 1).put("tmux", sessionName)
            .put("text", record.text).put("queued_at", record.sentAtMillis).put("message_id", record.messageId)
        var receipt = org.json.JSONObject()
        streamChatHistory(client, script) { exchange ->
            val wire = org.json.JSONObject(exchange(query.toString() + "\n")).getString("wire")
            if (!wire.startsWith("@mp\t1\t$op\tok\t")) {
                throw SshProblem.Connection(if (cancel && wire.contains("\tnot_queued\t"))
                    "Message already sent to the terminal; cannot cancel" else "The host could not confirm this message action")
            }
            if (!cancel) receipt = wire.lineSequence().filter { it.startsWith("{") }
                .map { org.json.JSONObject(it) }.first { it.optString("role") == "delivery" }
        }
        return receipt
    }

    suspend fun restartAi(
        client: SshClient,
        script: ByteArray,
        sessionName: String,
        sid: String,
        cwd: String,
    ): dev.multiprompt.companion.reader.AiStopped.Outcome {
        val query = dev.multiprompt.companion.reader.AiStopped.query(1, sessionName, sid, cwd)
        var outcome: dev.multiprompt.companion.reader.AiStopped.Outcome =
            dev.multiprompt.companion.reader.AiStopped.Outcome.Failed("The host did not answer the restart")
        streamChatHistory(client, script) { exchange ->
            val wire = org.json.JSONObject(exchange(query)).getString("wire")
            outcome = dev.multiprompt.companion.reader.AiStopped.outcome(wire, 1)
        }
        return outcome
    }

    suspend fun freshStart(
        client: SshClient,
        script: ByteArray,
        provider: String,
        sid: String,
    ): dev.multiprompt.companion.reader.FreshStart.Outcome {
        val query = dev.multiprompt.companion.reader.FreshStart.query(1, provider, sid)
        var outcome: dev.multiprompt.companion.reader.FreshStart.Outcome =
            dev.multiprompt.companion.reader.FreshStart.Outcome.Failed(dev.multiprompt.companion.reader.FreshStart.NO_ANSWER)
        streamChatHistory(client, script) { exchange ->
            outcome = dev.multiprompt.companion.reader.FreshStart.outcome(exchange(query), 1)
        }
        return outcome
    }

    suspend fun switchAi(
        client: SshClient,
        script: ByteArray,
        provider: String,
        sid: String,
        to: String,
    ): dev.multiprompt.companion.reader.SwitchAi.Outcome {
        val query = dev.multiprompt.companion.reader.SwitchAi.query(1, provider, sid, to)
        var outcome: dev.multiprompt.companion.reader.SwitchAi.Outcome =
            dev.multiprompt.companion.reader.SwitchAi.Outcome.Failed(dev.multiprompt.companion.reader.SwitchAi.NO_ANSWER)
        streamChatHistory(client, script, timeoutMs = 60_000L) { exchange ->
            outcome = dev.multiprompt.companion.reader.SwitchAi.outcome(exchange(query), 1, to)
        }
        return outcome
    }

    suspend fun restartNewest(
        client: SshClient,
        script: ByteArray,
        provider: String,
        sid: String,
        tmux: String = "",
    ): dev.multiprompt.companion.reader.RestartNewest.Outcome {
        val query = dev.multiprompt.companion.reader.RestartNewest.query(1, provider, sid, tmux)
        var outcome: dev.multiprompt.companion.reader.RestartNewest.Outcome =
            dev.multiprompt.companion.reader.RestartNewest.Outcome.Failed(dev.multiprompt.companion.reader.RestartNewest.NO_ANSWER)
        streamChatHistory(client, script) { exchange ->
            outcome = dev.multiprompt.companion.reader.RestartNewest.outcome(exchange(query), 1)
        }
        return outcome
    }

    suspend fun restartNewestBatch(
        host: HostProfile,
        script: ByteArray,
        targets: List<dev.multiprompt.companion.reader.RestartNewest.Target>,
    ): dev.multiprompt.companion.reader.RestartNewest.BatchResult = withContext(Dispatchers.IO) {
        if (targets.isEmpty()) return@withContext dev.multiprompt.companion.reader.RestartNewest.BatchResult()
        withTimeout(CONNECTION_TIMEOUT_MS + targets.size * 15_000L) {
            withAuthenticatedClient(host) { client ->
                var restarted = 0
                var restarting = 0
                var waiting = 0
                var failed = 0
                streamChatHistory(client, script) { exchange ->
                    targets.forEachIndexed { index, target ->
                        val id = index + 1L
                        val query = dev.multiprompt.companion.reader.RestartNewest.query(
                            id, target.provider, target.sid, target.tmux,
                        )
                        when (dev.multiprompt.companion.reader.RestartNewest.outcome(exchange(query), id)) {
                            dev.multiprompt.companion.reader.RestartNewest.Outcome.Restarted -> restarted++
                            dev.multiprompt.companion.reader.RestartNewest.Outcome.Restarting -> restarting++
                            dev.multiprompt.companion.reader.RestartNewest.Outcome.Waiting -> waiting++
                            is dev.multiprompt.companion.reader.RestartNewest.Outcome.Failed -> failed++
                        }
                    }
                }
                dev.multiprompt.companion.reader.RestartNewest.BatchResult(
                    restarted = restarted,
                    restarting = restarting,
                    waiting = waiting,
                    failed = failed,
                )
            }
        }
    }

    suspend fun sendPrompt(client: SshClient, sessionName: String, prompt: String) {
        require(prompt.isNotBlank()) { "Enter a prompt first" }
        val bytes = prompt.toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_PROMPT_BYTES) { "The prompt is too large" }
        execute(client, TmuxCommands.pastePrompt(sessionName), stdin = bytes)
            .requireSuccess("send the prompt")
    }

    suspend fun uploadFile(client: SshClient, sessionName: String, file: DeviceFile, uploadsRoot: String = FileUpload.LEGACY_ROOT): String = withContext(Dispatchers.IO) {
        val failure = "Could not send ${file.name} to the server"
        if (file.size !in 0..FileUpload.MAX_BYTES) throw SshProblem.Connection("$failure: file is bigger than 200 MB")
        val remoteName = FileUpload.remoteName(file.name)
        val result = try {
            file.open().use { input ->
                execute(client, FileUpload.command(sessionName, remoteName, file.size, uploadsRoot), stdinStream = input)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (problem: SshProblem) {
            throw problem
        } catch (_: Exception) {
            throw SshProblem.Connection(failure)
        }
        val status = result.exit as? SessionExit.Status
        if (status == null || status.code != 0L) {
            val detail = result.stderr.lineSequence()
                .map { it.trim('\r', ' ', '\t') }
                .lastOrNull { it.isNotEmpty() }
                .orEmpty()
                .take(200)
            throw SshProblem.Connection(if (detail.isBlank()) failure else "$failure: $detail")
        }
        FileUpload.parsePath(result.stdout, remoteName)
            ?: throw SshProblem.Connection("$failure: the server did not say where it saved it")
    }

    suspend fun performAction(client: SshClient, sessionName: String, action: TmuxAction) {
        execute(client, TmuxCommands.action(sessionName, action))
            .requireSuccess(
                when (action) {
                    TmuxAction.ENTER -> "send Enter"
                    TmuxAction.INTERRUPT -> "interrupt the session"
                    TmuxAction.ESCAPE -> "stop the agent"
                    TmuxAction.SCROLL_UP -> "scroll the agent history up"
                    TmuxAction.SCROLL_BOTTOM -> "return to the live view"
                },
            )
    }

    suspend fun createClaudeSession(host: HostProfile, remotePath: String): String =
        createAgentSession(host, remotePath, AgentHarness.CLAUDE).name

    suspend fun createShellSession(host: HostProfile, remotePath: String): String =
        createAgentSession(host, remotePath, AgentHarness.SHELL).name

    suspend fun createAgentSession(
        host: HostProfile,
        remotePath: String,
        harness: AgentHarness,
        readerScript: ByteArray? = null,
    ): CreatedSession = withContext(Dispatchers.IO) {
        withTimeout(CONNECTION_TIMEOUT_MS) {
            withAuthenticatedClient(host) { client ->
                val project = remotePath.substringAfterLast('/').lowercase()
                    .replace(Regex("[^a-z0-9]+"), "-")
                    .trim('-')
                    .ifBlank { "workspace" }
                    .take(24)
                val agent = harness.agent
                val live = agent != null
                val stamp = System.currentTimeMillis().toString(36)
                val sessionName = if (agent != null) AgentKind.liveChatName(agent, project, stamp) else "${harness.namePrefix}-$project-$stamp"
                val sid = if (live) UUID.randomUUID().toString() else ""
                val command = TmuxCommands.newSessionCommand(sessionName, remotePath, harness, sid)
                val result = execute(client, command, stdin = if (live) readerScript else null)
                result.requireSuccess("create the ${harness.label} session")
                require(result.stdout.lineSequence().any {
                    it.trim() == "${TmuxCommands.CREATED_PREFIX}$sessionName"
                }) { "The VPS did not confirm the new tmux session" }
                CreatedSession(sessionName, sid)
            }
        }
    }

    suspend fun readRemoteImage(host: HostProfile, remotePath: String, maxBytes: Int = 5 * 1024 * 1024): ByteArray {
        require(remotePath.isNotBlank() && '\u0000' !in remotePath)
        require(maxBytes in 1..(5 * 1024 * 1024))
        return withTimeout(20_000) {
            withServerLink(host) { client ->
                coroutineScope {
                    val session = client.openSession() ?: throw SshProblem.LinkUnavailable("The SSH server refused an image channel")
                    try {
                        check(session.requestExec("head -c ${maxBytes + 1} -- ${TmuxParser.shellQuote(remotePath)}"))
                        val errors = async { session.stderr.drain() }
                        val bytes = ByteArrayOutputStream()
                        for (chunk in session.stdout) {
                            require(bytes.size() + chunk.size <= maxBytes) { "Image exceeds 5 MB" }
                            bytes.write(chunk)
                        }
                        CommandResult("", errors.await(), session.exitInfo.await()).requireSuccess("read the image")
                        require(bytes.size() > 0) { "Image is empty" }
                        bytes.toByteArray()
                    } finally { session.close() }
                }
            }
        }
    }

    suspend fun downloadUploadedFile(
        host: HostProfile,
        file: UploadedRemoteFile,
        maxBytes: Int = ChatUploadedFiles.MAX_DOWNLOAD_BYTES,
    ): ByteArray {
        val command = ChatUploadedFiles.buildDownloadCommand(file.sessionDir, file.fileName, maxBytes)
        return withTimeout(60_000) {
            withServerLink(host) { client ->
                coroutineScope {
                    val session = client.openSession() ?: throw SshProblem.LinkUnavailable("The SSH server refused a file channel")
                    try {
                        check(session.requestExec(command))
                        val errors = async { session.stderr.drain() }
                        val bytes = ByteArrayOutputStream()
                        for (chunk in session.stdout) {
                            require(bytes.size() + chunk.size <= maxBytes) { "Uploaded file exceeds 25 MB limit" }
                            bytes.write(chunk)
                        }
                        val stderr = errors.await()
                        val exitInfo = session.exitInfo.await()
                        when ((exitInfo as? SessionExit.Status)?.code) {
                            2L -> throw SshProblem.Connection("Uploaded file is no longer on the server")
                            3L -> throw SshProblem.Connection("Uploaded file exceeds 25 MB limit")
                            else -> CommandResult("", stderr, exitInfo).requireSuccess("download ${file.fileName}")
                        }
                        bytes.toByteArray()
                    } finally { session.close() }
                }
            }
        }
    }

    suspend fun listDirectories(host: HostProfile, path: String? = null): RemoteListing =
        withContext(Dispatchers.IO) {
            withTimeout(CONNECTION_TIMEOUT_MS) {
                withAuthenticatedClient(host) { client ->
                    val result = execute(client, TmuxCommands.listDirectories(path))
                    result.requireSuccess("list the folders in ${path ?: "the home directory"}")
                    var root = path.orEmpty()
                    val directories = buildList {
                        result.stdout.lineSequence()
                            .filter(String::isNotBlank)
                            .forEach { line ->
                                val separator = line.indexOf('\t')
                                val name = if (separator > 0) line.substring(0, separator) else line.trim()
                                when {
                                    name == DIRECTORY_ROOT_MARKER -> {
                                        root = line.substring(separator + 1).trim()
                                    }
                                    name.isNotBlank() -> add(
                                        RemoteDirectory(
                                            name = name,
                                            isRepo = separator > 0 &&
                                                line.substring(separator + 1).trim() == "1",
                                        ),
                                    )
                                }
                            }
                    }.take(MAX_DIRECTORY_ENTRIES)
                    RemoteListing(root = root, directories = directories)
                }
            }
        }

    suspend fun dissolveSession(host: HostProfile, sessionName: String) =
        withContext(Dispatchers.IO) {
            withTimeout(CONNECTION_TIMEOUT_MS) {
                withAuthenticatedClient(host) { client ->
                    execute(client, TmuxCommands.dissolveSession(sessionName))
                        .requireSuccess("dissolve the tmux session")
                }
            }
        }

    suspend fun latestClaudeSessionId(host: HostProfile, workingDirectory: String): String? =
        withContext(Dispatchers.IO) {
            try {
                withTimeoutOrNull(LAUNCH_LOOKUP_TIMEOUT_MS) {
                    withAuthenticatedClient(host) { client ->
                        execute(client, TmuxCommands.latestClaudeSessionId(workingDirectory))
                            .stdout.trim()
                            .lineSequence()
                            .firstOrNull { it.isNotBlank() }
                            ?.takeIf { DissolvedSession.validClaudeSessionId(it) }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (throwable: Throwable) {
                null
            }
        }

    suspend fun readTokenLadderStatus(host: HostProfile): String =
        withContext(Dispatchers.IO) {
            try {
                withTimeout(CONNECTION_TIMEOUT_MS) {
                    withAuthenticatedClient(host) { client ->
                        val result = execute(client, TmuxCommands.tokenLadderStatus())
                        result.requireSuccess("read AI usage")
                        result.stdout
                    }
                }
            } catch (cancelled: CancellationException) {
                if (cancelled is TimeoutCancellationException) throw SshProblem.Connection("Could not read AI usage")
                throw cancelled
            }
        }

    suspend fun etaAccuracy(host: HostProfile): List<TmuxText.AgentAccuracy> =
        withContext(Dispatchers.IO) {
            withTimeout(CONNECTION_TIMEOUT_MS) {
                withAuthenticatedClient(host) { client ->
                    val result = execute(client, TmuxCommands.etaLogCommand())
                    result.requireSuccess("read the estimate log")
                    TmuxText.etaAccuracy(TmuxText.decodeHex(result.stdout.trim()))
                }
            }
        }

    suspend fun resurrectSession(host: HostProfile, session: DissolvedSession) =
        withContext(Dispatchers.IO) {
            require(session.resumeCommand.isNotBlank()) { "This agent does not expose a resume command" }
            withTimeout(CONNECTION_TIMEOUT_MS) {
                withAuthenticatedClient(host) { client ->
                    execute(
                        client,
                        if (session.liveSessionId.isNotBlank()) {
                            TmuxCommands.resurrectLiveChat(session.tmuxSessionName, session.liveSessionId)
                        } else TmuxCommands.resurrectSession(
                            sessionName = session.tmuxSessionName,
                            displayName = session.displayName,
                            workingDirectory = session.workingDirectory,
                            resumeCommand = session.resumeCommand,
                        )
                    ).requireSuccess("restore the archived session")
                }
            }
        }

    suspend fun nativeSkills(host: HostProfile, sessionName: String, script: ByteArray, workingDirectory: String = "") =
        withContext(Dispatchers.IO) {
            withTimeout(CONNECTION_TIMEOUT_MS) {
                withAuthenticatedClient(host) { client ->
                    val result = execute(client, TmuxCommands.nativeSkills(sessionName, workingDirectory), stdin = script)
                    result.requireSuccess("read this session’s native skills")
                    dev.multiprompt.companion.skills.NativeSkills.parse(result.stdout)
                }
            }
        }

    suspend fun renameSession(host: HostProfile, sessionName: String, displayName: String, tellAgent: Boolean) =
        withContext(Dispatchers.IO) {
            withTimeout(CONNECTION_TIMEOUT_MS) {
                withAuthenticatedClient(host) { client ->
                    execute(
                        client,
                        TmuxCommands.rename(sessionName, displayName, tellAgent),
                        "/rename $displayName".toByteArray(Charsets.UTF_8).takeIf { tellAgent },
                    ).requireSuccess("rename the session")
                }
            }
        }

    private suspend fun <T> withAuthenticatedClient(
        host: HostProfile,
        block: suspend (SshClient) -> T,
    ): T {
        val client = connect(host)
        return try {
            block(client)
        } finally {
            runCatching { client.disconnect() }
        }
    }

    suspend fun answerQuestion(client: SshClient, sessionName: String, question: dev.multiprompt.companion.reader.PendingQuestion, screen: String, choices: Set<Int>, other: String) {
        execute(client, TmuxCommands.questionAnswer(sessionName, question, screen, choices, other),
            other.takeIf { it.isNotBlank() }?.toByteArray(Charsets.UTF_8)).requireSuccess("answer the question")
    }

    suspend fun selectModelPickerOption(client: SshClient, sessionName: String, index: Int) {
        execute(client, TmuxCommands.modelPickerOption(sessionName, index))
            .requireSuccess("select the model picker option")
    }

    private data class CommandResult(
        val stdout: String,
        val stderr: String,
        val exit: SessionExit?,
    ) {
        fun requireSuccess(operation: String) {
            val status = exit as? SessionExit.Status
            if (status == null || status.code != 0L) {
                val detail = stderr.trim().lineSequence().firstOrNull().orEmpty().take(200)
                throw SshProblem.Connection(
                    if (detail.isBlank()) "Could not $operation" else "Could not $operation: $detail",
                )
            }
        }
    }

    private suspend fun execute(
        client: SshClient,
        command: String,
        stdin: ByteArray? = null,
        stdinStream: java.io.InputStream? = null,
    ): CommandResult = coroutineScope {
        val session = client.openSession()
            ?: throw SshProblem.LinkUnavailable("The SSH server refused a command channel")
        try {
            if (!session.requestExec(command)) {
                throw SshProblem.LinkUnavailable("The SSH server refused the tmux query")
            }
            val out = async { session.stdout.drain() }
            val err = async { session.stderr.drain() }
            if (stdin != null) {
                session.write(stdin)
                session.sendEof()
            }
            if (stdinStream != null) {
                val buffer = ByteArray(FileUpload.CHUNK_BYTES)
                while (true) {
                    val count = stdinStream.read(buffer)
                    if (count < 0) break
                    session.write(buffer.copyOf(count))
                }
                session.sendEof()
            }
            CommandResult(
                stdout = out.await(),
                stderr = err.await(),
                exit = session.exitInfo.await(),
            )
        } finally {
            session.close()
        }
    }

    private suspend fun ReceiveChannel<ByteArray>.drain(): String {
        val buffer = ByteArrayOutputStream()
        for (chunk in this) {
            if (buffer.size() + chunk.size > MAX_COMMAND_OUTPUT) {
                throw SshProblem.Connection("The tmux session list was unexpectedly large")
            }
            buffer.write(chunk)
        }
        return buffer.toString(Charsets.UTF_8.name())
    }

    private class PinningHostKeyVerifier(
        private val expectedType: String?,
        private val expectedFingerprint: String?,
        private val expectedKeys: List<String>,
    ) : HostKeyVerifier {
        @Volatile
        var presented: PresentedHostKey? = null
            private set

        override suspend fun verify(key: PublicKey): Boolean {
            val fingerprint = KeyFingerprint.sha256(key.encoded)
            val publicKey = "${key.type} ${Base64.getEncoder().encodeToString(key.encoded)}"
            val accepted = expectedKeys.any { trusted ->
                trusted.substringBefore(' ') == key.type && runCatching {
                    Base64.getDecoder().decode(trusted.substringAfter(' ')).contentEquals(key.encoded)
                }.getOrDefault(false)
            } || (expectedFingerprint != null &&
                expectedType == key.type && expectedFingerprint == fingerprint)
            if (!accepted) {
                presented = PresentedHostKey(
                    type = key.type,
                    fingerprint = fingerprint,
                    changed = expectedFingerprint != null || expectedKeys.isNotEmpty(),
                    publicKey = publicKey,
                )
            }
            return accepted
        }
    }

    private companion object {
        const val LOG_TAG = "MultipromptSSH"
        const val CONNECTION_TIMEOUT_MS = 20_000L
        const val LINK_CLOSE_TIMEOUT_MS = 2_000L
        const val PI_MODELS_TIMEOUT_MS = 35_000L
        const val MAX_COMMAND_OUTPUT = 2 * 1024 * 1024
        const val MAX_PROMPT_BYTES = 64 * 1024
        const val MAX_SNAPSHOT_HEX_CHARS = 1024 * 1024
        const val MAX_DIRECTORY_ENTRIES = 500
        const val LAUNCH_LOOKUP_TIMEOUT_MS = 8_000L
        const val DIRECTORY_ROOT_MARKER = "@root"
    }
}
