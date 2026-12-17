package dev.multiprompt.companion.ui

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.FormatQuote
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MarkChatUnread
import androidx.compose.material.icons.filled.Reply
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Tag
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import dev.multiprompt.companion.BuildConfig
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.multiprompt.companion.reader.ChatReactions
import kotlin.math.abs

internal class ReplySwipeGate {
    var owner: Any? = null
    fun suppressRight(): Boolean = owner != null
}

internal val ReplySelectable = SemanticsPropertyKey<Boolean>("ReplySelectable")
internal var SemanticsPropertyReceiver.replySelectable by ReplySelectable

@Composable
internal fun ReplyableBubble(
    isUser: Boolean,
    sunlight: Boolean,
    text: String,
    onReply: (String) -> Unit,
    gate: ReplySwipeGate,
    modifier: Modifier = Modifier,
    messageId: String = "",
    sessionName: String = "",
    onMarkUnread: () -> Unit = {},
    highlighted: Boolean = false,
    reactions: Set<ChatReactions.Emoji> = emptySet(),
    onReaction: ((ChatReactions.Emoji) -> Unit)? = null,
    onRewind: (() -> Unit)? = null,
    onCancel: (() -> Unit)? = null,
    compact: Boolean = false,
    postedAtMs: Long? = null,
    content: @Composable (selectable: Boolean) -> Unit,
) {
    var selectable by remember { mutableStateOf(false) }
    var menuExpanded by remember { mutableStateOf(false) }
    var dragX by remember { mutableFloatStateOf(0f) }
    val owner = remember { Any() }
    val currentReply by rememberUpdatedState { onReply(text) }
    val currentReaction by rememberUpdatedState(onReaction)
    val view = LocalView.current
    val clipboard = LocalClipboardManager.current
    val firstLink = remember(text) { MessageLinks.first(text) }
    val context = LocalContext.current
    val confirm: (String) -> Unit = { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
    DisposableEffect(gate, owner) {
        onDispose { if (gate.owner === owner) gate.owner = null }
    }
    val gestures = Modifier.pointerInput(gate, owner) {
        val threshold = 72.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Main)
            gate.owner = owner
            var totalX = 0f
            var totalY = 0f
            var claimed = false
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Main)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) {
                        if (claimed && !change.isConsumed && totalX > threshold) currentReply()
                        break
                    }
                    if (change.isConsumed || event.changes.count { it.pressed } > 1) break
                    val delta = change.position - change.previousPosition
                    totalX += delta.x
                    totalY += delta.y
                    if (!claimed && abs(totalY) > viewConfiguration.touchSlop && abs(totalY) >= abs(totalX)) break
                    if (!claimed && totalX > viewConfiguration.touchSlop && totalX > abs(totalY) * 2) {
                        claimed = true
                    }
                    if (claimed) {
                        dragX = (totalX * 0.25f).coerceIn(0f, 48.dp.toPx())
                        change.consume()
                    }
                }
            } finally {
                dragX = 0f
                if (gate.owner === owner) gate.owner = null
            }
        }
    }.then(
        if (selectable) Modifier else Modifier.pointerInput(onReaction != null) {
            detectTapGestures(
                onDoubleTap = if (onReaction == null) null else {
                    {
                        view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                        currentReaction?.invoke(ChatReactions.Emoji.LIKE)
                    }
                },
                onLongPress = { menuExpanded = true },
            )
        },
    )
    ChatBubble(
        isUser = isUser,
        sunlight = sunlight,
        highlighted = highlighted,
        compact = compact,
        contentModifier = modifier
            .graphicsLayer { translationX = dragX }
            .semantics { replySelectable = selectable }
            .then(gestures),
    ) {
        Column {
            content(false)
            if (reactions.isNotEmpty()) {
                val shown = ChatReactions.Emoji.entries.filter { it in reactions }
                Row(
                    Modifier.padding(top = 6.dp).testTag("reaction-badges:$messageId")
                        .semantics { contentDescription = "Reactions: " + shown.joinToString(" ") { it.text } },
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    shown.forEach { emoji ->
                        val pill = Modifier
                            .background(if (sunlight) Color(0xFFE1E1E1) else ChatBubbleUserDark, RoundedCornerShape(12.dp))
                            .border(1.dp, if (sunlight) Color(0xFF9B9B9B) else ReaderBubbleUserOutline, RoundedCornerShape(12.dp))
                            .testTag("reaction-badge:${emoji.name.lowercase()}:$messageId")
                        val tap = currentReaction
                        Box((if (tap == null) pill else pill.clickable { tap(emoji) }).padding(horizontal = 8.dp, vertical = 2.dp)) {
                            Text(emoji.text, fontSize = 16.sp)
                        }
                    }
                }
            }
        }
    }
    if (menuExpanded) {
        KitSheet(onDismiss = { menuExpanded = false }) {
            Column(
                Modifier.fillMaxWidth().heightIn(min = (LocalConfiguration.current.screenHeightDp * 0.46f).dp)
                    .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                @Composable
                fun group(content: @Composable () -> Unit) {
                    KitListGroup { content() }
                }
                @Composable
                fun action(label: String, icon: ImageVector, run: () -> Unit) {
                    KitMenuRow(label = label, icon = icon, onClick = { menuExpanded = false; run() })
                }
                if (onReaction != null) {
                    group {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            ChatReactions.Emoji.entries.forEach { emoji ->
                                val tap = { menuExpanded = false; onReaction(emoji) }
                                val tag = Modifier.testTag("reaction-${emoji.name.lowercase()}")
                                if (emoji in reactions) KitPrimaryButton(emoji.text, tap, tag) else KitSecondaryButton(emoji.text, tap, tag)
                            }
                        }
                    }
                }
                if (onCancel != null) {
                    group {
                        action("Cancel message", Icons.Default.Close) { onCancel() }
                    }
                }
                group {
                    action("Reply", Icons.Default.Reply) { currentReply(); confirm("Reply added") }
                    action("Mark as unread", Icons.Default.MarkChatUnread) { onMarkUnread(); confirm("Marked as unread") }
                    val rewind = onRewind
                    if (rewind != null) {
                        action("Rewind here", Icons.Default.History) { rewind() }
                    }
                }
                group {
                    action("Copy", Icons.Default.ContentCopy) { clipboard.setText(AnnotatedString(text)); confirm("Copied") }
                    if (firstLink != null) {
                        action("Copy link", Icons.Default.Link) { clipboard.setText(AnnotatedString(firstLink)); confirm("Link copied") }
                    }
                    action("Quote", Icons.Default.FormatQuote) { selectable = true; confirm("Select the text to quote") }
                    action("Select Text", Icons.Default.SelectAll) { selectable = true; confirm("Select text to copy") }
                    action("Copy request ID", Icons.Default.Tag) {
                        if (messageId.isNotBlank()) {
                            clipboard.setText(AnnotatedString(messageId)); confirm("Request ID copied")
                        } else {
                            confirm("No transcript ID for this message yet")
                        }
                    }
                }
                group {
                    action("Report", Icons.Default.Flag) {
                        val report = "Session: $sessionName\nMessage ID: ${messageId.ifBlank { "Not available yet" }}\nApp: ${BuildConfig.VERSION_NAME}\n\n$text"
                        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, report)
                        }, "Report message"))
                        confirm("Choose where to share")
                    }
                }
                val posted = remember(postedAtMs, menuExpanded) { MessageTimestamp.format(postedAtMs) }
                if (posted != null) {
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Kit.Divider))
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp).testTag("message-context-timestamp"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Default.Schedule, contentDescription = null, tint = Kit.TextMuted, modifier = Modifier.size(14.dp))
                        Text(posted, style = Kit.Hint, color = Kit.TextMuted)
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
    if (selectable) {
        var selection by remember(text) { mutableStateOf(TextFieldValue(text)) }
        val chosen = selection.selection.takeUnless { it.collapsed }?.let { range ->
            text.substring(
                minOf(range.start, range.end).coerceIn(0, text.length),
                maxOf(range.start, range.end).coerceIn(0, text.length),
            )
        }.orEmpty()
        KitSheet(onDismiss = { selectable = false }) {
            Text("Select Text", style = Kit.Heading, color = Kit.Text)
            BasicTextField(
                value = selection,
                onValueChange = { selection = it.copy(text = text) },
                readOnly = true,
                modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                textStyle = Kit.Body.copy(color = Kit.Text),
                cursorBrush = SolidColor(Kit.Text),
            )
            KitSecondaryButton("Done", onClick = { selectable = false }, modifier = Modifier.fillMaxWidth())
            KitPrimaryButton(
                "Add to chat",
                onClick = {
                    onReply(chosen)
                    selectable = false
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = chosen.isNotBlank(),
            )
            val quoteable = ReplyQuote.snippet(chosen, text)
            if (quoteable != null) {
                KitPrimaryButton(
                    "Quote in reply",
                    onClick = {
                        onReply(chosen)
                        selectable = false
                        confirm("Quote added")
                    },
                    modifier = Modifier.fillMaxWidth().testTag("quote-selection"),
                )
            }
        }
    }
}

@Composable
internal fun ReplyQuoteBar(
    message: String,
    sunlight: Boolean,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hint = if (sunlight) MaterialTheme.colorScheme.onSurfaceVariant else ReaderHint
    Row(
        modifier.fillMaxWidth().testTag("reply-card")
            .background(if (sunlight) MaterialTheme.colorScheme.surfaceContainerHigh else ReaderSelected, ReaderInsetCardShape)
            .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Replying", fontSize = 13.sp, color = hint, maxLines = 1)
            Text(
                ReplyQuote.preview(message),
                fontSize = 14.sp,
                color = if (sunlight) MaterialTheme.colorScheme.onSurface else ReaderForeground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        KitRoundButton(onClick = onCancel, modifier = Modifier.size(32.dp), icon = Icons.Default.Close, description = "Cancel reply")
    }
}

@Composable
internal fun ReplyReference(
    reply: ReplyQuote.Reply,
    sunlight: Boolean,
    fontScale: Float,
    modifier: Modifier = Modifier,
    onJump: () -> Unit,
) {
    val hint = chatHintColor(sunlight)
    val accent = if (sunlight) SlateAccentBlueLight else SlateAccentBlue
    val reference = remember(reply.quoted) { reply.reference }
    val quoted = remember(reference, hint, accent) {
        markdownChatAnnotated(reference.runs, hint, hint, hint.copy(alpha = 0.10f), FontFamily.Monospace, emptyList(), null, null).marked
    }
    Row(
        modifier.fillMaxWidth().height(IntrinsicSize.Min)
            .semantics { contentDescription = "Jump to original message" }
            .clickable(onClick = onJump)
            .padding(bottom = 6.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.width(2.dp).fillMaxHeight().background(accent, RoundedCornerShape(1.dp)))
        Text(
            quoted,
            modifier = Modifier.weight(1f).testTag("reply-reference-text"),
            color = hint,
            fontSize = (12f * fontScale).sp,
            maxLines = 2,
            softWrap = true,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
