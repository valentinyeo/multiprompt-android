package dev.multiprompt.companion.voicecall

enum class VoiceCallPhase {
    OFF,
    LISTENING,
    THINKING,
    SPEAKING,
    ;

    val isActive: Boolean get() = this != OFF

    fun start(): VoiceCallPhase = if (this == OFF) LISTENING else this

    fun startThinking(): VoiceCallPhase = if (this == LISTENING) THINKING else this

    fun startSpeaking(): VoiceCallPhase = if (this == THINKING) SPEAKING else this

    fun bargeIn(): VoiceCallPhase = if (this == SPEAKING) LISTENING else this

    fun finishSpeaking(): VoiceCallPhase = if (this == SPEAKING) LISTENING else this

    fun end(): VoiceCallPhase = OFF
}

enum class VoiceSpeed(val id: String, val label: String, val queryValue: String) {
    S100("s100", "1x", "1.0"),
    S125("s125", "1.25x", "1.25"),
    S140("s140", "1.4x", "1.4"),
    S150("s150", "1.5x", "1.5"),
    ;

    fun next(): VoiceSpeed = entries[(ordinal + 1) % entries.size]

    companion object {
        fun fromId(raw: String?): VoiceSpeed = entries.firstOrNull { it.id == raw } ?: S100
    }
}

enum class VoiceTurnPace(
    val id: String,
    val label: String,
    val baseSilenceMs: Long,
    val extendedSilenceMs: Long,
) {
    SNAPPY("snappy", "Snappy", 750L, 1_050L),
    BALANCED("balanced", "Balanced", CALL_SILENCE_END_MS.toLong(), 1_650L),
    PATIENT("patient", "Patient", 1_700L, 2_300L),
    ;

    fun next(): VoiceTurnPace = entries[(ordinal + 1) % entries.size]

    fun silenceEndMs(speechMs: Long): Long =
        if (speechMs < CALL_EXTENDED_SPEECH_MS) baseSilenceMs else extendedSilenceMs

    companion object {
        fun fromId(raw: String?): VoiceTurnPace = entries.firstOrNull { it.id == raw } ?: BALANCED
    }
}

enum class VoiceAgentModel(
    val id: String,
    val label: String,
    val wireModel: String,
    val wireEffort: String,
) {
    OPUS_MEDIUM("opus_medium", "Opus 5.6 Medium", "opus", "medium"),
    SONNET_LOW("sonnet_low", "Sonnet 5.6 Low", "sonnet", "low"),
    ;

    fun next(): VoiceAgentModel = entries[(ordinal + 1) % entries.size]

    companion object {
        val DEFAULT: VoiceAgentModel = OPUS_MEDIUM

        fun fromId(raw: String?): VoiceAgentModel = entries.firstOrNull { it.id == raw } ?: DEFAULT
    }
}

enum class VoiceTurnRole {
    USER,
    AGENT,
    SYSTEM,
}

data class VoiceCallTurn(val role: VoiceTurnRole, val text: String, val sessionTitle: String? = null)

sealed interface VoiceCallAction {
    data class SendToSession(val sessionId: String, val text: String) : VoiceCallAction
    data class SwitchSession(val sessionId: String) : VoiceCallAction
    data class HandoffToMain(val summary: String) : VoiceCallAction
}

data class ParsedVoiceReply(
    val spoken: String,
    val actions: List<VoiceCallAction>,
    val waitForUser: Boolean = false,
)

private const val WAIT_MARKER = "[[WAIT]]"
private val BREAK_OFF_MARKS = listOf("...", "…", ",", "—", "–", "-")
private val FILLER_WORDS = setOf("um", "uh", "uhh", "umm", "hmm", "hm", "er", "erm", "like", "well")
private val CONTINUATION_WORDS = setOf(
    "and", "or", "but", "so", "because", "if", "when", "while", "although", "though", "that",
    "which", "who", "where", "with", "for", "to", "of", "in", "on", "at", "about", "like", "um",
    "uh", "uhh", "umm", "well", "then", "also",
)

fun isPureFiller(text: String): Boolean {
    val words = lowerWords(text)
    return words.size in 1..2 && words.all { it in FILLER_WORDS }
}

fun looksIncompleteUtterance(text: String): Boolean {
    if (isPureFiller(text)) return true
    val trimmed = text.trim()
    if (trimmed.endsWith("?") || trimmed.endsWith("!")) return false
    return BREAK_OFF_MARKS.any { trimmed.endsWith(it) } || lowerWords(trimmed).lastOrNull() in CONTINUATION_WORDS
}

fun stitchContinuation(previous: String, next: String): String {
    var first = previous.trim()
    val second = next.trim()
    if (second.isEmpty()) return first
    while (true) {
        val mark = BREAK_OFF_MARKS.firstOrNull { first.endsWith(it) } ?: break
        first = first.removeSuffix(mark).trimEnd()
    }
    return if (first.isEmpty()) second else "$first $second"
}

data class VoiceSessionContext(
    val id: String,
    val title: String,
    val working: Boolean,
    val unread: Boolean,
    val recentMessages: List<Pair<String, String>> = emptyList(),
    val attachedImages: List<String> = emptyList(),
)

object VoiceCallPrompt {
    const val SPEECH_MAX_CHARS = 600

    private val TOOL_NAMES = listOf(
        "Bash", "Read", "Write", "Edit", "MultiEdit", "Glob", "Grep", "LS", "Task",
        "WebFetch", "WebSearch", "NotebookEdit", "TodoWrite", "TodoRead", "BashOutput", "KillShell",
    )

    private fun sessionStatus(session: VoiceSessionContext): String = when {
        session.working && session.unread -> "working, unread"
        session.working -> "working"
        session.unread -> "unread"
        else -> "idle"
    }

    fun buildPrompt(
        target: VoiceSessionContext,
        otherSessions: List<VoiceSessionContext>,
        callHistory: List<VoiceCallTurn>,
        userUtterance: String,
    ): String = buildString {
        appendLine("You are the fast voice layer for Multibot during a live voice call.")
        appendLine("Reply in 1-3 short plain spoken sentences.")
        appendLine("Do not use markdown, bullet lists, file paths, or code blocks.")
        appendLine(
            "You have strictly read-only file and search tools (Read, Grep, Glob) in the target session's project folder."
        )
        appendLine(
            "Use them to inspect files, code, docs, or configs and answer questions yourself instead of handing them off."
        )
        appendLine(
            "When screenshots from the main chat are attached, look at them directly and answer questions about what they show."
        )
        appendLine()
        appendLine("Target session: \"${target.title.trim()}\" (id: ${target.id.trim()}) - ${sessionStatus(target)}.")
        if (target.recentMessages.isEmpty()) {
            appendLine("Recent messages in target session: none.")
            appendLine()
        } else {
            appendLine("Recent messages in target session:")
            for ((role, text) in target.recentMessages) appendLine("- ${role.trim()}: ${text.trim()}")
            appendLine()
        }
        if (target.attachedImages.isNotEmpty()) {
            appendLine(
                "Attached screenshots from the main chat (shown in order above): ${target.attachedImages.joinToString("; ")}."
            )
            appendLine()
        }
        if (otherSessions.isEmpty()) {
            appendLine("Other sessions: none.")
            appendLine()
        } else {
            appendLine("Other sessions the user can switch to or message:")
            for (session in otherSessions) {
                appendLine("- \"${session.title.trim()}\" (id: ${session.id.trim()}) - ${sessionStatus(session)}")
            }
            appendLine()
        }
        if (callHistory.isEmpty()) {
            appendLine("Call history: none.")
            appendLine()
        } else {
            appendLine("Call history:")
            for (turn in callHistory) {
                val role = when (turn.role) {
                    VoiceTurnRole.USER -> "User"
                    VoiceTurnRole.AGENT -> "Agent"
                    VoiceTurnRole.SYSTEM -> "System"
                }
                appendLine("$role: ${turn.text.trim()}")
            }
            appendLine()
        }
        appendLine("You may append at most one structured action line after your spoken reply, only when the user asks for it:")
        appendLine("ACTION: SEND_TO_SESSION <session_id> | <message>")
        appendLine("ACTION: SWITCH_SESSION <session_id>")
        appendLine("ACTION: HANDOFF_TO_MAIN | <summary>")
        appendLine(
            "Hand work to the target session with SEND_TO_SESSION only when the user wants to edit code, " +
                "run commands or builds, create commits or pull requests, or start multi-step work."
        )
        appendLine("You cannot do that work yourself, so never claim you did it.")
        appendLine("Messaging or switching to another session is fine when the user asks for it.")
        appendLine("Do not emit an action line otherwise.")
        appendLine(
            "If the user's transcript clearly stopped mid-sentence and they seem to be thinking, reply with only " +
                "$WAIT_MARKER so the call stays quiet and listens for the rest of their thought."
        )
        appendLine()
        append("User: ${userUtterance.trim()}\nAssistant: ")
    }

    fun parseReply(raw: String): ParsedVoiceReply {
        val spokenLines = mutableListOf<String>()
        val actions = mutableListOf<VoiceCallAction>()
        var waitForUser = false
        for (line in raw.lineSequence()) {
            val rest = stripActionPrefix(line.trim())
            if (rest != null) {
                parseAction(rest)?.let { actions.add(it) }
                continue
            }
            if (line.contains(WAIT_MARKER)) waitForUser = true
            spokenLines.add(line.replace(WAIT_MARKER, ""))
        }
        return ParsedVoiceReply(prepareForSpeech(spokenLines.joinToString("\n")), actions, waitForUser)
    }

    private fun stripActionPrefix(line: String): String? {
        if (line.length < 7) return null
        if (!line.substring(0, 7).equals("ACTION:", ignoreCase = true)) return null
        return line.substring(7).trim()
    }

    private fun parseAction(rest: String): VoiceCallAction? {
        val trimmed = rest.trim()
        if (trimmed.isEmpty()) return null
        val split = trimmed.indexOfFirst { it.isWhitespace() || it == '|' }
        val index = if (split < 0) trimmed.length else split
        val command = trimmed.substring(0, index)
        val args = trimmed.substring(index).trim()
        return when {
            command.equals("SEND_TO_SESSION", ignoreCase = true) -> {
                val bar = args.indexOf('|')
                if (bar < 0) {
                    null
                } else {
                    val sessionId = args.substring(0, bar).trim()
                    val message = args.substring(bar + 1).trim()
                    if (sessionId.isEmpty() || message.isEmpty()) null
                    else VoiceCallAction.SendToSession(sessionId, message)
                }
            }
            command.equals("SWITCH_SESSION", ignoreCase = true) -> {
                val sessionId = args.trim()
                if (sessionId.isEmpty() || sessionId.contains('|')) null else VoiceCallAction.SwitchSession(sessionId)
            }
            command.equals("HANDOFF_TO_MAIN", ignoreCase = true) -> {
                val summary = (if (args.startsWith("|")) args.substring(1) else args).trim()
                if (summary.isEmpty()) null else VoiceCallAction.HandoffToMain(summary)
            }
            else -> null
        }
    }

    fun formatCallHandoff(targetTitle: String, turns: List<VoiceCallTurn>): String? {
        val hasUser = turns.any { it.role == VoiceTurnRole.USER && collapseWhitespace(it.text).isNotEmpty() }
        if (!hasUser) return null
        val sentences = mutableListOf<String>()
        val title = collapseWhitespace(targetTitle)
        if (title.isNotEmpty()) sentences.add("Topic: $title")
        for (turn in turns) {
            val text = collapseWhitespace(turn.text)
            if (text.isEmpty()) continue
            when (turn.role) {
                VoiceTurnRole.USER -> sentences.add("User asked: $text")
                VoiceTurnRole.AGENT -> sentences.add("Agent confirmed: $text")
                VoiceTurnRole.SYSTEM -> {}
            }
        }
        val summary = StringBuilder("From our call: ")
        var first = true
        for (sentence in sentences) {
            if (!first) {
                if (!(summary.endsWith(".") || summary.endsWith("!") || summary.endsWith("?"))) summary.append('.')
                summary.append(' ')
            }
            summary.append(sentence)
            first = false
        }
        return summary.toString()
    }

    fun prepareForSpeech(raw: String): String {
        val lines = mutableListOf<String>()
        for (line in stripCodeFences(raw)) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || isToolCallLine(trimmed)) continue
            val head = trimMarkdownPrefix(trimmed)
            var cleaned = stripMarkdownLinks(head)
            cleaned = stripRawUrls(cleaned)
            cleaned = cleaned.replace("**", "").replace("__", "")
            cleaned = cleaned.filterNot { it == '*' || it == '`' }
            if (cleaned.trim().isNotEmpty()) lines.add(cleaned)
        }
        val collapsed = collapseWhitespace(lines.joinToString(" "))
        return capSpokenLength(collapsed, SPEECH_MAX_CHARS)
    }

    private fun stripCodeFences(raw: String): List<String> {
        val out = mutableListOf<String>()
        var inFence = false
        for (line in raw.lineSequence()) {
            if (line.trimStart().startsWith("```")) {
                inFence = !inFence
                continue
            }
            if (!inFence) out.add(stripInlineTripleBackticks(line))
        }
        return out
    }

    private fun stripInlineTripleBackticks(text: String): String {
        val result = StringBuilder()
        var rest = text
        while (true) {
            val start = rest.indexOf("```")
            if (start < 0) break
            result.append(rest, 0, start)
            val after = rest.substring(start + 3)
            val end = after.indexOf("```")
            if (end >= 0) {
                rest = after.substring(end + 3)
            } else {
                rest = ""
                break
            }
        }
        result.append(rest)
        return result.toString()
    }

    private fun isToolCallLine(line: String): Boolean {
        val paren = line.indexOf('(')
        if (paren < 0) return false
        val name = line.substring(0, paren).trim()
        if (name.isEmpty()) return false
        val known = TOOL_NAMES.any { it.equals(name, ignoreCase = true) }
        return known && line.substring(paren).contains(')')
    }

    private fun trimMarkdownPrefix(line: String): String {
        var current = line.trimStart()
        if (current.startsWith("#")) current = current.trimStart('#').trimStart()
        val text = current.trimStart()
        for (marker in listOf("- ", "* ", "+ ", "• ")) {
            if (text.startsWith(marker)) return text.substring(marker.length).trimStart()
        }
        var digits = 0
        while (digits < text.length && text[digits] in '0'..'9') digits++
        if (digits > 0 && digits + 1 < text.length && (text[digits] == '.' || text[digits] == ')') && text[digits + 1].isWhitespace()) {
            return text.substring(digits + 2).trimStart()
        }
        return text
    }

    private fun stripMarkdownLinks(text: String): String {
        val result = StringBuilder()
        var rest = text
        while (true) {
            val open = rest.indexOf('[')
            if (open < 0) {
                result.append(rest)
                return result.toString()
            }
            val closeRel = rest.substring(open + 1).indexOf(']')
            if (closeRel < 0) {
                result.append(rest)
                return result.toString()
            }
            val close = open + 1 + closeRel
            val after = rest.substring(close + 1)
            if (after.startsWith("(")) {
                val afterParen = after.substring(1)
                val endRel = afterParen.indexOf(')')
                if (endRel >= 0) {
                    val label = rest.substring(open + 1, close)
                    result.append(rest, 0, open)
                    if (result.endsWith("!")) result.setLength(result.length - 1)
                    result.append(label)
                    rest = afterParen.substring(endRel + 1)
                    continue
                }
            }
            result.append(rest, 0, close + 1)
            rest = rest.substring(close + 1)
        }
    }

    private fun stripRawUrls(text: String): String {
        val out = StringBuilder()
        var rest = text
        while (true) {
            val next = listOf("https://", "http://", "www.")
                .map { rest.indexOf(it) }
                .filter { it >= 0 }
                .minOrNull()
            if (next == null) {
                out.append(rest)
                return out.toString()
            }
            out.append(rest, 0, next)
            val tail = rest.substring(next)
            var end = tail.indexOfFirst { ch ->
                ch.isWhitespace() || ch == '"' || ch == '\'' || ch == ')' || ch == ']' ||
                    ch == '>' || ch == '<' || ch == ',' || ch == ';'
            }
            if (end < 0) end = tail.length
            while (end > 0) {
                val ch = tail[end - 1]
                if (ch == '.' || ch == ',' || ch == ';' || ch == ':' || ch == '!' || ch == '?') end -= 1 else break
            }
            if (end == 0) {
                val step = minOf(next + 1, rest.length)
                out.append(rest.substring(next, step))
                rest = rest.substring(step)
            } else {
                rest = rest.substring(next + end)
            }
        }
    }

    private fun collapseWhitespace(input: String): String {
        val out = StringBuilder(input.length)
        var pendingSpace = false
        for (ch in input) {
            if (ch.isWhitespace()) {
                pendingSpace = out.isNotEmpty()
                continue
            }
            if (pendingSpace && ch !in ".,;:!?)]}") out.append(' ')
            pendingSpace = false
            out.append(ch)
        }
        return out.toString()
    }

    private fun capSpokenLength(text: String, maxChars: Int): String {
        if (text.length <= maxChars) return text
        var end = 0
        var lastSentenceEnd = -1
        var lastSpaceEnd = -1
        var count = 0
        for ((index, ch) in text.withIndex()) {
            if (count >= maxChars) break
            end = index + 1
            if (ch == '.' || ch == '!' || ch == '?') {
                lastSentenceEnd = end
            } else if (ch.isWhitespace()) {
                lastSpaceEnd = index
            }
            count++
        }
        if (lastSentenceEnd >= 0) {
            val candidate = text.substring(0, lastSentenceEnd).trimEnd()
            if (candidate.isNotEmpty()) return candidate
        }
        if (lastSpaceEnd >= 0) {
            val candidate = text.substring(0, lastSpaceEnd).trimEnd()
            if (candidate.isNotEmpty()) return candidate
        }
        return text.substring(0, end).trimEnd()
    }
}
