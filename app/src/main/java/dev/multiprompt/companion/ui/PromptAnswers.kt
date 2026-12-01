package dev.multiprompt.companion.ui

import dev.multiprompt.companion.reader.ChatHistoryMessage
import dev.multiprompt.companion.reader.MultibotMessage
import dev.multiprompt.companion.reader.MultibotMessageBlock
import dev.multiprompt.companion.reader.MultibotPromptOption
import dev.multiprompt.companion.reader.MultibotPromptQuestion

object PromptAnswers {
    const val MAX_QUESTIONS = 4
    const val MAX_OPTIONS = 4

    data class Option(val index: Int, val label: String, val description: String)

    data class Question(val question: String, val header: String, val multiSelect: Boolean, val options: List<Option>)

    enum class Kind { Approval, Choice }

    data class Prompt(val promptId: String, val kind: Kind, val questions: List<Question>)

    private val ALLOW = Regex("^(allow|approve|accept|yes|confirm|proceed|run|ok)(\\b|$)", RegexOption.IGNORE_CASE)
    private val DENY = Regex("^(deny|decline|reject|cancel|no|stop|block|don't|do not)(\\b|$)", RegexOption.IGNORE_CASE)

    fun allowVerdict(label: String, description: String = ""): Boolean =
        ALLOW.containsMatchIn(label.trim()) || ALLOW.containsMatchIn(description.trim().take(24))

    fun denyVerdict(label: String, description: String = ""): Boolean =
        DENY.containsMatchIn(label.trim()) || DENY.containsMatchIn(description.trim().take(24))

    fun isApproval(option: Option): Boolean = allowVerdict(option.label, option.description) || denyVerdict(option.label, option.description)

    fun isApproval(question: Question): Boolean =
        question.header.contains("approval", ignoreCase = true) ||
            question.header.contains("permission", ignoreCase = true) ||
            question.options.all { isApproval(it) }

    fun convert(block: MultibotMessageBlock.QuestionPrompt): List<Question>? = convert(block.promptId, block.questions)

    fun convert(promptId: String, questions: List<MultibotPromptQuestion>): List<Question>? {
        if (promptId.isBlank() || questions.isEmpty() || questions.size > MAX_QUESTIONS) return null
        val converted = questions.map { question ->
            if (question.question.isBlank() || question.options.isEmpty() || question.options.size > MAX_OPTIONS) return null
            val options = question.options.mapIndexed { index, option ->
                if (option.label.isBlank()) return null
                Option(index, option.label.trim(), option.description.trim())
            }
            Question(question.question.trim(), question.header.trim(), question.multiSelect, options)
        }
        return converted
    }

    fun prompt(block: MultibotMessageBlock.QuestionPrompt): Prompt? {
        val questions = convert(block) ?: return null
        return Prompt(block.promptId, if (questions.all { isApproval(it) }) Kind.Approval else Kind.Choice, questions)
    }

    fun singleOptionReply(option: Option): String = "${option.index + 1}: ${option.label}"

    fun multiOptionReply(options: List<Option>): String? {
        if (options.isEmpty()) return null
        return options.sortedBy { it.index }.joinToString(", ") { "${it.index + 1}: ${it.label}" }
    }

    fun answer(question: Question, picked: Set<Int>): String? =
        question.options.filter { it.index in picked }.takeIf { it.isNotEmpty() }
            ?.let { if (question.multiSelect) multiOptionReply(it) else singleOptionReply(it.first()) }

    fun approvalReply(question: Question, allow: Boolean): String? = question.options
        .firstOrNull { if (allow) allowVerdict(it.label, it.description) else denyVerdict(it.label, it.description) }
        ?.let { singleOptionReply(it) }

    fun questionKey(promptId: String, index: Int): String = "$promptId#$index"
}

object LatestPrompt {
    fun liveMultibotMessage(messages: List<ChatHistoryMessage>): MultibotMessage? {
        val lastUser = messages.indexOfLast { it.role == "user" }
        return messages.drop(lastUser + 1).lastOrNull { it.role == "assistant" }?.multibot
            ?.takeIf { message -> message.blocks.any { it is MultibotMessageBlock.QuestionPrompt } }
    }
}

class PromptTapGuard {
    private val sent = HashSet<String>()

    fun submit(key: String, accept: Boolean = true): Boolean {
        if (!accept || !sent.add(key)) return false
        return true
    }

    fun answered(key: String): Boolean = key in sent

    fun unmark(key: String) {
        sent.remove(key)
    }
}
