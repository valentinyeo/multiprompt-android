package dev.multiprompt.companion.ui

import dev.multiprompt.companion.reader.MentionChat
import dev.multiprompt.companion.room.roomShowsMentions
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.material3.minimumInteractiveComponentSize

internal data class RoomMember(val id: String, val alias: String, val name: String, val color: Int)

internal data class RoomSummary(val id: String, val name: String, val members: List<RoomMember>)

internal data class RoomLine(val seq: Long, val author: RoomMember?, val text: String)

internal fun roomSummary(entry: dev.multiprompt.companion.room.RoomEntry): RoomSummary = RoomSummary(
    entry.id,
    entry.name,
    entry.members.mapIndexed { index, member -> RoomMember(member.id, member.alias, member.displayName, index.mod(BOT_COLORS)) },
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
    Row(
        Modifier.fillMaxWidth().heightIn(min = 68.dp).clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                room.name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                room.members.joinToString(", ") { it.name },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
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
) {
    var draft by remember { mutableStateOf(TextFieldValue("")) }
    androidx.compose.runtime.LaunchedEffect(sent) { if (sent > 0) draft = TextFieldValue("") }
    val mentionsOpen = roomShowsMentions(draft.text)
    fun mention(alias: String) {
        val text = roomDraftWithMention(draft.text, alias)
        draft = TextFieldValue(text, TextRange(text.length))
    }
    val mentionChats = remember(room.members) { roomMentionChats(room.members) }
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
                        RoomLineRow(line, mentionChats)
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
        error?.let { message ->
            Text(
                message,
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            androidx.compose.material3.OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Message ${room.name}") },
                maxLines = 4,
            )
            KitSecondaryButton(
                if (sending) "Sending…" else "Send",
                onClick = {
                    val text = draft.text.trim()
                    if (text.isNotEmpty() && !sending) onSend(text)
                },
                enabled = draft.text.isNotBlank() && !sending,
            )
        }
    }
}

@Composable
private fun RoomLineRow(line: RoomLine, mentionChats: List<MentionChat>) {
    val mine = line.author == null
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
    ) {
        line.author?.let { author ->
            Text(
                author.name,
                style = MaterialTheme.typography.labelMedium,
                color = botColor(author.color),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            Modifier
                .widthIn(max = 300.dp)
                .background(
                    if (mine) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
                    androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                )
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            MarkdownText(
                text = line.text,
                fontSize = MaterialTheme.typography.bodyMedium.fontSize,
                color = if (mine) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
                linkColor = chatLinkColor(LocalSunlight.current),
                mentionChats = mentionChats,
                fillWidth = false,
            )
        }
    }
}
