package dev.multiprompt.companion.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.multiprompt.companion.model.AgentKind
import dev.multiprompt.companion.skills.NativeSkill
import dev.multiprompt.companion.skills.NativeSkills
import dev.multiprompt.companion.reader.ChatMention
import dev.multiprompt.companion.reader.MentionChat
import dev.multiprompt.companion.reader.ChatReactions
import dev.multiprompt.companion.reader.ReaderStatus
import dev.multiprompt.companion.ssh.TmuxText
import dev.multiprompt.companion.reader.PendingQuestion
import dev.multiprompt.companion.reader.PiLoginPrompt
import dev.multiprompt.companion.reader.MultibotMessage
import dev.multiprompt.companion.reader.MultibotTodoItem
import dev.multiprompt.companion.reader.ChatHistoryMessage
import dev.multiprompt.companion.reader.ModelChoice
import dev.multiprompt.companion.reader.ModelChoices
import dev.multiprompt.companion.reader.PiModels
import dev.multiprompt.companion.reader.ReaderState
import dev.multiprompt.companion.reader.SessionReaderConnection
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import dev.multiprompt.companion.reader.ChatHistory
import dev.multiprompt.companion.reader.MessageIdentity
import dev.multiprompt.companion.reader.identityText
import dev.multiprompt.companion.reader.MessageActionResult
import dev.multiprompt.companion.reader.MessageProtocol
import dev.multiprompt.companion.reader.PromptAdmission
import dev.multiprompt.companion.reader.PendingPrompts
import dev.multiprompt.companion.reader.QueuedEdit

private data class ReplyJump(val message: ChatHistoryMessage, val reply: ReplyQuote.Reply)

private val FAILURE_LABELS = setOf("Failed", "Confirmation unknown", "Local · unconfirmed", ChatHistory.NOT_SENT)

@Composable
internal fun ChatHistoryView(
    connection: SessionReaderConnection,
    reader: ReaderState,
    agent: AgentKind,
    workingDirectory: String,
    fontScale: Float,
    sunlight: Boolean,
    replyGate: ReplySwipeGate,
    onReply: (String, Boolean) -> Unit,
    onSessionUsed: () -> Unit,
    listState: LazyListState,
    followRequest: Int,
    sessionName: String,
    unreadMessageKey: String?,
    onMarkUnread: (String) -> Unit,
    onReaction: ((ChatHistoryMessage, ChatReactions.Emoji) -> Unit)? = null,
    onSpeakableReplies: (List<dev.multiprompt.companion.reader.ReadAloud.Spoken>) -> Unit = {},
    onChatReady: (Boolean) -> Unit = {},
    onNewBelow: (Int) -> Unit = {},
    focusKey: String? = null,
    bottomPadding: Dp = 0.dp,
    modifier: Modifier = Modifier,
    unreadSinceEpochSeconds: Long? = null,
    onEditPending: ((ChatHistoryMessage) -> Unit)? = null,
    findQuery: String = "",
    findIndex: Int = 0,
    onFindCount: (Int) -> Unit = {},
    mentionChats: List<MentionChat> = emptyList(),
    onSessionLink: ((String) -> Unit)? = null,
    remoteImageLoader: (suspend (String) -> java.io.File?)? = null,
) {
    if (TypingProbe.enabled) SideEffect { TypingProbe.composed("ChatHistoryView") }
    val history = remember(connection, agent, workingDirectory) { connection.chatHistory(agent, workingDirectory) }
    val state by history.state.collectAsState()
    val managed = connection.sharedMessages
    val pendingPrompts by connection.pendingPrompts.state.collectAsState()
    val waiting = state.replica?.messages?.values?.any { it.state == MessageProtocol.State.QUEUED || it.state == MessageProtocol.State.SENT } == true
    val now by produceState(System.currentTimeMillis() / 1000.0, waiting) {
        while (waiting) {
            value = System.currentTimeMillis() / 1000.0
            delay(15_000)
        }
    }
    val seen = remember(history) { HashMap<String, Double>() }
    state.replica?.messages?.values?.forEach { if (it.state == MessageProtocol.State.QUEUED || it.state == MessageProtocol.State.SENT) seen.getOrPut(it.id) { System.currentTimeMillis() / 1000.0 } }
    val shared = state.replica.takeIf { managed }
    val sent = reader.sentRecord.takeUnless { managed }
    val waitingPrompts = if (managed) pendingPrompts else emptyList()
    val messages = remember(state.history, shared, state.unresolved, now, state.retrying, seen, sent, waitingPrompts) {
        state.history.projectMessages(shared, state.unresolved, now, state.retrying, seen, sent = sent, waiting = waitingPrompts)
    }
    val speakable = remember(messages) { dev.multiprompt.companion.reader.ReadAloud.replies(messages) }
    LaunchedEffect(speakable) { onSpeakableReplies(speakable) }
    LaunchedEffect(state.ready) { onChatReady(state.ready) }
    val pendingReset = if (managed) state.unresolved.firstOrNull { it.operation == "reset" }?.id else null
    LaunchedEffect(history, pendingReset) {
        while (pendingReset != null && history.recoverReset(pendingReset, history.actionToken()) != dev.multiprompt.companion.reader.MessageActionResult.Applied) delay(5_000)
    }
    SideEffect {
        history.awaitingMessages(messages.any { it.pending })
        if (!managed) history.deliveryIds(reader.sentRecord.map { it.messageId }.filter { it.isNotEmpty() })
    }
    DisposableEffect(history) { onDispose { history.awaitingMessages(false) } }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val toast: (String) -> Unit = { android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_SHORT).show() }
    val hostClosed by history.hostClosed.collectAsState()
    val hostError by history.hostError.collectAsState()
    val hostRequest = state.replica?.host?.request
    val hostCards = hostRequest?.takeIf { it.id !in hostClosed }?.cards()?.filter { "${it.callId}#${it.index}" !in hostClosed }.orEmpty()
    val questions = if (hostRequest != null) hostCards else state.history.pendingQuestions
    Column(modifier.fillMaxSize()) {
        if (connection.multibot && !connection.multibotWritable) Text("Shell chats open in the terminal", style = Kit.Hint, color = Kit.TextMuted, modifier = Modifier.padding(horizontal = Kit.SideChange))
        state.connectionError?.let { error ->
            KitListGroup(Modifier.padding(horizontal = Kit.SideChange).padding(
                top = if (LocalReaderStyle.current) ReaderFloatingInset + WindowInsets.statusBars.asPaddingValues().calculateTopPadding() else Kit.SideChange,
            )) {
                KitAssistantBubble(error, Modifier.fillMaxWidth())
                KitSecondaryButton("Retry", { history.nudge() }, Modifier.fillMaxWidth())
            }
        }
        state.messageError?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(8.dp)) }
        val hostSettings = connection.hostSettings()
        val piModels by connection.piModels.collectAsState()
        LaunchedEffect(agent, connection) { if (agent == AgentKind.PI) connection.loadPiModels() }
        val modelChoices = remember(agent, hostSettings, reader.pendingModelFamily, piModels.models) {
            if (agent == AgentKind.PI) ModelChoices.pi(piModels.models, hostSettings?.model)
            else ModelChoices.of(agent, hostSettings, reader.pendingModelFamily)
        }
        ChatHistoryList(
            messages = messages,
            remoteImageLoader = remoteImageLoader,
            multibotTodos = state.history.multibotTodos,
            focusKey = focusKey,
            loaded = state.loaded,
            loadFailed = state.connectionError != null,
            hasOlder = if (connection.multibot) !state.loaded || state.history.more else !state.loaded || state.history.start > 0 || state.history.more,
            agent = agent,
            skills = reader.nativeSkills,
            fontScale = fontScale,
            sunlight = sunlight,
            replyGate = replyGate,
            onReply = onReply,
            questions = questions,
            questionError = if (hostRequest != null) hostError else reader.actionError,
            onQuestionChoice = if (hostRequest != null) { question, choices, other ->
                history.answerHost(question, choices, other).also { if (it) onSessionUsed() }
            } else if (!reader.sending && reader.status == ReaderStatus.Live) { question, choices, other ->
                connection.answerQuestion(question, choices, other).also { if (it) onSessionUsed() }
            } else null,
            sessionName = sessionName,
            unreadMessageKey = unreadMessageKey,
            onMarkUnread = onMarkUnread,
            onReaction = onReaction,
            onEditPending = if (managed) onEditPending else null,
            onCancelPending = if (managed) { target ->
                val row = state.replica?.messages?.get(target.requestId)
                if (row != null) scope.launch {
                    if (history.dismiss(row) != MessageActionResult.Applied) toast("Could not cancel yet. Try again")
                }
            } else if (!reader.sending && reader.status == ReaderStatus.Live) { target ->
                connection.cancelQueued(target.requestId, state.history.held)
            } else null,
            onSendAgain = if (managed) { target, confirmed ->
                val row = state.replica?.messages?.get(target.requestId)
                when {
                    pendingPrompts.any { it.id == target.requestId } -> connection.pendingPrompts.retry(target.requestId)
                    target.unknownId != null -> { scope.launch { if (history.replayUnknown(target.unknownId) != MessageActionResult.Applied) toast("Could not send again. Try again") }; true }
                    row == null -> true
                    row.state != MessageProtocol.State.FAILED && !confirmed -> false
                    else -> { scope.launch { if (history.sendAgain(row) is PromptAdmission.Rejected) toast("Could not send again. Try again") else onSessionUsed() }; true }
                }
            } else null,
            onRemove = if (managed) { target ->
                val row = state.replica?.messages?.get(target.requestId)
                scope.launch {
                    val result = when {
                        connection.pendingPrompts.remove(target.requestId) -> MessageActionResult.Applied
                        target.unknownId != null -> history.removeUnknown(target.unknownId)
                        row != null -> history.dismiss(row)
                        else -> MessageActionResult.Applied
                    }
                    if (result != MessageActionResult.Applied) toast("Could not remove yet. Try again")
                }
            } else null,
            collapsePendingReactions = reader.actionError == null,
            working = reader.sending || state.replica?.host?.running == true,
            modelChoices = modelChoices,
            onModelPick = { choice ->
                val pi = choice.pi
                val change = choice.change
                when {
                    pi != null -> if (!reader.sending) scope.launch {
                        val result = connection.changePiModel(pi)
                        if (result == MessageActionResult.Applied) onSessionUsed()
                        toast(PiModels.resultMessage(result, pi))
                    }
                    change == null -> Unit
                    !reader.sending && choice.command != null -> {
                        if (connection.sendRuntimeCommand(choice.command)) onSessionUsed() else toast("Could not send command")
                    }
                    !reader.sending -> scope.launch {
                        connection.markModelPick(change.value)
                        val applied = connection.changeHost(change) == MessageActionResult.Applied
                        if (applied) onSessionUsed() else connection.markModelPickFailed(change.failure)
                        toast(if (applied) change.notice else change.failure)
                    }
                }
            },
            onNearTop = history::nearTop,
            listState = listState,
            followRequest = followRequest,
            onNewBelow = onNewBelow,
            modifier = Modifier.weight(1f),
            bottomPadding = bottomPadding,
            unreadSinceEpochSeconds = unreadSinceEpochSeconds,
            findQuery = findQuery,
            findIndex = findIndex,
            onFindCount = onFindCount,
            mentionChats = mentionChats,
            onSessionLink = onSessionLink,
        )

    }
}

@Composable
internal fun ModelChoiceRow(
    choices: List<ModelChoice>,
    onPick: (ModelChoice) -> Unit,
) {
    if (choices.isEmpty()) return
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
            .padding(horizontal = Kit.SideChange, vertical = Kit.ControlGap),
        horizontalArrangement = Arrangement.spacedBy(Kit.ControlGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        choices.forEach { choice ->
            KitSecondaryButton(
                text = if (choice.current) choice.label + " · current" else choice.label,
                onClick = { onPick(choice) },
            )
        }
    }
}

@Composable
internal fun ChatHistoryList(
    messages: List<ChatHistoryMessage>,
    modifier: Modifier = Modifier,
    focusKey: String? = null,
    loaded: Boolean = true,
    loadFailed: Boolean = false,
    agent: AgentKind = AgentKind.CLAUDE,
    skills: List<NativeSkill> = emptyList(),
    fontScale: Float = 1f,
    sunlight: Boolean = false,
    replyGate: ReplySwipeGate = remember { ReplySwipeGate() },
    onReply: (String, Boolean) -> Unit = { _, _ -> },
    questions: List<PendingQuestion> = emptyList(),
    questionError: String? = null,
    onQuestionChoice: ((PendingQuestion, Set<Int>, String) -> Boolean)? = null,
    modelChoices: List<ModelChoice> = emptyList(),
    onModelPick: ((ModelChoice) -> Unit)? = null,
    onNearTop: (Boolean) -> Unit = {},
    listState: LazyListState = rememberLazyListState(),
    followRequest: Int = 0,
    onNewBelow: (Int) -> Unit = {},
    sessionName: String = "",
    unreadMessageKey: String? = null,
    onMarkUnread: (String) -> Unit = {},
    hasOlder: Boolean = false,
    onReaction: ((ChatHistoryMessage, ChatReactions.Emoji) -> Unit)? = null,
    onCancelPending: ((ChatHistoryMessage) -> Unit)? = null,
    onSendAgain: ((ChatHistoryMessage, Boolean) -> Boolean)? = null,
    onRemove: ((ChatHistoryMessage) -> Unit)? = null,
    multibotTodos: List<MultibotTodoItem> = emptyList(),
    collapsePendingReactions: Boolean = true,
    working: Boolean = false,
    bottomPadding: Dp = 0.dp,
    unreadSinceEpochSeconds: Long? = null,
    onEditPending: ((ChatHistoryMessage) -> Unit)? = null,
    findQuery: String = "",
    findIndex: Int = 0,
    onFindCount: (Int) -> Unit = {},
    mentionChats: List<MentionChat> = emptyList(),
    onSessionLink: ((String) -> Unit)? = null,
    remoteImageLoader: (suspend (String) -> java.io.File?)? = null,
) {
    if (TypingProbe.enabled) SideEffect { TypingProbe.composed("ChatHistoryList") }
    val presentation = remember(messages, agent, collapsePendingReactions) {
        if (agent == AgentKind.CLAUDE) ChatReactions.present(messages, collapsePendingReactions)
        else ChatReactions.Presentation(messages, emptyMap())
    }
    val pillSkills = remember(skills, agent) {
        if (agent == AgentKind.CLAUDE) NativeSkills.catalogue(skills) else skills
    }
    val findHits = remember(presentation.messages, findQuery) {
        if (findQuery.isBlank()) emptyList() else ChatFind.find(presentation.messages.map { ChatFind.display(it.role, it.text) }, findQuery)
    }
    val activeFind = findHits.getOrNull(if (findHits.isEmpty()) -1 else findIndex.coerceIn(0, findHits.lastIndex))
    val hitsByMessage = remember(findHits) { findHits.groupBy { it.message } }
    SideEffect { onFindCount(findHits.size) }
    val showDots = working || awaitingReply(presentation.messages, questions.size)
    val showModels = modelChoices.isNotEmpty() && onModelPick != null
    val leading = ChatOpenAnchor.leading(questions.size, showDots, showModels)
    val piLogin = remember(presentation.messages) {
        PiLoginPrompt.current(presentation.messages)
    }
    val firstUnreadKey = remember(presentation.messages, unreadMessageKey, unreadSinceEpochSeconds) {
        ChatOpenAnchor.unreadKey(presentation.messages, unreadMessageKey, unreadSinceEpochSeconds)
    }
    var openHold by remember(listState) { mutableStateOf(unreadMessageKey != null || unreadSinceEpochSeconds != null) }
    val nearTop by rememberUpdatedState(onNearTop)
    var pendingJump by remember { mutableStateOf<ReplyJump?>(null) }
    var highlightedKey by remember { mutableStateOf<String?>(null) }
    var confirmResend by remember { mutableStateOf<ChatHistoryMessage?>(null) }
    confirmResend?.let { target ->
        KitSheet(onDismiss = { confirmResend = null }) {
            Text("Your agent may already have this message. Sending again may duplicate it. Send again?", color = Kit.Text)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                KitSecondaryButton("Cancel", { confirmResend = null })
                KitPrimaryButton("Send again", {
                    confirmResend = null
                    onSendAgain?.invoke(target, true)
                })
            }
        }
    }
    LaunchedEffect(focusKey) { if (focusKey != null) highlightedKey = focusKey }
    val context = LocalContext.current
    LaunchedEffect(pendingJump, presentation.messages, hasOlder, loaded, questions, showDots, showModels) {
        val request = pendingJump ?: return@LaunchedEffect
        val visible = presentation.messages
        val keys = visible.map { it.key }
        val texts = visible.map { it.text }
        val before = visible.indexOfFirst { it.key == request.message.key }.takeIf { it >= 0 }
            ?: visible.indexOfLast { it.role == request.message.role && MessageIdentity.same(it.identityText, request.message.identityText) }
        val source = ReplyQuote.sourceIndex(texts, before, request.reply.quoted)
        if (source != null) {
            highlightedKey = keys[source]
            listState.scrollToItem(keys.lastIndex - source + leading)
            pendingJump = null
        } else if (before < 0 || (!hasOlder && loaded)) {
            pendingJump = null
            android.widget.Toast.makeText(context, "Original message not found", android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    LaunchedEffect(highlightedKey) {
        if (highlightedKey != null) {
            delay(2_000)
            highlightedKey = null
        }
    }
    val atBottom = !listState.canScrollBackward && pendingJump == null
    val anchorPosition = ChatOpenAnchor.listIndex(presentation.messages, firstUnreadKey, leading)
    val holdingForUnread = openHold && anchorPosition != null
    val newest = messages.lastOrNull()
    LaunchedEffect(newest?.key, newest?.text, newest?.pending, questions) {
        if (atBottom && !holdingForUnread && findQuery.isBlank()) listState.scrollToItem(0)
    }
    LaunchedEffect(activeFind?.message, activeFind?.start, activeFind?.end, leading) {
        val hit = activeFind ?: return@LaunchedEffect
        if (findQuery.isBlank()) return@LaunchedEffect
        openHold = false
        val listIndex = leading + (presentation.messages.lastIndex - hit.message)
        if (listIndex >= 0) listState.scrollToItem(listIndex)
    }
    LaunchedEffect(followRequest) {
        if (followRequest > 0) {
            openHold = false
            listState.scrollToItem(0)
        }
    }
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { if (it is DragInteraction.Start) openHold = false }
    }
    LaunchedEffect(openHold, anchorPosition, pendingJump != null, findQuery.isNotBlank()) {
        if (!openHold || pendingJump != null || findQuery.isNotBlank()) return@LaunchedEffect
        val position = anchorPosition ?: return@LaunchedEffect
        listState.scrollToItem(position)
        val info = listState.layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.index == position }
        if (item != null) {
            val viewport = info.viewportSize.height - info.beforeContentPadding - info.afterContentPadding
            listState.scrollToItem(position, ChatOpenAnchor.scrollOffset(item.size, viewport))
        }
        openHold = false
    }
    var newBelow by remember { mutableStateOf(0) }
    var previousMessages by remember { mutableStateOf<List<ChatHistoryMessage>?>(null) }
    val scrolledUp = listState.canScrollBackward
    LaunchedEffect(messages) {
        val before = previousMessages
        previousMessages = messages
        if (scrolledUp && before != null) newBelow += newRepliesBetween(before, messages)
    }
    LaunchedEffect(listState) {
        snapshotFlow { listState.canScrollBackward }.distinctUntilChanged().collect { if (!it) newBelow = 0 }
    }
    LaunchedEffect(newBelow) { onNewBelow(newBelow) }
    LaunchedEffect(listState) {
        snapshotFlow {
            val info = listState.layoutInfo
            pendingJump != null || (info.totalItemsCount > 0 && (info.visibleItemsInfo.maxOfOrNull { it.index } ?: 0) >= info.totalItemsCount - 8)
        }.distinctUntilChanged().collect { nearTop(it) }
    }
    DisposableEffect(Unit) { onDispose { nearTop(false) } }
    val fontSize = (14f * fontScale).sp
    LazyColumn(
        modifier = modifier.fillMaxSize()
            .then(if (TypingProbe.enabled) Modifier.onSizeChanged { TypingProbe.laidOut("ChatHistoryListSize") } else Modifier)
            .testTag("chat-history"),
        state = listState,
        reverseLayout = true,
        verticalArrangement = Arrangement.spacedBy(if (LocalReaderStyle.current) ReaderMessageSpacing else 10.dp),
        contentPadding = if (LocalReaderStyle.current) androidx.compose.foundation.layout.PaddingValues(top = ReaderFloatingInset + WindowInsets.statusBars.asPaddingValues().calculateTopPadding(), bottom = ReaderMessageSpacing + bottomPadding) else androidx.compose.foundation.layout.PaddingValues(bottom = bottomPadding),
    ) {
        if (showDots) item(key = "working") { WorkingDots() }
        if (showModels) item(key = "models") {
            ModelChoiceRow(modelChoices) { choice -> onModelPick?.invoke(choice) }
        }
        questions.asReversed().forEach { question ->
            item(key = "question:${question.callId}:${question.index}") {
                QuestionChoices(question, enabled = onQuestionChoice != null, error = questionError) { choices, other ->
                    onQuestionChoice?.invoke(question, choices, other) == true
                }
            }
        }
        itemsIndexed(presentation.messages.asReversed(), key = { _, message -> message.key }, contentType = { _, message -> message.role }) { index, message ->
            Column {
                if (message.key == firstUnreadKey) {
                    Text("New", color = MaterialTheme.colorScheme.primary, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
                }
                val previous = presentation.messages.getOrNull(presentation.messages.lastIndex - index - 1)
                if (LocalReaderStyle.current && previous != null && previous.role != message.role) Spacer(Modifier.height(10.dp))
                val messageIndex = presentation.messages.lastIndex - index
                HistoryBubble(if (message.role == "user") ChatMention.visible(message.text) else message.text, message.role, message.pending, fontScale, sunlight, replyGate, onReply, pillSkills,
                    mentionChats = mentionChats, onSessionLink = onSessionLink,
                    multibotMessage = message.multibot, remoteImageLoader = remoteImageLoader,
                    sessionTodos = multibotTodos.takeIf { message.key == presentation.messages.lastOrNull { it.multibot != null }?.key && it != message.multibot?.todos }.orEmpty(),
                    piLogin = piLogin?.takeIf { it.index == messageIndex }?.prompt,
                    messageId = message.requestId, sessionName = sessionName, onMarkUnread = { openHold = false; onMarkUnread(message.key) },
                    key = message.key, highlighted = highlightedKey == message.key,
                    onJump = { pendingJump = ReplyJump(message, it) },
                    reactions = presentation.badges[message.key].orEmpty(),
                    onReaction = if (agent == AgentKind.CLAUDE && message.role == "assistant" && onReaction != null) {
                        { emoji -> onReaction(message, emoji) }
                    } else null,
                    delivery = message.delivery?.takeIf { it in FAILURE_LABELS || it == PendingPrompts.WAITING_LABEL },
                    notSentDetail = message.notSentDetail?.takeIf { message.delivery == ChatHistory.NOT_SENT },
                    onCancel = if (message.role == "user" && (message.delivery == "Queued" || message.cancellable) && message.requestId.isNotEmpty() && onCancelPending != null) {
                        { onCancelPending(message) }
                    } else null,
                    findHits = hitsByMessage[messageIndex].orEmpty(),
                    activeHit = activeFind?.takeIf { it.message == messageIndex })
                if (onEditPending != null && QueuedEdit.shows(message)) {
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp).testTag("edit-waiting-${message.key}"), horizontalArrangement = Arrangement.End) {
                        KitSecondaryButton("Edit", { onEditPending(message) })
                    }
                }
                if (message.role == "user" && message.delivery == ChatHistory.NOT_SENT && (onSendAgain != null || onRemove != null)) {
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp).testTag("not-sent-${message.key}"), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                        if (onRemove != null) KitSecondaryButton("Remove", { onRemove(message) }, destructive = true)
                        if (onSendAgain != null) KitSecondaryButton("Send again", { if (!onSendAgain(message, false)) confirmResend = message })
                    }
                }
            }
        }
        if (presentation.messages.isEmpty() && !loadFailed) {
            item(key = "empty") {
                Text(if (loaded) "No messages yet" else "Loading conversation…", fontSize = fontSize,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(8.dp))
            }
        }
    }
}

@Composable
private fun HistoryBubble(
    text: String,
    role: String,
    pending: Boolean,
    fontScale: Float,
    sunlight: Boolean,
    gate: ReplySwipeGate,
    onReply: (String, Boolean) -> Unit,
    skills: List<NativeSkill> = emptyList(),
    mentionChats: List<MentionChat> = emptyList(),
    onSessionLink: ((String) -> Unit)? = null,
    remoteImageLoader: (suspend (String) -> java.io.File?)? = null,
    piLogin: PiLoginPrompt.Prompt? = null,
    messageId: String = "",
    sessionName: String = "",
    onMarkUnread: () -> Unit = {},
    key: String,
    highlighted: Boolean,
    onJump: (ReplyQuote.Reply) -> Unit,
    reactions: Set<ChatReactions.Emoji> = emptySet(),
    onReaction: ((ChatReactions.Emoji) -> Unit)? = null,
    onCancel: (() -> Unit)? = null,
    delivery: String? = null,
    notSentDetail: String? = null,
    findHits: List<ChatFind.Hit> = emptyList(),
    activeHit: ChatFind.Hit? = null,
    multibotMessage: MultibotMessage? = null,
    sessionTodos: List<MultibotTodoItem> = emptyList(),
) {
    val fontSize = chatFontSize((14f * fontScale).sp, fontScale)
    val isUser = role == "user"
    val note = remember(text, isUser, pending, key) { if (isUser && !pending && !MessageIdentity.unsaved(key)) SessionNote.parse(text) else null }
    val reply = remember(text, isUser, note) { if (isUser && note == null) ReplyQuote.parse(text) else null }
    val start = remember { BringIntoViewRequester() }
    val currentFind = activeHit
    val activeHere = currentFind != null && findHits.any { it.start == currentFind.start && it.end == currentFind.end }
    LaunchedEffect(highlighted) {
        if (highlighted) {
            withFrameNanos { }
            start.bringIntoView(Rect(0f, 0f, 1f, 1f))
        }
    }
    LaunchedEffect(activeHere, activeHit?.start, activeHit?.end) {
        if (activeHere) {
            withFrameNanos { }
            runCatching { start.bringIntoView(Rect(0f, 0f, 1f, 1f)) }
        }
    }
    Column(Modifier.testTag("chat-message-$key").bringIntoViewRequester(start).then(
        if (highlighted) Modifier.semantics { stateDescription = "Original message" } else Modifier,
    )) {
        if (note != null) {
            val origin = text.indexOf(note.body)
            SessionNoteChip(
                note,
                sessionName,
                sunlight,
                fontScale,
                key,
                findHits = if (origin >= 0) findHits else emptyList(),
                activeHit = activeHit,
                findOrigin = origin.coerceAtLeast(0),
            )
            return@Column
        }
        if (reply != null) ReplyReference(reply, sunlight, fontScale, Modifier.alpha(if (pending) 0.5f else 1f)) { onJump(reply) }
        ReplyableBubble(isUser = isUser, sunlight = sunlight, text = text,
            modifier = Modifier.alpha(if (pending && isUser) 0.5f else 1f),
            onReply = { onReply(it, isUser) }, gate = gate,
            messageId = messageId, sessionName = sessionName, onMarkUnread = onMarkUnread,
            highlighted = highlighted, reactions = reactions, onReaction = onReaction, onCancel = onCancel) {
            if (delivery == PendingPrompts.WAITING_LABEL) {
                KitMatchCount(delivery)
            } else if (delivery != null) {
                Text(delivery, fontFamily = chatFontFamily(), fontSize = if (LocalReaderStyle.current) ReaderMetaTextSize * fontScale else (fontSize.value - 3f).coerceAtLeast(8f).sp,
                    color = chatHintColor(sunlight))
                val detail = notSentDetail?.takeIf { delivery == ChatHistory.NOT_SENT }
                if (detail != null) {
                    Text(detail, fontFamily = chatFontFamily(), fontSize = if (LocalReaderStyle.current) ReaderMetaTextSize * fontScale else (fontSize.value - 3f).coerceAtLeast(8f).sp,
                        color = chatHintColor(sunlight), modifier = Modifier.padding(top = 2.dp))
                }
            }
            if (isUser) {
                val painted = reply?.body ?: text
                val paintedOrigin = if (painted == text) 0 else text.lastIndexOf(painted).let { if (it < 0) 0 else it }
                ChatLinkText(painted) { line, start ->
                    SkillMessageText(
                        text = line,
                        skills = skills,
                        color = chatTextColor(sunlight),
                        fontSize = fontSize,
                        lineHeight = chatLineHeight((fontSize.value * 1.5f).sp, fontScale),
                        sunlight = sunlight,
                        matchBase = paintedOrigin + start,
                        matchHits = findHits,
                        activeHit = activeHit,
                    )
                }
            } else {
                MarkdownText(
                    text = text,
                    fontSize = fontSize,
                    color = chatTextColor(sunlight),
                    linkColor = chatLinkColor(terminalBlue(sunlight)),
                    imagePreviews = true,
                    matchHits = findHits,
                    activeHit = activeHit,
                    mentionChats = mentionChats,
                    onSessionLink = onSessionLink,
                )
            }
            multibotMessage?.let { MultibotMessageBlocks(it, remoteImageLoader, sunlight) }
            MultibotTodos(sessionTodos)
        }
        if (piLogin != null) PiLoginPromptCard(piLogin)
    }
}

@Composable
private fun PiLoginPromptCard(prompt: PiLoginPrompt.Prompt) {
    val context = LocalContext.current
    Column(
        Modifier.fillMaxWidth().padding(top = 8.dp).testTag("pi-login").kitSurface(Kit.CardShape).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Sign in to Pi", style = Kit.BodyStrong, color = Kit.Text)
        Text(
            "Open the link to finish signing in. Your next reply uses that login.",
            style = Kit.Hint,
            color = Kit.TextMuted,
        )
        KitPrimaryButton("Open sign-in link", { openMarkdownUrl(context, prompt.link) }, Modifier.fillMaxWidth())
    }
}
