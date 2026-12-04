package dev.multiprompt.companion.reader

import dev.multiprompt.companion.computer.ComputerTarget
import dev.multiprompt.companion.computer.ComputerTunnel
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.AgentKind
import dev.multiprompt.companion.skills.NativeSkill
import dev.multiprompt.companion.skills.SkillsLoader
import dev.multiprompt.companion.ssh.FileUpload
import dev.multiprompt.companion.ssh.SshRepository
import dev.multiprompt.companion.ssh.TmuxAction
import dev.multiprompt.companion.ssh.TmuxText
import dev.multiprompt.companion.upload.DeviceFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.connectbot.sshlib.SshClient
import java.util.concurrent.atomic.AtomicBoolean

sealed interface ReaderStatus {
    data object Connecting : ReaderStatus
    data object Live : ReaderStatus
    data object Closed : ReaderStatus
    data class Failed(val message: String) : ReaderStatus
}

data class ReaderState(
    val output: String = "",
    val screenOutput: String = "",
    val runtimeDetails: TmuxText.RuntimeDetails = TmuxText.RuntimeDetails(),
    val modelPickerOptions: List<TmuxText.ModelPickerOption> = emptyList(),
    val nativeSkills: List<dev.multiprompt.companion.skills.NativeSkill> = emptyList(),
    val skillsLoading: Boolean = false,
    val skillsError: String? = null,
    val status: ReaderStatus = ReaderStatus.Connecting,
    val sending: Boolean = false,
    val working: Boolean = false,
    val actionError: String? = null,
    val lastUpdatedAtMillis: Long = 0,
    val completedActions: Long = 0,
    val failedActions: Long = 0,
    val waitingForInput: Boolean = false,
    val lastFailure: String? = null,
    val eta: TmuxText.SessionEta? = null,
    val hookState: TmuxText.HookState? = null,
    val sentPrompts: List<String> = emptyList(),
    val sentRecord: List<QueuedMessages.SentPrompt> = emptyList(),
    val alternateOn: Boolean = false,
    val transcript: List<TranscriptMessage>? = null,
    val aiRestartRequestedAtMillis: Long = 0,
    val pendingModelFamily: String? = null,
    val modelSwitchFailure: String? = null,
    val multibotOptions: MultibotSessionOptions = MultibotSessionOptions(),
    val queued: List<MultibotQueuedPrompt> = emptyList(),
    val pendingPermissions: List<MultibotPermissionPrompt> = emptyList(),
    val respondingPermissionId: String? = null,
)

internal fun transcriptAfterUpdate(
    current: List<TranscriptMessage>?,
    response: TranscriptProtocol.Response?,
): List<TranscriptMessage>? = when (response?.status) {
    null, "same" -> current
    "ok" -> response.messages
    else -> null
}

internal fun nextPaneState(
    current: ReaderState,
    frame: SshRepository.StreamSnapshot,
    agent: AgentKind,
    settings: HostSettings?,
    nowMillis: Long,
): ReaderState? {
    if (current.status is ReaderStatus.Live &&
        current.lastFailure == null &&
        current.pendingModelFamily == null &&
        current.screenOutput == frame.screenOutput &&
        current.alternateOn == frame.alternateOn &&
        current.hookState == frame.hookState &&
        frame.eta == null
    ) {
        return null
    }
    val merged = TmuxText.mergeSnapshot(current.output, frame.output)
    val parsed = TmuxText.runtimeDetails(merged)
    val liveDetails = when {
        frame.details.model != null -> frame.details
        parsed.model != null -> parsed
        else -> current.runtimeDetails
    }
    val resolvedFamily = HostSettings.family(liveDetails.model)
        ?: HostSettings.family(settings?.model?.takeIf { it.isNotEmpty() })
    val clearedPending = current.pendingModelFamily != null && resolvedFamily == current.pendingModelFamily
    return current.copy(
        output = merged,
        screenOutput = frame.screenOutput,
        runtimeDetails = liveDetails,
        modelPickerOptions = frame.pickerOptions,
        status = ReaderStatus.Live,
        lastFailure = null,
        lastUpdatedAtMillis = nowMillis,
        waitingForInput = frame.waitingForInput,
        alternateOn = frame.alternateOn,
        eta = frame.eta?.toEta(nowMillis),
        hookState = frame.hookState,
        working = frame.hookState?.active ?: paneWorking(frame.screenOutput, agent),
        pendingModelFamily = if (clearedPending) null else current.pendingModelFamily,
        modelSwitchFailure = if (clearedPending) null else current.modelSwitchFailure,
    )
}

internal fun unconfirmedAfterResync(history: ChatHistory, sent: List<QueuedMessages.SentPrompt>): List<QueuedMessages.SentPrompt> =
    sent.filter { record ->
        record.messageId.isEmpty() || (record.sid.isNotEmpty() && record.sid != history.sid) ||
            history.deliveryState(record) !in setOf(QueuedMessages.Delivery.DELIVERED, QueuedMessages.Delivery.CANCELLED)
    }

sealed interface PromptAdmission {
    data class Recorded(val messageId: String) : PromptAdmission
    data object LegacyEnqueued : PromptAdmission
    data class WaitingForConnection(val id: String) : PromptAdmission
    data class Rejected(val reason: String) : PromptAdmission
}

class SessionReaderConnection(
    private val repository: SshRepository,
    private val host: HostProfile,
    val tmuxSessionName: String,
    val agent: AgentKind = AgentKind.OTHER,
    private val historyScript: ByteArray,
    private val historyCache: ChatHistoryCache,
    private val messageJournal: MessageJournal? = null,
    private val messageGate: MessageGate? = null,
    private val hostSessionId: String = "",
    private val multibotConnection: MultibotConnection? = null,
    multibotSession: dev.multiprompt.companion.model.TmuxSession? = null,
) : AutoCloseable {
    private sealed interface Request {
        data class Prompt(val record: QueuedMessages.SentPrompt) : Request
        data class RuntimeCommand(val text: String) : Request
        data class Cancel(val record: QueuedMessages.SentPrompt) : Request
        data class Action(val action: TmuxAction) : Request
        data class RestartAi(val sid: String, val cwd: String) : Request
        data class FreshStart(val provider: String, val sid: String) : Request
        data class ModelPickerOption(val index: Int) : Request
        data class QuestionAnswer(val question: PendingQuestion, val choices: Set<Int>, val other: String) : Request
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val requests = Channel<Request>(Channel.UNLIMITED)
    private val streamNudge = Channel<Unit>(Channel.CONFLATED)
    private val _state = MutableStateFlow(ReaderState())
    val state: StateFlow<ReaderState> = _state.asStateFlow()

    private var streamClient: SshClient? = null
    @Volatile private var streamProgress: ((SshClient) -> Unit)? = null
    private var streamJob: Job? = null
    private var actionJob: Job? = null
    private val skillsRunning = AtomicBoolean(false)
    private val piModelsRunning = AtomicBoolean(false)
    private val _piModels = MutableStateFlow(PiModelList())
    val piModels: StateFlow<PiModelList> = _piModels.asStateFlow()
    private val harnessesRunning = AtomicBoolean(false)
    private val _harnesses = MutableStateFlow<List<MultibotHarnessChoice>>(emptyList())
    val harnesses: StateFlow<List<MultibotHarnessChoice>> = _harnesses.asStateFlow()

    val multibot: Boolean get() = host.backend == dev.multiprompt.companion.model.HostBackend.MULTIBOT
    var multibotSession: dev.multiprompt.companion.model.TmuxSession? = multibotSession
        private set
    private var multibotHistory: MultibotHistoryReader? = null
    private val _chatHistorySource = MutableStateFlow<ChatHistorySource?>(null)
    val chatHistorySource: StateFlow<ChatHistorySource?> = _chatHistorySource.asStateFlow()

    private fun rejectMutation(): Boolean {
        if (!multibot) return false
        _state.update { it.copy(actionError = MultibotProtocol.READ_ONLY) }
        return true
    }

    fun clearActionError() {
        if (_state.value.actionError == null) return
        _state.update { it.copy(actionError = null) }
    }

    val multibotWritable: Boolean
        get() = multibot && agent != AgentKind.OTHER && multibotConnection != null && multibotSession?.isMultibot == true

    private var historyConnection: ChatHistoryConnection? = null
    private var pendingPromptJob: Job? = null
    private val histories = MutableStateFlow<ChatHistoryConnection?>(null)
    val pendingPrompts = PendingPrompts()
    private var historyIdentity: ChatHistoryProtocol.Identity? = null
    private val pollGate = ChatPollGate()
    private val paneGate = ChatPollGate()

    fun matches(host: HostProfile, agent: AgentKind, hostSessionId: String): Boolean =
        this.host == host && this.agent == agent && this.hostSessionId == hostSessionId

    val sharedMessages: Boolean get() = !multibot && ChatHistoryProtocol.messageProvider(agent, hostSessionId) != null

    suspend fun openComputerTunnel(target: ComputerTarget): ComputerTunnel? {
        val client = streamClient ?: return null
        val forwarder = client.localPortForward(0, target.host, target.port) ?: return null
        return object : ComputerTunnel {
            override val localPort: Int = forwarder.boundPort
            override fun close() {
                runCatching { forwarder.close() }
            }
        }
    }

    fun observe(pane: Boolean = true): AutoCloseable {
        val paneLease = if (pane) paneGate.acquire() else null
        val lease = pollGate.acquire()
        return AutoCloseable {
            lease.close()
            paneLease?.close()
        }
    }

    fun nudge() {
        multibotHistory?.nudge()
        if (ReconnectBackoff.shouldNudge(_state.value.status is ReaderStatus.Failed)) streamNudge.trySend(Unit)
        historyConnection?.takeIf { pollGate.active.value && it.state.value.retrying }?.nudge()
    }

    fun hostSettings(): HostSettings? = historyConnection?.state?.value?.replica?.host?.settings

    suspend fun changeHost(change: HostChange): MessageActionResult =
        if (multibot) MessageActionResult.Rejected(MultibotProtocol.READ_ONLY) else historyConnection?.changeHost(change) ?: MessageActionResult.Rejected("Chat is not ready")

    fun interruptHost(): Boolean = historyConnection?.interruptHost { requests.trySend(Request.Action(TmuxAction.ESCAPE)) } == true

    fun chatHistory(agent: AgentKind, cwd: String): ChatHistorySource {
        if (multibot) {
            return multibotHistory ?: MultibotHistoryReader(requireNotNull(multibotConnection), requireNotNull(multibotSession), pollGate,
                onWorking = { working -> _state.update { it.copy(working = working) } },
                onStatus = { status -> _state.update { it.copy(status = status, lastFailure = (status as? ReaderStatus.Failed)?.message) } },
                onPromptFailed = { message -> _state.update { it.copy(actionError = message) } },
                onPermission = ::applyPermissionEvent,
            ).also {
                multibotHistory = it
                _chatHistorySource.value = it
            }
        }
        require(ChatHistoryProtocol.supports(agent, hostSessionId))
        val identity = ChatHistoryProtocol.Identity(agent, tmuxSessionName, cwd, hostSessionId)
        if (historyIdentity == identity) return requireNotNull(historyConnection)
        historyConnection?.close()
        return ChatHistoryConnection(repository, host, identity, historyScript, historyCache, messageJournal, messageGate,
            sharedClient = { streamClient }, onReply = { client -> client?.let { streamProgress?.invoke(it) } }, pollGate = pollGate)
            .also {
                historyIdentity = identity
                historyConnection = it
                histories.value = it
                _chatHistorySource.value = it
                it.start()
            }
    }

    suspend fun resyncChat(): Boolean {
        val connection = historyConnection ?: return false
        try {
            connection.resync().await()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return false
        }
        val history = connection.state.value.history
        var confirmed = false
        _state.update { current ->
            val remaining = unconfirmedAfterResync(history, current.sentRecord)
            confirmed = history.held.none { held ->
                val record = current.sentRecord.firstOrNull { it.messageId == held.messageId && (it.sid.isEmpty() || it.sid == history.sid) }
                history.deliveryState(record ?: held) !in setOf(QueuedMessages.Delivery.DELIVERED, QueuedMessages.Delivery.CANCELLED)
            } && remaining.isEmpty()
            current
        }
        return confirmed
    }

    fun resetConversation(): kotlinx.coroutines.Deferred<MessageActionResult> =
        if (multibot) kotlinx.coroutines.CompletableDeferred(MessageActionResult.Rejected(MultibotProtocol.READ_ONLY)) else historyConnection?.resetConversation() ?: kotlinx.coroutines.CompletableDeferred(MessageActionResult.Rejected("Chat is not ready"))

    @OptIn(ExperimentalCoroutinesApi::class)
    fun start() {
        if (multibot) return
        if (pendingPromptJob == null) {
            pendingPromptJob = scope.launch {
                combine(histories.flatMapLatest { it?.state ?: flowOf(ChatHistoryState()) }, pendingPrompts.state, pollGate.active) { history, pending, selected ->
                    selected && history.ready && pending.any { !it.issuing && it.error == null }
                }.collect { ready ->
                    if (ready) while (true) {
                        val history = historyConnection ?: break
                        val entry = pendingPrompts.next(pollGate.active.value && history.state.value.ready) ?: break
                        val admission = history.submit(entry.text, messageId = entry.id)
                        pendingPrompts.complete(entry.id, admission)
                        if (admission is PromptAdmission.Rejected) {
                            if (PendingPrompts.retryable(admission.reason)) delay(1_000L)
                            else _state.update { it.copy(actionError = admission.reason) }
                        }
                    }
                }
            }
        }
        if (actionJob == null) {
            actionJob = scope.launch {
                for (request in requests) runAction(request)
            }
        }
        startStream()
    }

    fun loadSkills(script: ByteArray, workingDirectory: String = historyIdentity?.cwd.orEmpty()) {
        loadSkills { repository.nativeSkills(host, tmuxSessionName, script, workingDirectory) }
    }

    internal fun loadSkills(
        retryDelayMillis: Long = SkillsLoader.RETRY_DELAY_MILLIS,
        fetch: suspend () -> List<NativeSkill>,
    ) {
        if (multibot || agent != AgentKind.CLAUDE || !skillsRunning.compareAndSet(false, true)) return
        _state.update { it.copy(skillsLoading = true, skillsError = null) }
        scope.launch {
            val outcome = try {
                SkillsLoader.load(retryDelayMillis, fetch)
            } finally {
                skillsRunning.set(false)
            }
            when (outcome) {
                is SkillsLoader.Outcome.Loaded ->
                    _state.update { it.copy(nativeSkills = outcome.skills, skillsLoading = false) }
                is SkillsLoader.Outcome.Failed ->
                    _state.update { it.copy(skillsLoading = false, skillsError = outcome.message) }
            }
        }
    }

    fun loadPiModels() {
        loadPiModels { repository.piModels(host) }
    }

    fun loadHarnesses() {
        val connection = multibotConnection ?: return
        if (!multibot || agent == AgentKind.OTHER || !harnessesRunning.compareAndSet(false, true)) return
        scope.launch {
            try {
                _harnesses.value = connection.listHarnesses()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
            } finally {
                harnessesRunning.set(false)
            }
        }
    }

    fun loadMultibotCommands() {
        loadMultibotCommands { connection ->
            connection.listCommands(
                requireNotNull(multibotSession?.multibotAgent) { "Chat has no Multibot agent" },
                multibotSession?.workingDirectory?.takeIf(String::isNotBlank),
            )
        }
    }

    internal fun loadMultibotCommands(retryDelayMillis: Long = SkillsLoader.RETRY_DELAY_MILLIS, fetch: suspend (MultibotConnection) -> List<MultibotSlashCommand>) {
        val connection = multibotConnection ?: return
        if (!multibot || agent == AgentKind.OTHER || !skillsRunning.compareAndSet(false, true)) return
        _state.update { it.copy(skillsLoading = true, skillsError = null) }
        scope.launch {
            val outcome = try {
                SkillsLoader.load(retryDelayMillis) {
                    fetch(connection).map { item ->
                        NativeSkill(item.name, item.description, item.trigger, item.source, item.opensInTerminal)
                    }
                }
            } finally {
                skillsRunning.set(false)
            }
            when (outcome) {
                is SkillsLoader.Outcome.Loaded ->
                    _state.update { it.copy(nativeSkills = outcome.skills, skillsLoading = false) }
                is SkillsLoader.Outcome.Failed ->
                    _state.update { it.copy(skillsLoading = false, skillsError = outcome.message) }
            }
        }
    }

    internal fun loadPiModels(fetch: suspend () -> List<PiModel>) {
        if (multibot || agent != AgentKind.PI || !piModelsRunning.compareAndSet(false, true)) return
        _piModels.update { it.copy(loading = true, error = null) }
        scope.launch {
            try {
                val models = fetch()
                _piModels.value = PiModelList(models, error = if (models.isEmpty()) PiModels.EMPTY else null)
            } catch (_: TimeoutCancellationException) {
                _piModels.update { it.copy(loading = false, error = PiModels.FAILED) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _piModels.update { it.copy(loading = false, error = PiModels.FAILED) }
            } finally {
                piModelsRunning.set(false)
            }
        }
    }

    suspend fun changePiModel(model: PiModel): MessageActionResult =
        if (multibot) MessageActionResult.Rejected(MultibotProtocol.READ_ONLY) else historyConnection?.changePiModel(model) ?: MessageActionResult.Rejected("Chat is not ready")

    suspend fun sendPrompt(text: String): PromptAdmission {
        if (multibotWritable) return scope.async { sendMultibotPrompt(text) }.await()
        if (rejectMutation()) return PromptAdmission.Rejected(MultibotProtocol.READ_ONLY)
        if (sharedMessages) {
            val history = historyConnection ?: return PromptAdmission.Rejected("Chat is not ready")
            if (!pollGate.active.value) return PromptAdmission.Rejected("Chat is no longer selected")
            if (text.isBlank() || '\u0000' in text) return PromptAdmission.Rejected("Message is empty or invalid")
            pendingPrompts.state.value.firstOrNull { MessageIdentity.same(it.identityText, MessageIdentity.text(text)) && it.error == null }?.let {
                return PromptAdmission.WaitingForConnection(it.id)
            }
            history.state.value.messageError?.let { return PromptAdmission.Rejected(it) }
            val admission = if (history.state.value.ready) history.submit(text) else PromptAdmission.Rejected("Chat is disconnected")
            if (admission is PromptAdmission.Rejected && PendingPrompts.retryable(admission.reason)) {
                val entry = pendingPrompts.enqueue(text)
                if (history.state.value.retrying) history.nudge()
                return PromptAdmission.WaitingForConnection(entry.id)
            }
            return admission
        }
        val origin = historyConnection?.state?.value?.takeIf { it.loaded }?.history
        val prompt = QueuedMessages.SentPrompt(text, System.currentTimeMillis(),
            messageId = "",
            sid = origin?.sid.orEmpty(), inode = origin?.inode ?: 0, afterOffset = origin?.offset ?: 0)
        _state.update { it.copy(sentRecord = it.sentRecord + prompt) }
        val sent = requests.trySend(Request.Prompt(prompt)).isSuccess
        if (!sent) _state.update { it.copy(sentRecord = it.sentRecord.filterNot { record -> record === prompt }) }
        if (sent) {
            _state.update { current ->
                current.copy(
                    output = TmuxText.mergeSnapshot(current.output, "> $text"),
                    sentPrompts = (current.sentPrompts + text).takeLast(SENT_PROMPT_MEMORY),
                )
            }
        }
        return if (sent) PromptAdmission.LegacyEnqueued else PromptAdmission.Rejected("Could not send")
    }

    private suspend fun sendMultibotPrompt(text: String): PromptAdmission {
        val connection = multibotConnection ?: return PromptAdmission.Rejected(MultibotProtocol.READ_ONLY)
        val session = multibotSession ?: return PromptAdmission.Rejected(MultibotProtocol.READ_ONLY)
        if (text.isBlank() || '\u0000' in text) return PromptAdmission.Rejected("Message is empty or invalid")
        val clientRequestId = java.util.UUID.randomUUID().toString()
        val options = MultibotOptions.sendable(_state.value.multibotOptions, session)
        _state.update { it.copy(sending = true, actionError = null) }
        return try {
            val accepted = connection.sendPrompt(session, text, clientRequestId, options)
            accepted.queueId?.let { queueId ->
                val reader = multibotHistory ?: (chatHistory(agent, session.workingDirectory) as MultibotHistoryReader)
                reader.recordQueued(queueId, text)
            }
            _state.update { it.copy(completedActions = it.completedActions + 1) }
            if (accepted.queueId == null) _state.update { it.copy(working = true) }
            PromptAdmission.Recorded(clientRequestId)
        } catch (rejected: MultibotProtocol.DaemonError) {
            _state.update { it.copy(failedActions = it.failedActions + 1, actionError = rejected.message) }
            PromptAdmission.Rejected(rejected.message)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (timeout: TimeoutCancellationException) {
            _state.update { it.copy(failedActions = it.failedActions + 1, actionError = MultibotProtocol.UNKNOWN_DELIVERY) }
            PromptAdmission.Rejected(MultibotProtocol.UNKNOWN_DELIVERY)
        } catch (failure: Exception) {
            _state.update { it.copy(failedActions = it.failedActions + 1, actionError = MultibotProtocol.UNKNOWN_DELIVERY) }
            PromptAdmission.Rejected(MultibotProtocol.UNKNOWN_DELIVERY)
        } finally {
            _state.update { it.copy(sending = false) }
        }
    }

    suspend fun steerPrompt(text: String): PromptAdmission {
        if (!multibotWritable) return PromptAdmission.Rejected(MultibotProtocol.READ_ONLY)
        val connection = multibotConnection ?: return PromptAdmission.Rejected(MultibotProtocol.READ_ONLY)
        val session = multibotSession ?: return PromptAdmission.Rejected(MultibotProtocol.READ_ONLY)
        if (session.multibotAgent == "shell") return PromptAdmission.Rejected(MultibotProtocol.READ_ONLY)
        val body = ChatMention.visible(text)
        if (body.isBlank() || '\u0000' in body) return PromptAdmission.Rejected("Message is empty or invalid")
        val options = MultibotOptions.sendable(_state.value.multibotOptions, session)
        _state.update { it.copy(actionError = null) }
        return try {
            admitSteer(connection.steerSession(session, body, options))
        } catch (rejected: MultibotProtocol.DaemonError) {
            _state.update { it.copy(failedActions = it.failedActions + 1, actionError = rejected.message) }
            PromptAdmission.Rejected(rejected.message)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (timeout: TimeoutCancellationException) {
            _state.update { it.copy(failedActions = it.failedActions + 1, actionError = MultibotProtocol.UNKNOWN_DELIVERY) }
            PromptAdmission.Rejected(MultibotProtocol.UNKNOWN_DELIVERY)
        } catch (failure: Exception) {
            _state.update { it.copy(failedActions = it.failedActions + 1, actionError = MultibotProtocol.UNKNOWN_DELIVERY) }
            PromptAdmission.Rejected(MultibotProtocol.UNKNOWN_DELIVERY)
        }
    }

    private fun admitSteer(status: MultibotProtocol.Event.PromptStatus): PromptAdmission = when (status.status) {
        "failed" -> {
            val message = status.detail.ifBlank { STEER_UNCONFIRMED }
            _state.update { it.copy(failedActions = it.failedActions + 1, actionError = message) }
            PromptAdmission.Rejected(message)
        }
        "sent", "forcing", "queued", "canceled", "cancelled" -> {
            _state.update { it.copy(completedActions = it.completedActions + 1) }
            PromptAdmission.Recorded(status.messageId)
        }
        else -> {
            _state.update { it.copy(failedActions = it.failedActions + 1, actionError = STEER_UNCONFIRMED) }
            PromptAdmission.Rejected(STEER_UNCONFIRMED)
        }
    }

    suspend fun editWaiting(messageId: String, text: String): QueuedEdit.Outcome =
        if (multibot) scope.async { editMultibotQueued(messageId, text) }.await()
        else historyConnection?.editWaiting(messageId, text) ?: QueuedEdit.Outcome.TooLate

    private suspend fun editMultibotQueued(messageId: String, text: String): QueuedEdit.Outcome {
        val connection = multibotConnection ?: return QueuedEdit.Outcome.TooLate
        val session = multibotSession ?: return QueuedEdit.Outcome.TooLate
        if (text.isBlank()) return QueuedEdit.Outcome.Lost("Message is empty or invalid")
        val history = multibotHistory ?: (chatHistory(agent, session.workingDirectory) as MultibotHistoryReader)
        val cancelled = try {
            connection.cancelQueuedPrompt(session, messageId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            return QueuedEdit.Outcome.TooLate
        }
        when (queuedCancelOutcome(cancelled)) {
            QueuedCancel.Unknown -> return QueuedEdit.Outcome.TooLate
            QueuedCancel.Gone -> {
                history.clearQueued(messageId)
                return QueuedEdit.Outcome.TooLate
            }
            QueuedCancel.Canceled -> history.clearQueued(messageId)
        }
        return when (val admission = sendMultibotPrompt(text)) {
            is PromptAdmission.Rejected -> QueuedEdit.Outcome.Lost(admission.reason)
            else -> QueuedEdit.Outcome.Sent(admission)
        }
    }

    private enum class QueuedCancel { Canceled, Gone, Unknown }

    private fun queuedCancelOutcome(status: MultibotProtocol.Event.PromptStatus): QueuedCancel = when (status.status) {
        "canceled", "cancelled" -> QueuedCancel.Canceled
        "sent", "forcing", "not_found" -> QueuedCancel.Gone
        else -> QueuedCancel.Unknown
    }

    fun sendRuntimeCommand(command: String): Boolean {
        if (rejectMutation()) return false
        val sent = requests.trySend(Request.RuntimeCommand(command)).isSuccess
        if (sent) {
            modelFamilyFromCommand(command)?.let(::markModelPick)
            awaitModelSwitchConfirmation(command)
        }
        return sent
    }

    fun markModelPick(family: String) {
        _state.update { it.copy(pendingModelFamily = family, modelSwitchFailure = null) }
    }

    fun markModelPickFailed(message: String) {
        _state.update { it.copy(modelSwitchFailure = message, pendingModelFamily = null) }
    }

    private fun modelFamilyFromCommand(command: String): String? {
        val trimmed = command.trim()
        if (!trimmed.startsWith("/model")) return null
        val tail = trimmed.removePrefix("/model").trim().lowercase()
        return tail.split(Regex("\\s+")).firstOrNull()?.takeIf { it.isNotBlank() }
    }

    fun cancelQueued(messageId: String, held: List<QueuedMessages.SentPrompt> = emptyList()): Boolean {
        queuedPrompt(messageId)?.let { return forceCancelQueued(it) }
        if (multibot) return cancelMultibotQueued(messageId)
        if (rejectMutation()) return false
        val record = (_state.value.sentRecord + held).firstOrNull { it.messageId == messageId } ?: return false
        return requests.trySend(Request.Cancel(record)).isSuccess
    }

    fun forceCancelQueued(prompt: MultibotQueuedPrompt): Boolean = if (multibot) cancelMultibotQueued(prompt.queueId) else false

    fun forceSendQueued(prompt: MultibotQueuedPrompt): Boolean {
        if (!multibot || prompt.text.isBlank()) return false
        val connection = multibotConnection ?: return false
        val session = multibotSession ?: return false
        val history = multibotHistory ?: (chatHistory(agent, session.workingDirectory) as MultibotHistoryReader)
        history.clearQueued(prompt.queueId)
        _state.update { it.copy(actionError = null) }
        scope.launch {
            try {
                val status = forceSendStatus(connection, session, prompt.queueId)
                when (status.status) {
                    "sent", "forcing" -> _state.update { it.copy(completedActions = it.completedActions + 1) }
                    "not_found" -> _state.update { it.copy(failedActions = it.failedActions + 1, actionError = QueuedEdit.TOO_LATE_NOTICE) }
                    "failed" -> {
                        history.recordQueued(prompt.queueId, prompt.text)
                        _state.update { it.copy(failedActions = it.failedActions + 1, actionError = status.detail.ifBlank { MultibotProtocol.UNKNOWN_DELIVERY }) }
                    }
                    else -> {
                        history.recordQueued(prompt.queueId, prompt.text)
                        _state.update { it.copy(failedActions = it.failedActions + 1, actionError = QueuedEdit.TOO_LATE_NOTICE) }
                    }
                }
            } catch (cancelledException: CancellationException) {
                throw cancelledException
            } catch (failure: Exception) {
                history.recordQueued(prompt.queueId, prompt.text)
                _state.update { it.copy(failedActions = it.failedActions + 1, actionError = failure.message ?: MultibotProtocol.UNKNOWN_DELIVERY) }
            }
        }
        return true
    }

    private suspend fun forceSendStatus(
        connection: MultibotConnection,
        session: dev.multiprompt.companion.model.TmuxSession,
        queueId: String,
    ): MultibotProtocol.Event.PromptStatus = try {
        connection.forceSendQueuedPrompt(session, queueId)
    } catch (rejected: MultibotProtocol.DaemonError) {
        if (rejected.code != LEGACY_FORCE_SEND_CODE) throw rejected
        legacyForceSend(connection, session, queueId)
    }

    private suspend fun legacyForceSend(
        connection: MultibotConnection,
        session: dev.multiprompt.companion.model.TmuxSession,
        queueId: String,
    ): MultibotProtocol.Event.PromptStatus {
        val cancelled = connection.cancelQueuedPrompt(session, queueId)
        if (queuedCancelOutcome(cancelled) != QueuedCancel.Canceled) return cancelled
        val options = MultibotOptions.sendable(_state.value.multibotOptions, session)
        return connection.steerSession(session, queuedPromptText(queueId), options)
    }

    private fun queuedPromptText(queueId: String): String =
        _state.value.queued.firstOrNull { it.queueId == queueId }?.text.orEmpty()

    private fun queuedPrompt(queueId: String): MultibotQueuedPrompt? =
        if (multibot) _state.value.queued.firstOrNull { it.queueId == queueId } else null

    fun cancelQueuedPrompt(prompt: MultibotQueuedPrompt): Boolean = forceCancelQueued(prompt)

    private fun cancelMultibotQueued(queueId: String): Boolean {
        val connection = multibotConnection ?: return false
        val session = multibotSession ?: return false
        val history = multibotHistory
        if (history == null) return false
        scope.launch {
            try {
                when (queuedCancelOutcome(connection.cancelQueuedPrompt(session, queueId))) {
                    QueuedCancel.Canceled -> history.clearQueued(queueId)
                    QueuedCancel.Gone -> {
                        history.clearQueued(queueId)
                        _state.update { it.copy(actionError = QueuedEdit.TOO_LATE_NOTICE) }
                    }
                    QueuedCancel.Unknown -> _state.update { it.copy(actionError = QueuedEdit.TOO_LATE_NOTICE) }
                }
            } catch (cancelledException: CancellationException) {
                throw cancelledException
            } catch (rejected: MultibotProtocol.DaemonError) {
                _state.update { it.copy(actionError = rejected.message) }
            } catch (failure: Exception) {
                _state.update { it.copy(actionError = failure.message ?: "Could not cancel the queued message") }
            }
        }
        return true
    }

    fun sendEnter() {
        if (rejectMutation()) return
        requests.trySend(Request.Action(TmuxAction.ENTER))
    }

    fun restartAi(cwd: String): Boolean {
        if (rejectMutation()) return false
        val sid = historyConnection?.state?.value?.history?.sid.orEmpty()
        val sent = requests.trySend(Request.RestartAi(sid, cwd)).isSuccess
        if (sent) _state.update { it.copy(aiRestartRequestedAtMillis = System.currentTimeMillis()) }
        return sent
    }

    fun freshStart(): Boolean {
        if (rejectMutation()) return false
        val provider = ChatHistoryProtocol.hostedProvider(agent, hostSessionId)
        if (!dev.multiprompt.companion.reader.FreshStart.supported(provider, hostSessionId)) return false
        return requests.trySend(Request.FreshStart(requireNotNull(provider), hostSessionId)).isSuccess
    }

    suspend fun switchAi(to: String): SwitchAi.Outcome {
        if (rejectMutation()) return SwitchAi.Outcome.Failed(MultibotProtocol.READ_ONLY)
        val provider = ChatHistoryProtocol.hostedProvider(agent, hostSessionId)
        if (!SwitchAi.supported(provider, hostSessionId) || to == provider || SwitchAi.TARGETS.none { it.provider == to }) {
            return SwitchAi.Outcome.Failed("Switch AI is not available for this chat")
        }
        return try {
            withTimeout(SWITCH_TIMEOUT_MS) {
                withFreshClient { client ->
                    repository.switchAi(client, historyScript, requireNotNull(provider), hostSessionId, to)
                }
            }
        } catch (timeout: TimeoutCancellationException) {
            SwitchAi.Outcome.Unknown
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (throwable: Throwable) {
            SwitchAi.Outcome.Failed(throwable.message ?: SwitchAi.NO_ANSWER)
        }
    }

    suspend fun restartNewest(): RestartNewest.Outcome {
        if (rejectMutation()) return RestartNewest.Outcome.Failed(MultibotProtocol.READ_ONLY)
        val provider = ChatHistoryProtocol.hostedProvider(agent, hostSessionId)
        if (!RestartNewest.supported(provider, hostSessionId)) {
            return RestartNewest.Outcome.Failed(RestartNewest.NOT_HOSTED)
        }
        return try {
            withTimeout(RESTART_NEWEST_TIMEOUT_MS) {
                withFreshClient { client ->
                    repository.restartNewest(client, historyScript, requireNotNull(provider), hostSessionId, tmuxSessionName)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (throwable: Throwable) {
            RestartNewest.Outcome.Failed(throwable.message ?: RestartNewest.NO_ANSWER)
        }
    }

    fun interrupt() {
        if (multibot) {
            interruptMultibot()
            return
        }
        if (rejectMutation()) return
        requests.trySend(Request.Action(TmuxAction.INTERRUPT))
    }

    fun setMultibotOptions(options: MultibotSessionOptions) {
        if (!multibotWritable) return
        _state.update { it.copy(multibotOptions = options) }
    }

    fun publishQueued(prompts: List<MultibotQueuedPrompt>) {
        if (!multibot) return
        _state.update { if (it.queued == prompts) it else it.copy(queued = prompts) }
    }

    fun carryMultibotOptions(targetAgent: String, harnesses: List<MultibotHarnessChoice> = emptyList(), targetModel: String? = null): List<String> {
        val (carried, dropped) = MultibotOptions.carryOptionsTo(targetAgent, _state.value.multibotOptions, harnesses, targetModel)
        _state.update { it.copy(multibotOptions = carried) }
        return dropped
    }

    fun resubscribeMultibot(session: dev.multiprompt.companion.model.TmuxSession) {
        require(session.isMultibot)
        multibotSession = session
        multibotHistory?.close()
        multibotHistory = null
        _chatHistorySource.value = null
        _harnesses.value = emptyList()
        _state.update { it.copy(nativeSkills = emptyList(), skillsError = null, pendingPermissions = emptyList(), respondingPermissionId = null) }
        chatHistory(agent, session.workingDirectory)
        loadMultibotCommands()
    }

    internal fun applyPermissionEvent(event: MultibotProtocol.Event) {
        val sessionId = multibotSession?.multibotSessionId ?: return
        when (event) {
            is MultibotProtocol.Event.PermissionRequest -> {
                val prompt = event.prompt
                if (prompt.sessionId != sessionId) return
                _state.update { state ->
                    if (state.pendingPermissions.any { it == prompt }) state
                    else state.copy(pendingPermissions = state.pendingPermissions.filterNot { it.requestId == prompt.requestId } + prompt)
                }
            }
            is MultibotProtocol.Event.PermissionResolved ->
                if (event.sessionId == sessionId) dropPermission(event.requestId)
            else -> Unit
        }
    }

    private fun dropPermission(requestId: String) {
        _state.update { state ->
            if (state.pendingPermissions.none { it.requestId == requestId } && state.respondingPermissionId != requestId) state
            else state.copy(
                pendingPermissions = state.pendingPermissions.filterNot { it.requestId == requestId },
                respondingPermissionId = state.respondingPermissionId?.takeIf { it != requestId },
            )
        }
    }

    fun respondPermission(prompt: MultibotPermissionPrompt, decision: MultibotPermissionDecision): Boolean {
        val connection = multibotConnection ?: return false
        val session = multibotSession ?: return false
        if (!multibot || !prompt.sessionId.equals(session.multibotSessionId)) return false
        if (_state.value.pendingPermissions.none { it.requestId == prompt.requestId }) return false
        if (_state.value.respondingPermissionId != null) return false
        _state.update { it.copy(respondingPermissionId = prompt.requestId, actionError = null) }
        scope.launch {
            try {
                connection.respondPermission(session, prompt.requestId, decision)
                dropPermission(prompt.requestId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (rejected: MultibotProtocol.DaemonError) {
                _state.update { it.copy(failedActions = it.failedActions + 1, actionError = rejected.message) }
            } catch (failure: Exception) {
                _state.update { it.copy(failedActions = it.failedActions + 1, actionError = failure.message ?: PERMISSION_NOT_SENT) }
            } finally {
                _state.update { it.copy(respondingPermissionId = it.respondingPermissionId?.takeIf { id -> id != prompt.requestId }) }
            }
        }
        return true
    }

    private fun interruptMultibot() {
        val connection = multibotConnection ?: return
        val session = multibotSession ?: return
        _state.update { it.copy(sending = true, actionError = null) }
        scope.launch {
            try {
                val result = connection.interruptSession(session)
                _state.update {
                    it.copy(
                        working = false,
                        completedActions = if (result.ok) it.completedActions + 1 else it.completedActions,
                        failedActions = if (result.ok) it.failedActions else it.failedActions + 1,
                        actionError = if (result.ok) null else result.detail.ifBlank { "No active turn to stop" },
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (rejected: MultibotProtocol.DaemonError) {
                _state.update { it.copy(failedActions = it.failedActions + 1, actionError = rejected.message) }
            } catch (failure: Exception) {
                _state.update { it.copy(failedActions = it.failedActions + 1, actionError = failure.message ?: "Could not stop the turn") }
            } finally {
                _state.update { it.copy(sending = false) }
            }
        }
    }

    fun scrollBackPage() {
        if (multibot) return
        requests.trySend(Request.Action(TmuxAction.SCROLL_UP))
    }

    private val confirmation = ModelSwitchConfirmation({ System.currentTimeMillis() }, MODEL_CONFIRM_TIMEOUT_MS)

    private fun awaitModelSwitchConfirmation(command: String) {
        val trimmed = command.trimStart()
        if (!trimmed.startsWith("/model") && !trimmed.startsWith("/effort")) return
        confirmation.begin()
        scope.launch {
            delay(MODEL_CONFIRM_TIMEOUT_MS + 1)
            if (confirmation.expire()) {
                _state.update { current ->
                    current.copy(
                        modelSwitchFailure = "Model switch did not finish; try again",
                        pendingModelFamily = null,
                    )
                }
            }
        }
    }

    private fun confirmModelSwitchIfAsked(visible: Boolean) {
        if (confirmation.shouldPress(visible)) requests.trySend(Request.Action(TmuxAction.ENTER))
    }

    private suspend fun confirmModelSwitchWhilePaneHidden(command: String) {
        if (paneGate.active.value || !confirmation.pending.value) return
        val family = modelFamilyFromCommand(command)
        val effort = command.trim().takeIf { it.startsWith("/effort ") }?.substringAfter(" ")?.trim()?.lowercase()
        val deadline = System.currentTimeMillis() + MODEL_CONFIRM_STEP_MS * MODEL_CONFIRM_READS
        while (System.currentTimeMillis() < deadline) {
            delay(MODEL_CONFIRM_STEP_MS)
            val screen = runCatching { withServerLink { repository.captureSession(it, tmuxSessionName) } }.getOrNull() ?: return
            if (confirmation.shouldPress(TmuxText.isModelSwitchConfirmation(screen))) {
                withServerLink { repository.performAction(it, tmuxSessionName, TmuxAction.ENTER) }
                continue
            }
            val details = TmuxText.runtimeDetails(screen)
            val applied = if (family != null) HostSettings.family(details.model) == family
                else effort != null && details.effort == effort
            if (applied) {
                confirmation.complete()
                _state.update { it.copy(runtimeDetails = details, pendingModelFamily = null, modelSwitchFailure = null) }
                return
            }
        }
    }

    fun scrollLive() {
        if (multibot) return
        if (_state.value.alternateOn) {
            requests.trySend(Request.Action(TmuxAction.SCROLL_BOTTOM))
        }
    }

    private val _historyPage = MutableStateFlow<String?>(null)
    private val historyMutex = Mutex(false)

    @Volatile
    private var historyMode = false

    private val _historyPages = MutableStateFlow<List<String>>(emptyList())

    private var transcriptHistoryDepth = 0

    val historyPages: StateFlow<List<String>> = _historyPages

    suspend fun enterHistory() {
        historyMutex.withLock {
            if (historyMode) return
            historyMode = true
            _historyPages.value = emptyList()
            _historyPage.value = null
            scrollBackPage()
        }
        val deadline = System.currentTimeMillis() + HISTORY_FIRST_PAGE_MS
        while (System.currentTimeMillis() < deadline && historyMode) {
            val page = _historyPage.value
            if (!page.isNullOrBlank()) {
                historyMutex.withLock { if (historyMode) _historyPages.value = listOf(page) }
                return
            }
            delay(HISTORY_PAGE_POLL_MS)
        }
    }

    suspend fun loadOlderHistoryPage(): Boolean = historyMutex.withLock {
        if (!historyMode) return@withLock false
        val before = _historyPages.value.lastOrNull()
        scrollBackPage()
        val deadline = System.currentTimeMillis() + 3000
        while (System.currentTimeMillis() < deadline) {
            val page = _historyPage.value
            if (page != null && page != before && page !in _historyPages.value) {
                _historyPages.value = _historyPages.value + page
                return@withLock true
            }
            delay(150)
        }
        false
    }

    suspend fun exitHistory() = historyMutex.withLock {
        historyMode = false
        _historyPages.value = emptyList()
        _historyPage.value = null
        scrollLiveDirect()
    }

    suspend fun loadOlderIntoTranscript(): Boolean = historyMutex.withLock {
        if (ChatHistoryProtocol.supports(agent, hostSessionId) || historyMode) return@withLock false
        if (!_state.value.alternateOn) return@withLock false
        val targetDepth = transcriptHistoryDepth + 1
        historyMode = true
        _historyPage.value = null
        repeat(targetDepth) {
            runCatching { pageBackOnce() }
            delay(HISTORY_PAGE_STEP_MS)
        }
        val page = awaitStableHistoryPage()
        scrollLiveDirect()
        delay(HISTORY_RETURN_MS)
        historyMode = false
        _historyPage.value = null
        if (page == null) return@withLock false
        val older = page.trimEnd()
        if (_state.value.output.contains(older)) return@withLock false
        transcriptHistoryDepth = targetDepth
        _state.update { it.copy(output = older + "\n" + it.output) }
        true
    }

    private suspend fun pageBackOnce() = withFreshClient { client ->
        repository.performAction(client, tmuxSessionName, TmuxAction.SCROLL_UP)
    }

    private suspend fun scrollLiveDirect() {
        runCatching {
            withFreshClient { client ->
                repository.performAction(client, tmuxSessionName, TmuxAction.SCROLL_BOTTOM)
            }
        }
    }

    private suspend fun awaitStableHistoryPage(): String? {
        var previous: String? = null
        var stableReads = 0
        val deadline = System.currentTimeMillis() + HISTORY_PAGE_WAIT_MS
        while (System.currentTimeMillis() < deadline) {
            val candidate = _historyPage.value?.takeIf(String::isNotBlank)
            if (candidate != null && candidate == previous) {
                stableReads++
                if (stableReads >= HISTORY_PAGE_STABLE_READS) return candidate
            } else {
                stableReads = 0
                previous = candidate
            }
            delay(HISTORY_PAGE_READ_MS)
        }
        return previous
    }

    fun selectModelPickerOption(index: Int): Boolean {
        if (rejectMutation()) return false
        awaitModelSwitchConfirmation("/model")
        return requests.trySend(Request.ModelPickerOption(index)).isSuccess
    }

    fun answerQuestion(question: PendingQuestion, choices: Set<Int>, other: String): Boolean {
        if (rejectMutation()) return false
        if (_state.value.sending ||
            historyConnection?.state?.value?.history?.pendingQuestions?.contains(question) != true) return false
        return requests.trySend(Request.QuestionAnswer(question, choices, other)).isSuccess
    }

    private fun startStream() {
        if (streamJob?.isActive == true) return
        streamJob = scope.launch {
            ReaderStreamPump<SshClient>(
                wanted = pollGate.active,
                connect = { withTimeout(CONNECT_TIMEOUT_MS) { repository.connect(host, keepAlive = true) } },
                stream = { client, heard ->
                    streamProgress = { source -> if (source === client) heard() }
                    try {
                        paneFrames(paneGate.active) {
                            streamFrames(client, heard)
                            error("The tmux reader ended")
                        }
                    } finally {
                        streamProgress = null
                    }
                },
                release = { client -> runCatching { client.disconnect() } },
                onClient = { client ->
                    streamClient = client
                    if (client != null) _state.update { it.copy(status = ReaderStatus.Live, lastFailure = null) }
                },
                onConnecting = { _state.update { it.copy(status = ReaderStatus.Connecting) } },
                onFailure = { throwable ->
                    val message = throwable.message ?: throwable::class.java.simpleName
                    _state.update { it.copy(status = ReaderStatus.Failed(message), lastFailure = message) }
                },
                reconnectDelayMillis = RECONNECT_DELAY_MS,
                reconnectWait = { millis -> withTimeoutOrNull(millis) { streamNudge.receive() } },
                reuseFirstBytesMillis = REUSE_FIRST_BYTES_MS,
            ).pump()
        }
    }

    private suspend fun streamFrames(client: SshClient, heard: () -> Unit) {
        repository.streamSession(
            client,
            tmuxSessionName,
            agent,
            onBytes = heard,
            hosted = hostSessionId.isNotBlank(),
        ) { frame ->
            confirmModelSwitchIfAsked(frame.confirmationVisible)
            if (historyMode) {
                _historyPage.value = frame.output
                _state.update { current ->
                    current.copy(
                        status = ReaderStatus.Live,
                        alternateOn = frame.alternateOn,
                    )
                }
                return@streamSession
            }
            val settings = hostSettings()
            _state.update { current ->
                nextPaneState(current, frame, agent, settings, System.currentTimeMillis()) ?: current
            }
        }
    }

    private suspend fun runAction(request: Request) {
        if (rejectMutation()) return
        _state.update { it.copy(sending = true, actionError = null) }
        try {
            withTimeout(REQUEST_TIMEOUT_MS) {
                val questionScreen = if (request is Request.QuestionAnswer) {
                    withServerLink { repository.captureSession(it, tmuxSessionName) }
                } else null
                withFreshClient { client ->
                    when (request) {
                        is Request.RuntimeCommand -> {
                            repository.sendPrompt(client, tmuxSessionName, request.text)
                            confirmModelSwitchWhilePaneHidden(request.text)
                        }
                        is Request.Prompt -> repository.sendPrompt(
                            client,
                            tmuxSessionName,
                            request.record.text,
                        )
                        is Request.Cancel -> {
                            repository.heldPrompt(client, historyScript, tmuxSessionName, request.record, cancel = true)
                            _state.update { current -> current.copy(sentRecord = current.sentRecord.filterNot {
                                it.messageId == request.record.messageId
                            } + request.record.copy(delivery = QueuedMessages.Delivery.CANCELLED)) }
                        }
                        is Request.RestartAi -> {
                            val outcome = repository.restartAi(client, historyScript, tmuxSessionName, request.sid, request.cwd)
                            if (outcome is AiStopped.Outcome.Failed) {
                                _state.update { it.copy(aiRestartRequestedAtMillis = 0) }
                                throw dev.multiprompt.companion.ssh.SshProblem.Connection(outcome.message)
                            }
                            Unit
                        }
                        is Request.FreshStart -> {
                            val outcome = repository.freshStart(client, historyScript, request.provider, request.sid)
                            if (outcome is dev.multiprompt.companion.reader.FreshStart.Outcome.Failed) {
                                throw dev.multiprompt.companion.ssh.SshProblem.Connection(outcome.message)
                            }
                            Unit
                        }
                        is Request.Action -> repository.performAction(
                            client,
                            tmuxSessionName,
                            request.action,
                        )
                        is Request.QuestionAnswer -> repository.answerQuestion(
                            client,
                            tmuxSessionName,
                            request.question,
                            requireNotNull(questionScreen),
                            request.choices,
                            request.other,
                        )
                        is Request.ModelPickerOption -> repository.selectModelPickerOption(
                            client,
                            tmuxSessionName,
                            request.index,
                        )
                    }
                }
            }
            _state.update { it.copy(completedActions = it.completedActions + 1) }
        } catch (timeout: TimeoutCancellationException) {
            _state.update {
                it.copy(
                    actionError = "The send timed out",
                    failedActions = it.failedActions + 1,
                    aiRestartRequestedAtMillis = if (request is Request.RestartAi) 0 else it.aiRestartRequestedAtMillis,
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (throwable: Throwable) {
            _state.update {
                it.copy(
                    actionError = throwable.message ?: throwable::class.java.simpleName,
                    failedActions = it.failedActions + 1,
                    aiRestartRequestedAtMillis = if (request is Request.RestartAi) 0 else it.aiRestartRequestedAtMillis,
                )
            }
        } finally {
            _state.update { it.copy(sending = false) }
        }
    }

    private suspend fun <T> withServerLink(block: suspend (SshClient) -> T): T =
        repository.withServerLink(host, block = block)

    suspend fun sendFile(file: DeviceFile): String {
        val uploadsRoot = if (multibot) FileUpload.MULTIBOT_ROOT else FileUpload.LEGACY_ROOT
        val client = withTimeout(CONNECT_TIMEOUT_MS) { repository.connect(host) }
        return try {
            repository.uploadFile(client, tmuxSessionName, file, uploadsRoot)
        } finally {
            runCatching { client.disconnect() }
        }
    }

    private suspend fun <T> withFreshClient(block: suspend (SshClient) -> T): T {
        check(!multibot) { MultibotProtocol.READ_ONLY }
        val client = withTimeout(CONNECT_TIMEOUT_MS) { repository.connect(host) }
        return try {
            block(client)
        } finally {
            runCatching { client.disconnect() }
        }
    }

    override fun close() {
        _state.update { it.copy(status = ReaderStatus.Closed) }
        pollGate.close()
        paneGate.close()
        requests.close()
        streamJob?.cancel()
        actionJob?.cancel()
        historyConnection?.close()
        multibotHistory?.close()
        val oldClient = streamClient
        streamClient = null
        CoroutineScope(Dispatchers.IO).launch {
            runCatching { oldClient?.disconnect() }
        }
        scope.cancel()
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 20_000L
        const val REQUEST_TIMEOUT_MS = 20_000L
        const val SWITCH_TIMEOUT_MS = 75_000L
        const val RESTART_NEWEST_TIMEOUT_MS = 30_000L
        const val RECONNECT_DELAY_MS = 3_000L
        const val REUSE_FIRST_BYTES_MS = 2_000L
        const val SENT_PROMPT_MEMORY = 3
        const val MODEL_CONFIRM_TIMEOUT_MS = 25_000L
        const val MODEL_CONFIRM_STEP_MS = 700L
        const val MODEL_CONFIRM_READS = 8
        const val HISTORY_FIRST_PAGE_MS = 6_000L
        const val HISTORY_PAGE_POLL_MS = 150L
        const val HISTORY_PAGE_STEP_MS = 350L
        const val HISTORY_PAGE_READ_MS = 500L
        const val HISTORY_PAGE_STABLE_READS = 3
        const val HISTORY_PAGE_WAIT_MS = 4_000L
        const val HISTORY_RETURN_MS = 1_200L
        const val LEGACY_FORCE_SEND_CODE = "bad_request"
        const val STEER_UNCONFIRMED = "Steer sent, but the server did not confirm it"
        const val PERMISSION_NOT_SENT = "Not connected. Approval was not sent."
    }
}
