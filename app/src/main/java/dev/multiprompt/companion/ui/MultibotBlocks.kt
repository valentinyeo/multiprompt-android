package dev.multiprompt.companion.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import coil3.compose.SubcomposeAsyncImage
import coil3.compose.SubcomposeAsyncImageContent
import dev.multiprompt.companion.reader.ChatGalleryItem
import dev.multiprompt.companion.reader.ChatHistoryMessage
import dev.multiprompt.companion.reader.MultibotDiffBlock
import dev.multiprompt.companion.reader.MultibotMessage
import dev.multiprompt.companion.reader.MultibotMessageBlock
import dev.multiprompt.companion.reader.MultibotTodoItem
import java.io.File

internal const val DiffFoldedRows = 6
internal val ToolClusterProseGap = 8.dp
internal val DiffAddedBackground = Color(0xFF1C4028)
internal val DiffAddedForeground = Color(0xFF86EFAC)
internal val DiffRemovedBackground = Color(0xFF4A2024)
internal val DiffRemovedForeground = Color(0xFFFCA5A5)
internal val DiffAddedBackgroundLight = Color(0xFFDCFCE7)
internal val DiffAddedForegroundLight = Color(0xFF14532D)
internal val DiffRemovedBackgroundLight = Color(0xFFFEE2E2)
internal val DiffRemovedForegroundLight = Color(0xFF7F1D1D)

internal typealias PromptOptionSender = (reply: String, onResult: (Boolean) -> Unit) -> Unit

internal object MultibotRowContent {
    fun isToolOnly(message: MultibotMessage?, text: String, delivery: String?): Boolean =
        message != null && text.isBlank() && delivery == null &&
            message.blocks.any { it is MultibotMessageBlock.ToolUse } &&
            message.blocks.all { it is MultibotMessageBlock.ToolUse || it is MultibotMessageBlock.Text }

    fun showsBlocks(message: MultibotMessage, showToolCalls: Boolean): Boolean = message.blocks.any {
        it is MultibotMessageBlock.Image || it is MultibotMessageBlock.QuestionPrompt ||
            (showToolCalls && it is MultibotMessageBlock.ToolUse)
    }

    fun showsContent(message: MultibotMessage, showToolCalls: Boolean): Boolean =
        showsBlocks(message, showToolCalls) || message.todos.isNotEmpty()
}

internal object MultibotToolVisibility {
    fun isToolOnly(message: ChatHistoryMessage): Boolean {
        val multibot = message.multibot ?: return false
        return message.text.isBlank() && message.delivery == null && multibot.blocks.isNotEmpty() &&
            multibot.blocks.all { it is MultibotMessageBlock.ToolUse || (it is MultibotMessageBlock.Text && it.text.isBlank()) } &&
            multibot.todos.isEmpty()
    }

    fun project(messages: List<ChatHistoryMessage>, showToolCalls: Boolean): List<ChatHistoryMessage> {
        if (messages.none { isToolOnly(it) }) return messages
        if (!showToolCalls) return messages.filterNot { isToolOnly(it) }
        val projected = ArrayList<ChatHistoryMessage>(messages.size)
        val run = ArrayList<ChatHistoryMessage>()
        fun flush() {
            if (run.size == 1) projected += run.single() else if (run.size > 1) projected += merge(run)
            run.clear()
        }
        messages.forEach { message ->
            if (message.role == "assistant" && isToolOnly(message)) {
                run += message
            } else {
                flush()
                projected += message
            }
        }
        flush()
        return projected
    }

    fun visibleKey(messages: List<ChatHistoryMessage>, projected: List<ChatHistoryMessage>, key: String?): String? {
        if (key == null || messages === projected) return key
        val visible = projected.mapTo(HashSet()) { it.key }
        if (key in visible) return key
        val start = messages.indexOfFirst { it.key == key }
        if (start < 0) return key
        return messages.subList(start, messages.size).firstOrNull { it.key in visible }?.key
    }

    private fun merge(run: List<ChatHistoryMessage>): ChatHistoryMessage {
        val first = run.first()
        val tools = run.flatMap { message -> message.multibot?.blocks.orEmpty().filterIsInstance<MultibotMessageBlock.ToolUse>() }
        return first.copy(end = run.last().end, multibot = first.multibot?.copy(blocks = tools))
    }
}

private val LiveIdleToolNames = setOf("system", "checkpoint")
private val LiveRunningStatuses = setOf("running", "pending", "in_progress", "started")
private const val LiveActivityMaxLength = 48

internal fun liveTurnTools(messages: List<ChatHistoryMessage>): List<MultibotMessageBlock.ToolUse> {
    val start = messages.indexOfLast { it.role == "user" && !it.pending } + 1
    return messages.subList(start, messages.size).flatMap { message ->
        message.multibot?.blocks.orEmpty().filterIsInstance<MultibotMessageBlock.ToolUse>()
    }
}

internal fun liveActivityLabel(tools: List<MultibotMessageBlock.ToolUse>): String {
    val real = tools.filter { it.name.lowercase() !in LiveIdleToolNames }
    val tool = real.lastOrNull { it.status.lowercase() in LiveRunningStatuses } ?: real.lastOrNull() ?: return "Working"
    val target = toolRow(tool).target
    val name = tool.name.lowercase()
    val label = when {
        name.contains("think") -> "Thinking"
        else -> when (toolVerb(tool.name)) {
            "Read" -> if (target.isEmpty()) "Reading file" else "Reading $target"
            "Edited" -> if (target.isEmpty()) "Editing file" else "Editing $target"
            "Ran" -> "Running command"
            "Searched" -> if (name.contains("web")) "Searching the web" else "Searching codebase"
            "Updated tasks" -> "Updating tasks"
            else -> "Using ${tool.name}"
        }
    }
    return if (label.length > LiveActivityMaxLength) label.take(LiveActivityMaxLength - 1).trimEnd() + "…" else label
}

@Composable
internal fun MultibotMessageBlocks(
    message: MultibotMessage,
    remoteImageLoader: (suspend (String) -> File?)? = null,
    sunlight: Boolean = false,
    onSelectPromptOption: PromptOptionSender? = null,
    showToolCalls: Boolean = true,
    clusterTools: Boolean = false,
    belowProse: Boolean = false,
    onOpenGallery: ((ChatGalleryItem) -> Unit)? = LocalChatGalleryOpener.current,
) {
    var clusterExpanded by remember(message.id, showToolCalls) { mutableStateOf(false) }
    val firstTool = message.blocks.indexOfFirst { it is MultibotMessageBlock.ToolUse }
    val toolCount = message.blocks.count { it is MultibotMessageBlock.ToolUse }
    val chipLeads = belowProse && message.blocks.take(firstTool.coerceAtLeast(0)).none {
        it is MultibotMessageBlock.Image || it is MultibotMessageBlock.QuestionPrompt
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        message.blocks.forEachIndexed { index, block ->
            when (block) {
                is MultibotMessageBlock.ToolUse -> when {
                    !showToolCalls -> Unit
                    !clusterTools -> MultibotToolCard(block, sunlight)
                    else -> {
                        if (index == firstTool) {
                            MultibotToolClusterChip(
                                message.id,
                                toolCount,
                                clusterExpanded,
                                sunlight,
                                if (chipLeads) Modifier.padding(top = ToolClusterProseGap) else Modifier,
                            ) { clusterExpanded = !clusterExpanded }
                        }
                        if (clusterExpanded) MultibotToolCard(block, sunlight)
                    }
                }
                is MultibotMessageBlock.Image -> MultibotImage(block, remoteImageLoader, onOpenGallery)
                is MultibotMessageBlock.QuestionPrompt -> MultibotPromptCard(block, onSelectPromptOption)
                else -> Unit
            }
        }
        MultibotTodos(
            message.todos,
            modifier = if (belowProse && !MultibotRowContent.showsBlocks(message, showToolCalls)) Modifier.padding(top = ToolClusterProseGap) else Modifier,
        )
    }
}

@Composable
private fun MultibotToolClusterChip(
    id: String,
    count: Int,
    expanded: Boolean,
    sunlight: Boolean,
    modifier: Modifier = Modifier,
    onToggle: () -> Unit,
) {
    Row(
        modifier.insetRow(sunlight)
            .testTag("tool-cluster-$id")
            .clickable(onClickLabel = if (expanded) "Collapse tool calls" else "Expand tool calls", onClick = onToggle)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(if (expanded) "⌄" else "›", style = Kit.Hint, color = Kit.TextMuted)
        Text(if (count == 1) "1 tool call" else "$count tool calls", style = Kit.Hint, color = Kit.TextMuted)
    }
}

@Composable
internal fun MultibotLiveActivity(tools: List<MultibotMessageBlock.ToolUse>, sunlight: Boolean) {
    var expanded by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier.insetRow(sunlight)
                .testTag("chat-live-activity")
                .clickable(onClickLabel = if (expanded) "Collapse tool calls" else "Expand tool calls") { expanded = !expanded }
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(if (expanded) "⌄" else "›", style = Kit.Hint, color = Kit.TextMuted)
            Text(liveActivityLabel(tools), style = Kit.Hint, color = Kit.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (expanded) tools.forEach { MultibotToolCard(it, sunlight) }
    }
}

@Composable
private fun MultibotPromptCard(block: MultibotMessageBlock.QuestionPrompt, onSelect: PromptOptionSender?) {
    val prompt = PromptAnswers.prompt(block)
    if (prompt == null) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            block.questions.forEach { question ->
                Text(question.header.ifBlank { "Question" }, style = Kit.BodyStrong, color = Kit.Text)
                Text(question.question, style = Kit.Body, color = Kit.Text)
                question.options.forEach { option ->
                    Text(listOf(option.label, option.description).filter { it.isNotBlank() }.joinToString(" · "), style = Kit.Hint, color = Kit.TextMuted)
                }
            }
        }
        return
    }
    val guard = remember(prompt.promptId) { PromptTapGuard() }
    var answered by remember(prompt.promptId) { mutableStateOf(emptySet<Int>()) }
    var asked by remember(prompt.promptId) { mutableStateOf(emptySet<Int>()) }
    var picked by remember(prompt.promptId) { mutableStateOf(emptyMap<Int, Set<Int>>()) }
    val live = onSelect != null && answered.size < prompt.questions.size
    val submit: (Int, String?) -> Unit = { index, reply ->
        val questionLock = PromptAnswers.questionKey(prompt.promptId, index)
        if (reply != null && live && index !in asked && guard.submit(questionLock)) {
            asked = asked + index
            onSelect?.invoke(reply) { sent ->
                if (sent) {
                    answered = answered + index
                } else {
                    asked = asked - index
                    guard.unmark(questionLock)
                }
            }
        }
    }
    Column(Modifier.fillMaxWidth().testTag("prompt-${prompt.promptId}"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        prompt.questions.forEachIndexed { index, question ->
            val done = index in answered
            val open = live && !done && index !in asked
            Column(Modifier.fillMaxWidth().kitSurface(Kit.CardShape).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (question.header.isNotBlank()) Text(question.header, style = Kit.Label, color = Kit.TextMuted)
                Text(question.question, style = Kit.BodyStrong, color = Kit.Text)
                if (prompt.kind == PromptAnswers.Kind.Approval) {
                    val allows = question.options.filter { PromptAnswers.allowVerdict(it.label, it.description) }
                    val denies = question.options.filter { PromptAnswers.denyVerdict(it.label, it.description) }
                    if (allows.size == 1 && denies.size == 1) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            KitPrimaryButton(allows.single().label, {
                                submit(index, PromptAnswers.singleOptionReply(allows.single()))
                            }, enabled = open, modifier = Modifier.weight(1f))
                            KitSecondaryButton(denies.single().label, {
                                submit(index, PromptAnswers.singleOptionReply(denies.single()))
                            }, enabled = open, modifier = Modifier.weight(1f))
                        }
                    } else {
                        (allows.map { it to true } + denies.map { it to false }).forEach { (option, allow) ->
                            val onClick = { submit(index, PromptAnswers.singleOptionReply(option)) }
                            if (allow) KitPrimaryButton(option.label, onClick, Modifier.fillMaxWidth(), enabled = open)
                            else KitSecondaryButton(option.label, onClick, Modifier.fillMaxWidth(), enabled = open)
                        }
                    }
                    question.options.filterNot { PromptAnswers.isApproval(it) }.forEach { option ->
                        KitAnswerOption(
                            letter = "${option.index + 1}",
                            title = option.label,
                            detail = option.description,
                            state = if (done) KitOptionState.Dimmed else KitOptionState.Idle,
                            onClick = if (open) {
                                { submit(index, PromptAnswers.singleOptionReply(option)) }
                            } else null,
                        )
                    }
                } else {
                    val pickedHere = picked[index].orEmpty()
                    question.options.forEach { option ->
                        KitAnswerOption(
                            letter = "${option.index + 1}",
                            title = option.label,
                            detail = option.description,
                            state = when {
                                option.index in pickedHere -> KitOptionState.Picked
                                done -> KitOptionState.Dimmed
                                else -> KitOptionState.Idle
                            },
                            onClick = if (open) {
                                {
                                    if (question.multiSelect) {
                                        picked = picked + (index to if (option.index in pickedHere) pickedHere - option.index else pickedHere + option.index)
                                    } else {
                                        submit(index, PromptAnswers.singleOptionReply(option))
                                    }
                                }
                            } else null,
                        )
                    }
                    if (question.multiSelect && !done) {
                        KitPrimaryButton("Submit", {
                            submit(index, PromptAnswers.multiOptionReply(question.options.filter { it.index in pickedHere }))
                        }, enabled = open && pickedHere.isNotEmpty(), modifier = Modifier.fillMaxWidth())
                    }
                }
                if (done) Text("Answer sent", style = Kit.Hint, color = Kit.TextMuted)
            }
        }
    }
}

internal fun toolVerb(name: String): String = when (name.lowercase()) {
    "read", "read_file", "view_file" -> "Read"
    "edit", "edit_file", "write", "write_file", "multiedit" -> "Edited"
    "bash", "run_command", "exec_command" -> "Ran"
    "grep", "glob", "find_by_name", "ripgrep" -> "Searched"
    "search_web", "websearch", "web_fetch", "webfetch" -> "Searched"
    "todowrite", "todo_write", "update_plan" -> "Updated tasks"
    else -> name.replaceFirstChar { it.uppercase() }
}

internal data class ToolRow(val verb: String, val target: String, val prose: Boolean)

private val ToolDiffToken = Regex("""[(\[]?[+-]\d+[)\]]?""")
private val ToolEdgeQuotes = Regex("^[\\s\"'“‘«]+|[\\s\"'”’»]+$")
private const val ToolVerbSeparators = " \t:-–—,·"

private fun stripDiffCounts(target: String): String {
    val tokens = target.trim().split(' ').filter { it.isNotEmpty() }.toMutableList()
    while (tokens.isNotEmpty() && ToolDiffToken.matches(tokens.last())) tokens.removeAt(tokens.lastIndex)
    return tokens.joinToString(" ")
}

private fun stripVerbPrefix(target: String, verb: String, name: String): String {
    val value = target.trim()
    val label = listOf(verb, name).firstOrNull { prefix ->
        value.length > prefix.length && value.startsWith(prefix, ignoreCase = true) && value[prefix.length] in ToolVerbSeparators
    } ?: return value
    return value.substring(label.length).trimStart { it in ToolVerbSeparators }.trim()
}

internal fun toolRow(tool: MultibotMessageBlock.ToolUse): ToolRow {
    val verb = toolVerb(tool.name)
    val cleansed = stripDiffCounts(stripVerbPrefix(rawToolTarget(tool), verb, tool.name))
    val target = stripVerbPrefix(cleansed, verb, tool.name)
        .replace(ToolEdgeQuotes, "")
        .trim()
        .let { if (it.equals(verb, ignoreCase = true) || it.equals(tool.name, ignoreCase = true)) "" else it }
    val prose = tool.name.contains("think", ignoreCase = true) || target.any { it.isWhitespace() }
    return ToolRow(verb, target, prose)
}

private fun rawToolTarget(tool: MultibotMessageBlock.ToolUse): String {
    val detail = tool.detail.trim()
    val single = detail.isNotEmpty() && detail.none { it == '\n' || it == ' ' || it == '{' }
    if (single) return detail.substringAfterLast('/').ifEmpty { detail }.take(72)
    val summary = tool.summary.trim().lineSequence().firstOrNull().orEmpty()
    if (summary.isNotEmpty()) return summary.take(72)
    return detail.lineSequence().firstOrNull().orEmpty().take(72)
}

internal fun toolTarget(tool: MultibotMessageBlock.ToolUse): String = toolRow(tool).target

internal fun expandedToolDetail(tool: MultibotMessageBlock.ToolUse): String? {
    val detail = tool.detail.trim()
    if (detail.isEmpty()) return null
    val diff = tool.diff ?: return tool.detail
    val output = tool.output?.trim().orEmpty()
    val duplicate = when {
        detail.startsWith("{") && detail.endsWith("}") -> true
        output.isNotEmpty() && detail.contains(output) -> true
        diff.path != null && (detail == diff.path || diff.path.endsWith("/$detail")) -> true
        else -> false
    }
    return if (duplicate) null else tool.detail
}

private fun Modifier.insetRow(sunlight: Boolean): Modifier = this
    .clip(ReaderInsetRowShape)
    .background(if (sunlight) AlabasterInsetRowFill else ReaderInsetRowFill, ReaderInsetRowShape)
    .border(1.dp, if (sunlight) AlabasterInsetRowOutline else ReaderInsetRowOutline, ReaderInsetRowShape)

@Composable
private fun MultibotToolCard(tool: MultibotMessageBlock.ToolUse, sunlight: Boolean) {
    var expanded by remember(tool.callId, tool.name) { mutableStateOf(false) }
    val diff = tool.diff
    val failed = tool.status == "error" || tool.status == "failed"
    val row = toolRow(tool)
    Column(Modifier.fillMaxWidth().testTag("tool-${tool.callId}"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier.fillMaxWidth()
                .insetRow(sunlight)
                .clickable(onClickLabel = if (expanded) "Hide tool details" else "Show tool details") { expanded = !expanded }
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(row.verb, style = Kit.Hint, color = if (failed) Kit.Danger else Kit.TextMuted)
            if (row.target.isNotEmpty()) {
                Text(
                    row.target,
                    style = Kit.Hint,
                    color = when {
                        failed -> Kit.Danger
                        row.prose -> Kit.TextMuted
                        else -> skillAccent(sunlight)
                    },
                    fontFamily = if (row.prose) FontFamily.SansSerif else FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
            if (diff != null) {
                Text("+${diff.added}", style = Kit.Hint, color = if (sunlight) DiffAddedForegroundLight else DiffAddedForeground)
                Text("-${diff.removed}", style = Kit.Hint, color = if (sunlight) DiffRemovedForegroundLight else DiffRemovedForeground)
            }
            Text(if (expanded) "⌄" else "›", style = Kit.Hint, color = Kit.TextMuted)
        }
        if (expanded) {
            Column(
                Modifier.fillMaxWidth().insetRow(sunlight).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                expandedToolDetail(tool)?.let {
                    Text(it, style = Kit.Hint, color = Kit.TextMuted)
                }
                diff?.let { MultibotDiff(it, sunlight) }
                tool.output?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = Kit.Hint, color = Kit.Text, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }
}

@Composable
private fun MultibotDiff(diff: MultibotDiffBlock, sunlight: Boolean) {
    var showAll by remember(diff.path, diff.added, diff.removed, diff.lines.size) { mutableStateOf(false) }
    val folded = if (showAll) diff.lines else diff.lines.take(DiffFoldedRows)
    val remaining = diff.lines.size - folded.size
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))) {
        diff.path?.let {
            Text(
                it,
                style = Kit.Hint,
                color = Kit.TextMuted,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
        folded.forEach { line ->
            val added = line.startsWith("+")
            val removed = line.startsWith("-")
            Box(
                Modifier.fillMaxWidth()
                    .background(
                        when {
                            added -> if (sunlight) DiffAddedBackgroundLight else DiffAddedBackground
                            removed -> if (sunlight) DiffRemovedBackgroundLight else DiffRemovedBackground
                            else -> Color.Transparent
                        },
                    )
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Text(
                    line,
                    style = Kit.Hint,
                    fontFamily = FontFamily.Monospace,
                    color = when {
                        added -> if (sunlight) DiffAddedForegroundLight else DiffAddedForeground
                        removed -> if (sunlight) DiffRemovedForegroundLight else DiffRemovedForeground
                        else -> Kit.TextMuted
                    },
                )
            }
        }
        if (remaining > 0 || showAll) {
            Text(
                if (showAll) "Show fewer lines" else "… $remaining more lines",
                style = Kit.Hint,
                color = Kit.AccentUnread,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClickLabel = if (showAll) "Show fewer lines" else "Show all diff lines") { showAll = !showAll }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
        if (diff.truncatedLines > 0) {
            Text(
                "… ${diff.truncatedLines} more lines not shown",
                style = Kit.Hint,
                color = Kit.TextMuted,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
    }
}

@Composable
internal fun MultibotTodos(todos: List<MultibotTodoItem>, identity: String = "", modifier: Modifier = Modifier) {
    if (todos.isEmpty()) return
    var open by remember(identity) { mutableStateOf(false) }
    val verified = todos.count { it.status == "completed" }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier.fillMaxWidth()
                .insetRow(LocalSunlight.current)
                .clickable(onClickLabel = if (open) "Hide tasks" else "Show tasks") { open = !open }
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("Tasks · $verified of ${todos.size} verified", style = Kit.Hint, color = Kit.TextMuted, modifier = Modifier.weight(1f))
            Text(if (open) "⌄" else "›", style = Kit.Hint, color = Kit.TextMuted)
        }
        if (open) {
            Column(
                Modifier.fillMaxWidth().insetRow(LocalSunlight.current).padding(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                todos.forEach { todo ->
                    val mark = when (todo.status) {
                        "completed" -> "✓"
                        "in_progress" -> "◐"
                        else -> "☐"
                    }
                    Text(
                        "$mark ${todo.content}",
                        style = Kit.Hint,
                        color = if (todo.status == "completed") Kit.TextMuted else Kit.Text,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MultibotImage(
    image: MultibotMessageBlock.Image,
    remoteImageLoader: (suspend (String) -> File?)?,
    onOpenGallery: ((ChatGalleryItem) -> Unit)?,
) {
    val url = image.url?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
    val path = image.localPath?.takeIf { it.isNotBlank() }
    val local by produceState<File?>(null, url, path, remoteImageLoader) {
        if (url == null && path != null) value = remoteImageLoader?.invoke(path)
    }
    val model: Any? = url ?: local
    val alt = image.alt.ifBlank { path?.substringAfterLast('/') ?: "Image unavailable" }
    var expanded by remember(model) { mutableStateOf(false) }
    var menuOpen by remember(model) { mutableStateOf(false) }
    val key = image.url?.takeIf { it.isNotBlank() } ?: path
    val galleryItem = key?.let { ChatGalleryItem.Image(key = it, url = url, localPath = path, alt = image.alt) }
    val open = {
        if (onOpenGallery != null && galleryItem != null) {
            onOpenGallery(galleryItem)
        } else {
            expanded = true
        }
    }
    if (model == null) {
        Text(alt, style = Kit.Hint, color = Kit.TextMuted)
    } else {
        SubcomposeAsyncImage(
            model = model, contentDescription = alt, contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp),
            loading = { Text(alt, style = Kit.Hint, color = Kit.TextMuted) },
            error = { Text(alt, style = Kit.Hint, color = Kit.TextMuted) },
            success = {
                SubcomposeAsyncImageContent(
                    modifier = Modifier.combinedClickable(
                        onClickLabel = "Expand image",
                        onLongClickLabel = "Image options",
                        onClick = open,
                        onLongClick = { if (galleryItem != null) menuOpen = true },
                    ),
                )
            },
        )
    }
    if (menuOpen && galleryItem != null) {
        ChatImageLongPressSheet(
            item = galleryItem,
            localFile = local,
            onOpenGallery = open,
            onDismiss = { menuOpen = false },
        )
    }
    if (expanded) {
        Dialog(onDismissRequest = { expanded = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            var zoom by remember(model) { mutableFloatStateOf(1f) }
            var pan by remember(model) { mutableStateOf(Offset.Zero) }
            val transform = rememberTransformableState { scale, offset, _ ->
                zoom = (zoom * scale).coerceAtLeast(1f)
                pan = if (zoom == 1f) Offset.Zero else pan + offset
            }
            Box(Modifier.fillMaxSize().background(Kit.Page)) {
                AsyncImage(
                    model = model, contentDescription = "Full screen image", contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().graphicsLayer {
                        scaleX = zoom
                        scaleY = zoom
                        translationX = pan.x
                        translationY = pan.y
                    }.transformable(transform),
                )
                KitRoundButton({ expanded = false }, Icons.Default.Close, "Close image", Modifier.align(Alignment.TopEnd).padding(12.dp))
            }
        }
    }
}
