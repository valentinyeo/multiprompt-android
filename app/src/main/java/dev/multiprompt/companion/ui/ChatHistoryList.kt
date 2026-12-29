package dev.multiprompt.companion.ui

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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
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
import dev.multiprompt.companion.reader.MultibotMessageBlock
import dev.multiprompt.companion.reader.MultibotTodoItem
import dev.multiprompt.companion.reader.ChatHistoryMessage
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
import dev.multiprompt.companion.reader.ChatGalleryItem
import dev.multiprompt.companion.reader.ChatUploadedFiles
import dev.multiprompt.companion.reader.UploadedRemoteFile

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
    onRewind: ((ChatHistoryMessage) -> Unit)? = null,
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
    onSelectPromptOption: PromptOptionSender? = null,
    showToolCalls: Boolean = false,
    foldOldBackgroundUpdates: Boolean = false,
    uploadedFileLoader: (suspend (UploadedRemoteFile) -> java.io.File?)? = null,
) {
    if (TypingProbe.enabled) SideEffect { TypingProbe.composed("ChatHistoryView") }
    val historySource by connection.chatHistorySource.collectAsState()
    val history = historySource ?: connection.chatHistory(agent, workingDirectory)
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
    val queuedPrompts = state.history.multibotQueued
    SideEffect { connection.publishQueued(queuedPrompts) }
    val hostError by history.hostError.collectAsState()
    val hostRequest = state.replica?.host?.request
    val hostCards = hostRequest?.takeIf { it.id !in hostClosed }?.cards()?.filter { "${it.callId}#${it.index}" !in hostClosed }.orEmpty()
    val questions = if (hostRequest != null) hostCards else state.history.pendingQuestions
    var dismissedMessageError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(state.messageError) { if (state.messageError == null) dismissedMessageError = null }
    Column(modifier.fillMaxSize()) {
        if (connection.multibot && !connection.multibotWritable) Text("Shell chats open in the terminal", style = Kit.Hint, color = Kit.TextMuted, modifier = Modifier.padding(horizontal = Kit.SideChange))
        if (state.connectionError != null && state.loaded && state.retrying) {
            Text("Reconnecting…", style = Kit.Hint, color = Kit.TextMuted, modifier = Modifier.padding(horizontal = Kit.SideChange, vertical = 4.dp))
        } else state.connectionError?.let { error ->
            KitListGroup(Modifier.padding(horizontal = Kit.SideChange).padding(
                top = if (LocalReaderStyle.current) ReaderFloatingInset + WindowInsets.statusBars.asPaddingValues().calculateTopPadding() else Kit.SideChange,
            )) {
                KitAssistantBubble(error, Modifier.fillMaxWidth())
                KitSecondaryButton("Retry", { history.nudge() }, Modifier.fillMaxWidth())
            }
        }
        val visibleMessageError = state.messageError?.takeUnless { it == dismissedMessageError }
        visibleMessageError?.let { message ->
            DismissibleError(message = message, onDismiss = { dismissedMessageError = message })
        }
        ChatHistoryList(
            messages = messages,
            remoteImageLoader = remoteImageLoader,
            uploadedFileLoader = uploadedFileLoader,
            multibotTodos = state.history.multibotTodos,
            focusKey = focusKey,
            loaded = state.loaded,
            loadFailed = state.connectionError != null,
            hasOlder = if (connection.multibot) !state.loaded || (state.history.more && state.history.start > 0) else !state.loaded || state.history.start > 0 || state.history.more,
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
            onRewind = onRewind,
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
            working = reader.sending || reader.working || state.replica?.host?.running == true,
            onNearTop = history::nearTop,
            loadingOlder = state.loadingOlder,
            olderError = state.olderError,
            onLoadOlder = history::requestOlder,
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
            onSelectPromptOption = onSelectPromptOption,
            showToolCalls = showToolCalls,
            foldOldBackgroundUpdates = foldOldBackgroundUpdates,
        )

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
    onNearTop: (Boolean) -> Unit = {},
    listState: LazyListState = rememberLazyListState(),
    followRequest: Int = 0,
    onNewBelow: (Int) -> Unit = {},
    sessionName: String = "",
    unreadMessageKey: String? = null,
    onMarkUnread: (String) -> Unit = {},
    onRewind: ((ChatHistoryMessage) -> Unit)? = null,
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
    onSelectPromptOption: PromptOptionSender? = null,
    showToolCalls: Boolean = false,
    foldOldBackgroundUpdates: Boolean = false,
    uploadedFileLoader: (suspend (UploadedRemoteFile) -> java.io.File?)? = null,
    loadingOlder: Boolean = false,
    olderError: String? = null,
    onLoadOlder: (() -> Unit)? = null,
) {
    if (TypingProbe.enabled) SideEffect { TypingProbe.composed("ChatHistoryList") }
    val reactionAdds = remember(sessionName) { mutableStateMapOf<String, Set<ChatReactions.Emoji>>() }
    val reactionRemovals = remember(sessionName) { mutableStateMapOf<String, Set<ChatReactions.Emoji>>() }
    val localAdds = reactionAdds.toMap()
    val localRemovals = reactionRemovals.toMap()
    val serverBadges = remember(messages, collapsePendingReactions) {
        ChatReactions.present(messages, collapsePendingReactions).badges
    }
    val presentation = remember(messages, collapsePendingReactions, localAdds, localRemovals) {
        ChatReactions.present(messages, collapsePendingReactions, localAdds, localRemovals)
    }
    val react: ((ChatHistoryMessage, ChatReactions.Emoji) -> Unit)? = onReaction?.let { send ->
        { message, emoji ->
            val requestId = message.requestId
            val server = serverBadges[message.key].orEmpty() + if (requestId.isEmpty()) emptySet() else serverBadges[requestId].orEmpty()
            val (adds, removals) = ChatReactions.toggle(
                currentShown = presentation.badges[message.key].orEmpty(),
                serverHas = server,
                localAdds = localAdds[message.key].orEmpty(),
                localRemovals = localRemovals[message.key].orEmpty(),
                emoji = emoji,
            )
            if (adds.isEmpty()) reactionAdds.remove(message.key) else reactionAdds[message.key] = adds
            if (removals.isEmpty()) reactionRemovals.remove(message.key) else reactionRemovals[message.key] = removals
            send(message, emoji)
        }
    }
    LaunchedEffect(serverBadges) {
        reactionAdds.keys.toList().forEach { key ->
            val server = serverBadges[key].orEmpty()
            val kept = reactionAdds[key].orEmpty() - server
            if (kept.isEmpty()) reactionAdds.remove(key) else if (kept != reactionAdds[key].orEmpty()) reactionAdds[key] = kept
        }
        reactionRemovals.keys.toList().forEach { key ->
            val kept = reactionRemovals[key].orEmpty() intersect serverBadges[key].orEmpty()
            if (kept.isEmpty()) reactionRemovals.remove(key) else if (kept != reactionRemovals[key].orEmpty()) reactionRemovals[key] = kept
        }
    }
    val visible = remember(presentation.messages, showToolCalls) { MultibotToolVisibility.project(presentation.messages, showToolCalls) }
    val liveTools = remember(presentation.messages, showToolCalls) {
        if (showToolCalls) emptyList<MultibotMessageBlock.ToolUse>() else liveTurnTools(presentation.messages)
    }
    val livePrompt = remember(messages) { LatestPrompt.liveMultibotMessage(messages) }
    val pillSkills = remember(skills, agent) {
        if (agent == AgentKind.CLAUDE) NativeSkills.catalogue(skills) else skills
    }
    val findHits = remember(visible, findQuery) {
        if (findQuery.isBlank()) emptyList() else ChatFind.find(visible.map { ChatFind.display(it.role, it.text) }, findQuery)
    }
    val activeFind = findHits.getOrNull(if (findHits.isEmpty()) -1 else findIndex.coerceIn(0, findHits.lastIndex))
    val hitsByMessage = remember(findHits) { findHits.groupBy { it.message } }
    SideEffect { onFindCount(findHits.size) }
    val showDots = working || awaitingReply(presentation.messages, questions.size)
    val leading = ChatOpenAnchor.leading(questions.size, showDots)
    val piLogin = remember(visible) {
        PiLoginPrompt.current(visible)
    }
    val firstUnreadKey = remember(presentation.messages, visible, unreadMessageKey, unreadSinceEpochSeconds) {
        MultibotToolVisibility.visibleKey(presentation.messages, visible, ChatOpenAnchor.unreadKey(presentation.messages, unreadMessageKey, unreadSinceEpochSeconds))
    }
    var openHold by remember(listState) { mutableStateOf(unreadMessageKey != null || unreadSinceEpochSeconds != null) }
    val nearTop by rememberUpdatedState(onNearTop)
    var pendingJump by remember { mutableStateOf<ReplyJump?>(null) }
    var highlightedKey by remember { mutableStateOf<String?>(null) }
    var expandedFoldedUpdates by remember(sessionName) { mutableStateOf(emptySet<String>()) }
    val foldableUpdates = remember(messages, visible, findHits, piLogin, foldOldBackgroundUpdates) {
        if (!foldOldBackgroundUpdates) emptySet<String>() else foldableVisibleIds(
            messages,
            visible,
            (findHits.map { it.message } + listOfNotNull(piLogin?.index)).mapNotNull { visible.getOrNull(it)?.key }.toSet(),
        )
    }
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
    LaunchedEffect(pendingJump, visible, hasOlder, loaded, questions, showDots) {
        val request = pendingJump ?: return@LaunchedEffect
        val keys = visible.map { it.key }
        val before = visible.indexOfFirst { it.key == request.message.key }.takeIf { it >= 0 }
            ?: visible.indexOfLast { it.role == request.message.role && MessageIdentity.same(it.identityText, request.message.identityText) }
        val source = ReplyQuote.sourceIndex(visible, before, request.message.multibot?.quotedMessageId, request.reply.quoted)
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
        highlightedKey?.takeIf { it in foldableUpdates }?.let { expandedFoldedUpdates = expandedFoldedUpdates + it }
        if (highlightedKey != null) {
            delay(2_000)
            highlightedKey = null
        }
    }
    val atBottom = !listState.canScrollBackward && pendingJump == null
    val anchorPosition = ChatOpenAnchor.listIndex(visible, firstUnreadKey, leading)
    val holdingForUnread = openHold && anchorPosition != null
    val newest = messages.lastOrNull()
    LaunchedEffect(newest?.key, newest?.text, newest?.pending, questions) {
        if (atBottom && !holdingForUnread && findQuery.isBlank()) listState.scrollToItem(0)
    }
    LaunchedEffect(activeFind?.message, activeFind?.start, activeFind?.end, leading) {
        val hit = activeFind ?: return@LaunchedEffect
        if (findQuery.isBlank()) return@LaunchedEffect
        openHold = false
        val listIndex = leading + (visible.lastIndex - hit.message)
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
    LaunchedEffect(visible) {
        val before = previousMessages
        previousMessages = visible
        if (scrolledUp && before != null) newBelow += newRepliesBetween(before, visible)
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
    var openGalleryKey by remember { mutableStateOf<String?>(null) }
    var fallbackGalleryItem by remember { mutableStateOf<ChatGalleryItem?>(null) }
    val openGallery: (ChatGalleryItem) -> Unit = remember {
        { item ->
            openGalleryKey = ChatUploadedFiles.galleryIdentity(item)
            fallbackGalleryItem = item
        }
    }
    openGalleryKey?.let { galleryKey ->
        val galleryItems = remember(visible) {
            ChatUploadedFiles.collectChatGalleryItems(visible) { message ->
                MarkdownParser.parseInline(message.text).filterNot { it.code }.mapNotNull { it.url }
            }
        }
        val found = galleryItems.indexOfFirst { ChatUploadedFiles.galleryIdentity(it) == galleryKey }
        ChatGalleryDialog(
            items = if (found >= 0) galleryItems else listOfNotNull(fallbackGalleryItem),
            initialIndex = found.coerceAtLeast(0),
            remoteImageLoader = remoteImageLoader,
            uploadedFileLoader = uploadedFileLoader,
            onDismiss = {
                openGalleryKey = null
                fallbackGalleryItem = null
            },
            onCurrentChange = { openGalleryKey = ChatUploadedFiles.galleryIdentity(it) },
        )
    }
    val fontSize = (14f * fontScale).sp
    val showLoadOlder = loaded && hasOlder && (onLoadOlder != null || loadingOlder || olderError != null)
    CompositionLocalProvider(LocalChatGalleryOpener provides openGallery) {
    LazyColumn(
        modifier = modifier.fillMaxSize()
            .then(if (TypingProbe.enabled) Modifier.onSizeChanged { TypingProbe.laidOut("ChatHistoryListSize") } else Modifier)
            .testTag("chat-history"),
        state = listState,
        reverseLayout = true,
        verticalArrangement = Arrangement.spacedBy(if (LocalReaderStyle.current) ReaderMessageSpacing else 10.dp),
        contentPadding = if (LocalReaderStyle.current) androidx.compose.foundation.layout.PaddingValues(top = ReaderFloatingInset + WindowInsets.statusBars.asPaddingValues().calculateTopPadding(), bottom = ReaderMessageSpacing + bottomPadding) else androidx.compose.foundation.layout.PaddingValues(bottom = bottomPadding),
    ) {
        if (showDots) item(key = "working") {
            if (liveTools.isEmpty()) {
                WorkingDots()
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    MultibotLiveActivity(liveTools, sunlight)
                    WorkingDots()
                }
            }
        }
        questions.asReversed().forEach { question ->
            item(key = "question:${question.callId}:${question.index}") {
                QuestionChoices(question, enabled = onQuestionChoice != null, error = questionError) { choices, other ->
                    onQuestionChoice?.invoke(question, choices, other) == true
                }
            }
        }
        itemsIndexed(visible.asReversed(), key = { _, message -> message.key }, contentType = { _, message -> message.role }) { index, message ->
            Column {
                if (message.key == firstUnreadKey) {
                    Text("New", color = MaterialTheme.colorScheme.primary, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
                }
                val previous = visible.getOrNull(visible.lastIndex - index - 1)
                if (LocalReaderStyle.current && previous != null && previous.role != message.role) Spacer(Modifier.height(10.dp))
                val messageIndex = visible.lastIndex - index
                val rewindable = onRewind
                val uploadedFiles = remember(message.key, message.text, message.multibot) { ChatUploadedFiles.messageUploadedFiles(message) }
                val foldable = message.key in foldableUpdates
                val opened = message.key in expandedFoldedUpdates || message.key == highlightedKey || message.key == focusKey
                if (foldable && !opened) {
                    FoldedUpdateRow(messageProse(message).orEmpty(), message.key, sunlight) { expandedFoldedUpdates = expandedFoldedUpdates + message.key }
                } else {
                    if (foldable && message.key != focusKey) {
                        CollapseUpdateControl(message.key) {
                            if (highlightedKey == message.key) highlightedKey = null
                            expandedFoldedUpdates = expandedFoldedUpdates - message.key
                        }
                    }
                    HistoryBubble(if (message.role == "user") ChatMention.visible(message.text) else message.text, message.role, message.pending, fontScale, sunlight, replyGate, onReply, pillSkills,
                        mentionChats = mentionChats, onSessionLink = onSessionLink,
                        multibotMessage = message.multibot, remoteImageLoader = remoteImageLoader,
                        uploadedFiles = uploadedFiles, uploadedFileLoader = uploadedFileLoader, onOpenGallery = openGallery,
                        onSelectPromptOption = onSelectPromptOption.takeIf { message.multibot == livePrompt },
                        sessionTodos = multibotTodos.takeIf { message.key == visible.lastOrNull { it.multibot != null }?.key && it != message.multibot?.todos }.orEmpty(),
                        showToolCalls = showToolCalls,
                        piLogin = piLogin?.takeIf { it.index == messageIndex }?.prompt,
                        messageId = message.requestId, sessionName = sessionName, onMarkUnread = { openHold = false; onMarkUnread(message.key) },
                        key = message.key, highlighted = highlightedKey == message.key,
                        onJump = { pendingJump = ReplyJump(message, it) },
                        reactions = presentation.badges[message.key].orEmpty(),
                        onReaction = if (react != null && !message.pending && message.text.isNotBlank() && message.delivery != ChatHistory.NOT_SENT) {
                            { emoji -> react(message, emoji) }
                        } else null,
                        delivery = message.delivery?.takeIf { it in FAILURE_LABELS || it == PendingPrompts.WAITING_LABEL },
                        notSentDetail = message.notSentDetail?.takeIf { message.delivery == ChatHistory.NOT_SENT },
                        onCancel = if (message.role == "user" && (message.delivery == "Queued" || message.cancellable) && message.requestId.isNotEmpty() && onCancelPending != null) {
                            { onCancelPending(message) }
                        } else null,
                        onRewind = if (rewindable != null && message.role == "user" && !message.pending && message.multibot != null && message.requestId.isNotBlank() && message.delivery == null) {
                            { rewindable(message) }
                        } else null,
                        findHits = hitsByMessage[messageIndex].orEmpty(),
                        activeHit = activeFind?.takeIf { it.message == messageIndex },
                        postedAtMs = MessageTimestamp.resolveEpochMs(message.multibot?.timestampMs, message.timestamp))
                }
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
        if (showLoadOlder) {
            item(key = if (visible.isEmpty()) "load-older-empty" else "load-older-history") {
                Column(
                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (loadingOlder) {
                        Text("Loading earlier messages…", style = Kit.Hint, color = Kit.TextMuted, modifier = Modifier.testTag("chat-loading-older"))
                    } else {
                        olderError?.let { Text(it, style = Kit.Hint, color = Kit.TextMuted) }
                        KitSecondaryButton(
                            if (olderError != null) "Retry loading earlier" else "Load earlier messages",
                            onClick = { onLoadOlder?.invoke() },
                            modifier = Modifier.testTag("chat-load-older"),
                        )
                    }
                }
            }
        } else if (visible.isEmpty() && !loadFailed) {
            item(key = "empty") {
                Text(if (loaded) "No messages yet" else "Loading conversation…", fontSize = fontSize,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(8.dp))
            }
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
    onRewind: (() -> Unit)? = null,
    delivery: String? = null,
    notSentDetail: String? = null,
    findHits: List<ChatFind.Hit> = emptyList(),
    activeHit: ChatFind.Hit? = null,
    multibotMessage: MultibotMessage? = null,
    sessionTodos: List<MultibotTodoItem> = emptyList(),
    onSelectPromptOption: PromptOptionSender? = null,
    showToolCalls: Boolean = false,
    postedAtMs: Long? = null,
    uploadedFiles: List<UploadedRemoteFile> = emptyList(),
    uploadedFileLoader: (suspend (UploadedRemoteFile) -> java.io.File?)? = null,
    onOpenGallery: (ChatGalleryItem) -> Unit = {},
) {
    val fontSize = chatFontSize((14f * fontScale).sp, fontScale)
    val isUser = role == "user"
    val note = remember(text, isUser, pending, key) { if (isUser && !pending && !MessageIdentity.unsaved(key)) SessionNote.parse(text) else null }
    val reply = remember(text, isUser, note) { if (isUser && note == null) ReplyQuote.parse(text) else null }
    val incoming = remember(text, isUser, pending, note) { if (isUser && !pending && note == null) classifyIncoming(text) else null }
    val blocksMessage = remember(multibotMessage, uploadedFiles) {
        multibotMessage?.let { ChatUploadedFiles.withoutUploadedImages(it, uploadedFiles) }
    }
    val uploadTokens = remember(uploadedFiles) { uploadedFiles.map { it.rawPath } }
    val prose = remember(text, reply, isUser, uploadTokens) {
        val source = if (isUser) reply?.body ?: MessageIdentity.restoreCollapsedSlashQuote(text) else text
        if (uploadTokens.isEmpty()) source else ChatUploadedFiles.stripRenderedAttachmentTokens(source, uploadTokens)
    }
    val proseStripped = uploadTokens.isNotEmpty() && prose != (if (isUser) reply?.body ?: MessageIdentity.restoreCollapsedSlashQuote(text) else text)
    val proseHits = if (proseStripped) emptyList() else findHits
    val proseActive = if (proseStripped) null else activeHit
    val showsProse = prose.isNotBlank() || uploadedFiles.isEmpty()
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
        if (incoming != null) {
            IncomingMessageRow(incoming, key, sunlight, revealed = activeHere)
            return@Column
        }
        ReplyableBubble(isUser = isUser, sunlight = sunlight, text = text,
            modifier = Modifier.alpha(if (pending && isUser) 0.5f else 1f),
            onReply = { onReply(it, isUser) }, gate = gate,
            messageId = messageId, sessionName = sessionName, onMarkUnread = onMarkUnread,
            highlighted = highlighted, reactions = reactions, onReaction = onReaction, onCancel = onCancel, onRewind = onRewind,
            compact = MultibotRowContent.isToolOnly(multibotMessage, text, delivery), postedAtMs = postedAtMs) {
            if (reply != null) ReplyReference(reply, sunlight, fontScale) { onJump(reply) }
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
            if (isUser && showsProse) {
                val painted = prose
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
                        matchHits = proseHits,
                        activeHit = proseActive,
                        mentionChats = mentionChats,
                        onSessionLink = onSessionLink,
                    )
                }
            } else if (!isUser && showsProse) {
                MarkdownText(
                    text = prose,
                    fontSize = fontSize,
                    color = chatTextColor(sunlight),
                    linkColor = chatLinkColor(sunlight),
                    imagePreviews = true,
                    matchHits = proseHits,
                    activeHit = proseActive,
                    mentionChats = mentionChats,
                    onSessionLink = onSessionLink,
                    skills = skills,
                )
            }
            if (uploadedFiles.isNotEmpty()) {
                ChatUploadedFileCards(
                    uploadedFiles,
                    uploadedFileLoader,
                    sunlight,
                    onOpenItem = onOpenGallery,
                    modifier = if (prose.isNotBlank()) Modifier.padding(top = 8.dp) else Modifier,
                )
            }
            blocksMessage?.takeIf { MultibotRowContent.showsContent(it, showToolCalls) }?.let { MultibotMessageBlocks(it, remoteImageLoader, sunlight, onSelectPromptOption, showToolCalls = showToolCalls, clusterTools = true, belowProse = text.isNotBlank(), onOpenGallery = onOpenGallery) }
            MultibotTodos(
                sessionTodos,
                key,
                if (text.isNotBlank() || multibotMessage?.let { MultibotRowContent.showsContent(it, showToolCalls) } == true) {
                    Modifier.padding(top = ToolClusterProseGap)
                } else Modifier,
            )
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
