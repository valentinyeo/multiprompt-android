package dev.multiprompt.companion.reader

import dev.multiprompt.companion.model.TmuxSession
import dev.multiprompt.companion.skills.NativeSkill

data class ForkCommand(val title: String?)

object MultibotFork {
    const val NO_CHAT = "Open an agent chat before forking it."
    const val SHELL = "Shell sessions cannot be forked."
    const val EMPTY = "This chat has no messages to fork yet."
    const val FORKING = "Forking chat…"
    const val FAILED = "Could not fork chat"
    const val DESCRIPTION = "Fork a fresh chat from the last reply without touching this session"
    private const val NAME = "fork"

    fun supports(session: TmuxSession): Boolean = session.isMultibot && session.multibotAgent != "shell"

    fun parseCommand(input: String): ForkCommand? {
        val trimmed = input.trim()
        if (!trimmed.startsWith("/$NAME")) return null
        val rest = trimmed.removePrefix("/$NAME")
        if (rest.isNotEmpty() && !rest.first().isWhitespace()) return null
        return ForkCommand(rest.trim().takeIf { it.isNotEmpty() })
    }

    fun withCommand(skills: List<NativeSkill>): List<NativeSkill> =
        skills.filterNot { it.name.equals(NAME, ignoreCase = true) && it.trigger.ifEmpty { "/" } == "/" } +
            NativeSkill(NAME, DESCRIPTION)

    fun forkContext(messages: List<ChatHistoryMessage>, busy: Boolean): MultibotHandoverContext {
        val saved = messages.filterNot(::unsent)
        val turns = saved
            .filter { it.role == "user" || it.role == "assistant" }
            .map { it.multibot ?: MultibotMessage(it.key, it.role, it.text) }
        val lastUser = turns.indexOfLast { it.role == "user" }
        val lastTurnAnswered = lastUser >= 0 && turns.drop(lastUser + 1).any(::finishedReply)
        val lastTurnRunning = busy && lastUser >= 0 && (saved.size == messages.size || !lastTurnAnswered)
        val earlier = if (lastTurnRunning) turns.take(lastUser) else turns
        val finished = if (earlier.any { it.role == "assistant" }) earlier else turns
        val lastReply = finished.indexOfLast { it.role == "assistant" && visibleText(it).isNotBlank() }
        return MultibotHandoverContext.fromMessages(if (lastReply < 0) finished else finished.take(lastReply + 1))
    }

    private fun unsent(message: ChatHistoryMessage): Boolean =
        message.pending || MessageIdentity.unsaved(message.key) ||
            message.delivery == ChatHistory.NOT_SENT || message.delivery == PendingPrompts.WAITING_LABEL

    private fun finishedReply(message: MultibotMessage): Boolean =
        visibleText(message).isNotBlank() && message.blocks.none { it is MultibotMessageBlock.ToolUse }

    private fun visibleText(message: MultibotMessage): String = message.text.ifBlank {
        message.blocks.filterIsInstance<MultibotMessageBlock.Text>().joinToString("\n") { it.text }
    }
}
