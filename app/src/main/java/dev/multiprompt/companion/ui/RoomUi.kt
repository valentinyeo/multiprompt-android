package dev.multiprompt.companion.ui

import dev.multiprompt.companion.reader.MentionChat
import dev.multiprompt.companion.room.roomShowsMentions
import dev.multiprompt.companion.skills.NativeSkills
import dev.multiprompt.companion.dictation.DeepgramDictation
import dev.multiprompt.companion.dictation.DictationState
import dev.multiprompt.companion.dictation.DictationStatus
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.compose.material3.minimumInteractiveComponentSize
import kotlinx.coroutines.flow.MutableStateFlow

internal data class RoomMember(val id: String, val alias: String, val name: String, val color: Int)

internal data class RoomSummary(
    val id: String,
    val name: String,
    val members: List<RoomMember>,
    val updatedAtMs: Long = 0L,
    val lastPreview: String? = null,
)

internal data class RoomLine(val seq: Long, val author: RoomMember?, val text: String)

internal fun roomSummary(entry: dev.multiprompt.companion.room.RoomEntry): RoomSummary = RoomSummary(
    id = entry.id,
    name = entry.name,
    members = entry.members.mapIndexed { index, member ->
        RoomMember(member.id, member.alias, member.displayName, index.mod(BOT_COLORS))
    },
    updatedAtMs = entry.updatedAtMs,
    lastPreview = entry.lastPreview,
)

internal fun roomLines(events: List<dev.multiprompt.companion.room.RoomEvent>, members: List<RoomMember>): List<RoomLine> {
    val shown = events.filter { it.text.isNotBlank() }.distinctBy { it.id ?: "seq:${it.seq}" }.sortedBy { it.seq }
    val ids = shown.mapNotNull { it.id }.toSet()
    val replies = shown.filter { it.type == "agent_reply" && it.parentEventId in ids }.groupBy { it.parentEventId }
    fun line(event: dev.multiprompt.companion.room.RoomEvent): RoomLine {
        val author = event.memberId?.let { id -> members.firstOrNull { it.id == id } }
        val known = author ?: RoomMember(
            event.memberId.orEmpty(),
            event.senderName.orEmpty(),
            event.senderName?.takeIf { it.isNotBlank() } ?: "Agent",
            0,
        )
        return RoomLine(event.seq, if (event.type == "agent_reply") known else null, event.text)
    }
    return shown.filterNot { it.type == "agent_reply" && it.parentEventId in ids }.flatMap { event ->
        listOf(line(event)) + replies[event.id].orEmpty().map(::line)
    }
}

internal fun roomMentionChats(members: List<RoomMember>): List<MentionChat> = members.flatMap { member ->
    listOfNotNull(
        MentionChat(name = member.name, session = member.id, workspaceColor = member.color),
        member.alias.takeIf { it.isNotBlank() && it != member.name }?.let { MentionChat(name = it, session = member.id, workspaceColor = member.color) },
    )
}.distinctBy { it.name }

internal fun roomDraftWithMention(draft: String, alias: String): String {
    val mention = "@$alias "
    return when {
        roomShowsMentions(draft) -> draft.replace(Regex("@[A-Za-z0-9_-]*$"), mention)
        draft.isEmpty() || draft.last().isWhitespace() -> draft + mention
        else -> "$draft $mention"
    }
}

internal fun roomSendError(code: String?): String = when (code) {
    "agents_offline", "unsupported_remote_capability", "runtime_unavailable" ->
        "Agents are offline on this computer. Your message was not sent."
    "revision_conflict" -> "The room changed. Send again."
    else -> "Could not send to the room"
}

internal fun parseRooms(json: String?): List<RoomSummary> {
    if (json.isNullOrBlank()) return emptyList()
    return runCatching {
        val array = org.json.JSONArray(json)
        (0 until array.length()).mapNotNull { index ->
            val room = array.optJSONObject(index) ?: return@mapNotNull null
            val id = room.optString("id").takeIf(String::isNotBlank) ?: return@mapNotNull null
            val name = room.optString("name").takeIf(String::isNotBlank) ?: id
            val members = room.optJSONArray("members")?.let { list ->
                (0 until list.length()).mapNotNull { position ->
                    val member = list.optJSONObject(position) ?: return@mapNotNull null
                    val value = member.optString("name").takeIf(String::isNotBlank) ?: return@mapNotNull null
                    RoomMember(member.optString("id"), member.optString("alias", value), value, member.optInt("color", 0).mod(BOT_COLORS))
                }
            }.orEmpty()
            RoomSummary(id, name, members)
        }
    }.getOrDefault(emptyList())
}

@Composable
internal fun RoomRow(room: RoomSummary, onClick: () -> Unit) {
    val nowSeconds = System.currentTimeMillis() / 1000
    val activityLabel = if (room.updatedAtMs > 0) sessionActivityLabel(room.updatedAtMs / 1000, nowSeconds) else ""
    val subtitle = room.lastPreview?.takeIf { it.isNotBlank() }
        ?: room.members.joinToString(", ") { it.name }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick)
            .semantics { contentDescription = "Room row ${room.name}" }
            .heightIn(min = 48.dp)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.height(20.dp), contentAlignment = Alignment.Center) {
            Icon(
                Icons.Outlined.Forum,
                null,
                Modifier.size(16.dp).semantics { contentDescription = "Room icon ${room.name}" },
                tint = Kit.TextMuted,
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    room.name,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyLarge,
                    fontSize = 15.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Kit.Text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (activityLabel.isNotEmpty()) {
                    Text(
                        activityLabel,
                        modifier = Modifier.testTag("Room activity"),
                        color = Kit.TextMuted,
                        fontSize = 13.sp,
                        lineHeight = 16.sp,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            Text(
                subtitle,
                modifier = Modifier.fillMaxWidth().testTag("Room preview"),
                fontSize = 13.sp,
                lineHeight = 18.sp,
                color = Kit.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun RoomScreen(
    room: RoomSummary,
    lines: List<RoomLine>,
    loading: Boolean,
    exhausted: Boolean,
    error: String?,
    onLoadOlder: () -> Unit,
    onSend: (String) -> Unit = {},
    sending: Boolean = false,
    sent: Int = 0,
    onEdit: (() -> Unit)? = null,
    palette: PaletteActions? = null,
    onRefresh: () -> Unit = {},
    onBack: () -> Unit,
    dictation: DeepgramDictation? = null,
    onRequireDictationKey: () -> Unit = {},
    fontScale: Float = 1f,
    extraMentionChats: List<MentionChat> = emptyList(),
    onSessionLink: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val sessionKey = "room:${room.id}"
    var draft by remember { mutableStateOf(TextFieldValue("")) }
    androidx.compose.runtime.LaunchedEffect(sent) { if (sent > 0) draft = TextFieldValue("") }
    val sharedDictationState by (dictation?.state?.collectAsState() ?: remember { mutableStateOf(DictationState()) })
    val dictationState = sharedDictationState.takeIf { it.sessionKey == sessionKey }
        ?: DictationState(configured = sharedDictationState.configured)
    var dictationBefore by remember { mutableStateOf(DictationDraft.captured("")) }
    var microphoneError by remember { mutableStateOf<String?>(null) }
    var dismissedError by remember { mutableStateOf<String?>(null) }
    val dictationActive = dictationState.status.active
    val microphonePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            microphoneError = null
            dictation?.start(sessionKey)
        } else {
            microphoneError = "Microphone permission is required for voice input"
        }
    }
    val startDictation = {
        val mic = dictation
        if (mic == null) {
            onRequireDictationKey()
        } else {
            dictationBefore = DictationDraft.captured(draft.text)
            microphoneError = null
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
            ) {
                mic.start(sessionKey)
            } else {
                microphonePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }
    androidx.compose.runtime.LaunchedEffect(dictationState.transcript, dictationState.status) {
        val live = dictation?.state?.value?.takeIf { it.sessionKey == sessionKey }?.status ?: DictationStatus.IDLE
        val next = DictationDraft.spokenPrompt(dictationBefore, dictationState.transcript, live, canceled = false)
            ?: return@LaunchedEffect
        draft = TextFieldValue(next, TextRange(next.length))
    }
    DisposableEffect(dictation) {
        onDispose { if (dictation?.state?.value?.sessionKey == sessionKey) dictation.discard() }
    }
    val mentionsOpen = roomShowsMentions(draft.text)
    fun mention(alias: String) {
        val text = roomDraftWithMention(draft.text, alias)
        draft = TextFieldValue(text, TextRange(text.length))
    }
    val mentionChats = remember(room.members, extraMentionChats) {
        (extraMentionChats + roomMentionChats(room.members)).distinctBy { it.name }
    }
    val idleLevel = remember { MutableStateFlow(0f) }
    val dictationLevel = dictation?.level ?: idleLevel
    val sendEnabled = draft.text.isNotBlank() && !sending
    val submit: () -> Unit = {
        val text = draft.text.trim()
        if (palette != null && NativeSkills.isUsageLimitsCommand(text)) {
            draft = TextFieldValue("")
            palette.usageLimits()
        } else if (text.isNotEmpty() && !sending) {
            onSend(text)
        }
    }
    androidx.activity.compose.BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            KitRoundButton(onClick = onBack, icon = Icons.AutoMirrored.Filled.ArrowBack, description = "Back", modifier = Modifier.minimumInteractiveComponentSize())
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(room.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    room.members.joinToString(", ") { it.name },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            var paletteOpen by remember { mutableStateOf(false) }
            val paletteStore = rememberCommandPaletteStore()
            val paletteActions = palette ?: PaletteActions(
                newSession = {},
                newWorkspace = {},
                openSettings = {},
                voiceSettings = {},
                setTheme = {},
                selectBucket = {},
                unreadOnly = false,
                toggleUnreadOnly = {},
                refresh = onRefresh,
                aiUsage = {},
                releaseNotes = {},
                account = PaletteAccount(false, {}, {}),
                theme = AppTheme.SYSTEM,
            )
            Box {
                KitRoundButton(onClick = { paletteOpen = true }, icon = Icons.Default.MoreVert, description = "Room actions", modifier = Modifier.minimumInteractiveComponentSize())
                if (paletteOpen) {
                    CommandPaletteSheet(
                        commands = roomPaletteCommands(paletteActions, onEdit),
                        context = PaletteContext.ROOM,
                        store = paletteStore,
                        onDismiss = { paletteOpen = false },
                    )
                }
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .testTag("room-member-strip")
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            room.members.forEach { member ->
                Text(
                    "@${member.name}",
                    Modifier
                        .background(botColor(member.color).copy(alpha = 0.16f), androidx.compose.foundation.shape.CircleShape)
                        .clickable(onClickLabel = "Mention ${member.name}") { mention(member.alias) }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = botColor(member.color),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        val listState = androidx.compose.foundation.lazy.rememberLazyListState()
        var pinnedToBottom by remember(room.id) { mutableStateOf(false) }
        Box(Modifier.weight(1f).fillMaxWidth().testTag("room-thread")) {
            if (lines.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                    Text(
                        if (loading) "Loading messages…" else "No messages yet",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                androidx.compose.runtime.LaunchedEffect(room.id, lines.lastOrNull()?.seq, sent) {
                    if (lines.isEmpty()) return@LaunchedEffect
                    val target = (if (!exhausted) 1 else 0) + lines.lastIndex
                    val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                    if (!pinnedToBottom || sent > 0 || lastVisible >= target - 2) {
                        listState.scrollToItem(target)
                        pinnedToBottom = true
                    }
                }
                androidx.compose.foundation.lazy.LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    state = listState,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (!exhausted) {
                        item {
                            KitSecondaryButton(
                                if (loading) "Loading…" else "Load older",
                                onClick = onLoadOlder,
                                enabled = !loading,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    items(lines, key = { it.seq }) { line ->
                        RoomLineRow(line, mentionChats, fontScale, onSessionLink)
                    }
                }
            }
            if (mentionsOpen) {
                Row(
                    Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .testTag("room-mention-picker")
                        .background(MaterialTheme.colorScheme.surface)
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    room.members.forEach { member ->
                        Text(
                            "@${member.alias}",
                            Modifier
                                .background(botColor(member.color).copy(alpha = 0.16f), androidx.compose.foundation.shape.CircleShape)
                                .clickable { mention(member.alias) }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = botColor(member.color),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
        val composerText = MaterialTheme.typography.bodyLarge.copy(
            color = MaterialTheme.colorScheme.onSurface,
            fontFamily = chatFontFamily(),
        )
        val shownError = listOfNotNull(microphoneError, dictationState.error, error)
            .firstOrNull { it != dismissedError }
        androidx.compose.runtime.LaunchedEffect(microphoneError, dictationState.error, error) {
            if (listOfNotNull(microphoneError, dictationState.error, error).isEmpty()) dismissedError = null
        }
        if (shownError != null) {
            Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                DismissibleError(message = shownError, onDismiss = { dismissedError = shownError })
            }
        }
        KitComposerPill(
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp).testTag("composer-pill"),
            fill = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            BasicTextField(
                value = draft,
                onValueChange = { draft = it },
                modifier = Modifier.weight(1f).heightIn(min = Kit.ControlInnerSize)
                    .semantics { contentDescription = "Message ${room.name}" },
                textStyle = composerText,
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                minLines = 1,
                maxLines = ReaderComposerMaxLines,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { submit() }),
                decorationBox = { inner ->
                    Box(Modifier.fillMaxWidth().heightIn(min = Kit.ControlInnerSize).padding(vertical = Kit.ControlTextInset)) {
                        if (draft.text.isEmpty()) {
                            Text(
                                "Message ${room.name}",
                                style = composerText,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        inner()
                    }
                },
            )
            if (dictationState.status in listOf(DictationStatus.CONNECTING, DictationStatus.FINISHING)) {
                CircularProgressIndicator(Modifier.size(Kit.ControlInnerSize), strokeWidth = 2.dp)
            } else if (dictationActive) {
                DictationPill(
                    level = dictationLevel,
                    enabled = !sending,
                    onStop = { dictation?.stop() },
                )
            } else {
                KitInnerButton(
                    onClick = startDictation,
                    enabled = !sending,
                    icon = Icons.Default.Mic,
                    description = "Start dictation",
                    fill = Color.Transparent,
                    outlined = false,
                    tint = Kit.TextMuted,
                )
            }
            KitInnerControl(
                modifier = Modifier.semantics { contentDescription = "Send" }.testTag("room-send-button"),
                fill = if (sendEnabled) Kit.Text else Kit.SurfaceRaised,
                outlined = false,
                enabled = sendEnabled,
                onClick = submit,
            ) {
                if (sending) {
                    CircularProgressIndicator(Modifier.size(Kit.ControlIconSize), strokeWidth = 2.dp, color = Kit.Page)
                } else {
                    Icon(
                        Icons.Default.ArrowUpward,
                        null,
                        Modifier.size(Kit.ControlIconSize),
                        tint = if (sendEnabled) Kit.Page else Kit.TextMuted,
                    )
                }
            }
        }
    }
}

@Composable
private fun RoomLineRow(
    line: RoomLine,
    mentionChats: List<MentionChat>,
    fontScale: Float,
    onSessionLink: ((String) -> Unit)?,
) {
    val mine = line.author == null
    val sunlight = LocalSunlight.current
    val fontSize = chatFontSize((14f * fontScale).sp, fontScale)
    val textColor = chatTextColor(sunlight)
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
    ) {
        if (mine) {
            Box(
                Modifier
                    .widthIn(max = 300.dp)
                    .background(ReaderUserCard, ReaderBubbleShape)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                MarkdownText(
                    text = line.text,
                    fontSize = fontSize,
                    color = textColor,
                    linkColor = chatLinkColor(sunlight),
                    mentionChats = mentionChats,
                    onSessionLink = onSessionLink,
                    fillWidth = false,
                )
            }
        } else {
            line.author?.let { author ->
                Text(
                    author.name,
                    modifier = if (onSessionLink != null && author.id.isNotBlank()) {
                        Modifier.clickable(onClickLabel = "Open ${author.name}") { onSessionLink(author.id) }
                    } else Modifier,
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = chatFontFamily(),
                    color = botColor(author.color),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box(Modifier.fillMaxWidth().padding(top = 2.dp)) {
                MarkdownText(
                    text = line.text,
                    fontSize = fontSize,
                    color = textColor,
                    linkColor = chatLinkColor(sunlight),
                    mentionChats = mentionChats,
                    onSessionLink = onSessionLink,
                    fillWidth = true,
                )
            }
        }
    }
}
