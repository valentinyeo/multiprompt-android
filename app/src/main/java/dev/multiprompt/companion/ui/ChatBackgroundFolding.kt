package dev.multiprompt.companion.ui

import dev.multiprompt.companion.reader.ChatHistoryMessage
import dev.multiprompt.companion.reader.ChatUploadedFiles
import dev.multiprompt.companion.reader.MultibotMessageBlock

internal const val MAX_UPDATE_CHARS = 360
internal const val MAX_UPDATE_LINES = 5

private const val CLI_TRIGGER = "[Message from CLI]:"
private const val SESSION_TRIGGER = "[Message from "
private const val SCHEME_MARK = "://"
private val FOOTER_PREFIXES = listOf("View: [", "Board: [", "Open: ")
private val RICH_MARKS = listOf("```", "~~~", "![")
private val FAILED_TOOL_STATUSES = setOf("error", "failed")
private val ATTENTION_WORDS = listOf(
    "error",
    "fail",
    "blocked",
    "blocker",
    "panic",
    "alert",
    "revert",
    "broken",
    "denied",
    "cannot",
    "can't",
    "couldn't",
    "warning",
    "waiting on you",
    "waiting for you",
)
private val WHITESPACE = Regex("\\s+")
private val LINE_MARKERS = Regex("^(?:[-*+]\\s+|>\\s*|#{1,6}\\s+)+")

internal fun messageProse(message: ChatHistoryMessage): String? {
    val parts = message.multibot?.blocks.orEmpty()
        .filterIsInstance<MultibotMessageBlock.Text>()
        .map { it.text }
        .filter { it.isNotBlank() }
    return if (parts.isNotEmpty()) parts.joinToString("\n") else message.text.takeIf { it.isNotBlank() }
}

internal fun isBackgroundTriggerMessage(message: ChatHistoryMessage): Boolean {
    if (message.role != "user") return false
    val text = messageProse(message)?.trimStart() ?: return false
    return text.startsWith(CLI_TRIGGER) || (text.startsWith(SESSION_TRIGGER) && text.contains(ROUTING_FOOTER))
}

internal fun withoutStatusFooter(text: String): String = text.trim().lines()
    .dropLastWhile { line -> line.isBlank() || FOOTER_PREFIXES.any { line.trimStart().startsWith(it) } }
    .joinToString("\n")
    .trim()

internal fun asksAQuestion(text: String): Boolean = text.split(WHITESPACE).any { word ->
    val scheme = word.indexOf(SCHEME_MARK)
    word.indices.any { at ->
        (word[at] == '?' || word[at] == '？') &&
            !(scheme in 0 until at && word.getOrNull(at + 1).isAsciiAlphanumeric())
    }
}

private fun Char?.isAsciiAlphanumeric(): Boolean =
    this != null && (this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9')

internal fun needsAttention(text: String): Boolean {
    val normal = text.replace('’', '\'')
    return ATTENTION_WORDS.any { normal.contains(it, ignoreCase = true) }
}

private fun showsImageLink(text: String): Boolean = text.split(WHITESPACE).any { word ->
    MarkdownParser.parseInline(word).mapNotNull { it.url }.any { url ->
        ChatUploadedFiles.isSupportedImageExtension(url.substringBefore('?').substringBefore('#').substringAfterLast('/'))
    }
}

internal fun hasRichContent(message: ChatHistoryMessage, text: String): Boolean {
    val richBlock = message.multibot?.blocks.orEmpty().any { block ->
        when (block) {
            is MultibotMessageBlock.Text -> false
            is MultibotMessageBlock.ToolUse -> block.diff != null || block.status.lowercase() in FAILED_TOOL_STATUSES
            is MultibotMessageBlock.Image,
            is MultibotMessageBlock.QuestionPrompt,
            is MultibotMessageBlock.Unknown,
            -> true
        }
    }
    return richBlock ||
        RICH_MARKS.any { it in text } ||
        text.lineSequence().any { it.trimStart().startsWith("|") } ||
        MarkdownParser.parse(text).any { it is MdBlock.Table } ||
        showsImageLink(text) ||
        ChatUploadedFiles.messageUploadedFiles(message).isNotEmpty()
}

internal fun isShortQuietUpdate(message: ChatHistoryMessage, text: String): Boolean {
    val body = withoutStatusFooter(text)
    return message.key.isNotEmpty() &&
        body.isNotEmpty() &&
        body.codePointCount(0, body.length) <= MAX_UPDATE_CHARS &&
        body.lines().count { it.isNotBlank() } <= MAX_UPDATE_LINES &&
        !asksAQuestion(text) &&
        !needsAttention(text) &&
        !hasRichContent(message, text)
}

internal fun foldableBackgroundReplyIds(messages: List<ChatHistoryMessage>, findHitIds: Set<String>): Set<String> {
    val foldable = mutableSetOf<String>()
    var supersededNext: String? = null
    var answersPerson = true
    var replied = true
    for (message in messages) {
        when (message.role) {
            "user" -> if (isBackgroundTriggerMessage(message)) {
                answersPerson = answersPerson && !replied
            } else {
                answersPerson = true
                replied = false
            }
            "assistant" -> {
                val text = messageProse(message) ?: continue
                replied = true
                supersededNext?.let { foldable += it }
                supersededNext = message.key.takeIf {
                    !answersPerson && it !in findHitIds && isShortQuietUpdate(message, text)
                }
            }
        }
    }
    return foldable
}

internal fun foldableVisibleIds(
    messages: List<ChatHistoryMessage>,
    visible: List<ChatHistoryMessage>,
    keepOpenIds: Set<String>,
): Set<String> {
    val foldable = foldableBackgroundReplyIds(messages, keepOpenIds)
    val newest = visible.lastOrNull { it.role == "assistant" && messageProse(it) != null } ?: return foldable
    return foldable - newest.key
}

internal fun foldedUpdatePreview(text: String): String = text.lineSequence()
    .map { line ->
        MarkdownParser.parseInline(line.trim().replace(LINE_MARKERS, "")).joinToString("") { it.text }.trim()
    }
    .firstOrNull { it.isNotEmpty() }
    ?.let(::oneLinePreview)
    .orEmpty()
