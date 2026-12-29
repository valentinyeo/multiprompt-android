package dev.multiprompt.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

enum class IncomingKind { CROSS_SESSION, WORKER, CI, BOARD_CHECK, CLI, SYSTEM }

data class IncomingMessage(val kind: IncomingKind, val label: String, val preview: String, val body: String)

private const val MESSAGE_FROM = "[Message from "
private const val SENDER_END = "]: "
internal const val ROUTING_FOOTER = "[Multibot cross-session depth "
private const val CLI_SENDER = "CLI"
private const val PREVIEW_LIMIT = 90

private data class Tag(val prefix: String, val kind: IncomingKind, val label: String)

private val TAGS = listOf(
    Tag("[worker done]", IncomingKind.WORKER, "Worker"),
    Tag("[worker-done]", IncomingKind.WORKER, "Worker"),
    Tag("[worker alert", IncomingKind.WORKER, "Worker alert"),
    Tag("[release-done]", IncomingKind.CI, "CI"),
    Tag("[ci-done]", IncomingKind.CI, "CI"),
    Tag("[tests-done]", IncomingKind.CI, "CI"),
    Tag("[verify-done]", IncomingKind.CI, "CI"),
    Tag("[multibot heartbeat]", IncomingKind.SYSTEM, "Heartbeat"),
    Tag("[multibot proactive]", IncomingKind.SYSTEM, "Proactive"),
)

private val BOARD_CHECK_PREFIXES = listOf("Work Hypertask Board", "Work the ")

fun classifyIncoming(text: String): IncomingMessage? {
    val stripped = stripRoutingFooter(text)
    val start = stripped.trimStart()
    if (start.startsWith(MESSAGE_FROM) && start.contains(SENDER_END)) {
        val sender = start.substring(MESSAGE_FROM.length, start.indexOf(SENDER_END))
        val body = start.substring(start.indexOf(SENDER_END) + SENDER_END.length).trim()
        val name = senderName(sender)
        if (name.isEmpty() || body.isEmpty()) return null
        if (name != CLI_SENDER) return IncomingMessage(IncomingKind.CROSS_SESSION, "From $name", oneLinePreview(body), body)
        tagged(body)?.let { return it }
        val boardCheck = BOARD_CHECK_PREFIXES.any { body.startsWith(it) }
        return if (boardCheck) {
            IncomingMessage(IncomingKind.BOARD_CHECK, "Board check", oneLinePreview(body), body)
        } else {
            IncomingMessage(IncomingKind.CLI, "CLI", oneLinePreview(body), body)
        }
    }
    return tagged(start.trim())
}

fun oneLinePreview(text: String): String {
    val collapsed = text.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
    if (collapsed.length <= PREVIEW_LIMIT) return collapsed
    val head = collapsed.take(PREVIEW_LIMIT - 1)
    val space = head.lastIndexOf(' ')
    val cut = if (space > PREVIEW_LIMIT / 2) head.substring(0, space) else head
    return cut.trimEnd() + "…"
}

private fun stripRoutingFooter(text: String): String {
    val footer = text.lastIndexOf(ROUTING_FOOTER)
    if (footer < 0 || !text.substring(footer).trimEnd().endsWith("]")) return text
    return text.substring(0, footer).trimEnd()
}

private fun senderName(sender: String): String {
    val trimmed = sender.trim()
    if (trimmed.endsWith(")") && trimmed.contains(" (")) return trimmed.substringBeforeLast(" (").trim()
    return trimmed
}

private fun tagged(body: String): IncomingMessage? {
    val tag = TAGS.firstOrNull { body.startsWith(it.prefix) } ?: return null
    val close = body.indexOf(']')
    val rest = if (close >= 0) body.substring(close + 1).trim() else ""
    return IncomingMessage(tag.kind, tag.label, oneLinePreview(rest.ifEmpty { body }), body)
}

internal fun Modifier.incomingInset(sunlight: Boolean): Modifier = this
    .clip(ReaderInsetRowShape)
    .background(if (sunlight) AlabasterInsetRowFill else ReaderInsetRowFill, ReaderInsetRowShape)
    .border(1.dp, if (sunlight) AlabasterInsetRowOutline else ReaderInsetRowOutline, ReaderInsetRowShape)

@Composable
fun IncomingMessageRow(incoming: IncomingMessage, key: String, sunlight: Boolean, revealed: Boolean = false) {
    var expanded by remember(key) { mutableStateOf(false) }
    LaunchedEffect(revealed) {
        if (revealed) expanded = true
    }
    Column(Modifier.fillMaxWidth().testTag("incoming-message-$key"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier.fillMaxWidth()
                .incomingInset(sunlight)
                .clickable(onClickLabel = if (expanded) "Hide message" else "Show message") { expanded = !expanded }
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(incoming.label, style = Kit.Hint.copy(fontWeight = FontWeight.Medium), color = Kit.TextMuted, maxLines = 1)
            Text(
                incoming.preview,
                style = Kit.Hint,
                color = Kit.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(if (expanded) "⌄" else "›", style = Kit.Hint, color = Kit.TextMuted)
        }
        if (expanded) {
            Text(
                incoming.body,
                style = Kit.Hint,
                color = chatTextColor(sunlight),
                modifier = Modifier.fillMaxWidth().incomingInset(sunlight).padding(12.dp).testTag("incoming-message-body-$key"),
            )
        }
    }
}
