package dev.multiprompt.companion.notify

import dev.multiprompt.companion.reader.ChatHistory
import java.text.BreakIterator
import java.util.Locale

object ReplyNotificationPolicy {
    const val APPROVAL = "Waiting for your approval"
    const val ATTENTION = "Needs your attention"
    const val NOTIFY_ESCALATION = "notify"

    fun text(history: ChatHistory): String? {
        val question = history.pendingQuestions.firstOrNull()?.title
        val message = history.messages.lastOrNull()
        val reply = question ?: message?.takeIf { it.role == "assistant" }?.text ?: return null
        return sentence(reply)
    }

    fun urgentText(waitingForPermission: Boolean, escalation: String?, history: ChatHistory?): String? = when {
        waitingForPermission -> approvalText(history) ?: APPROVAL
        escalation == NOTIFY_ESCALATION -> history?.let(::text) ?: ATTENTION
        else -> null
    }

    private fun approvalText(history: ChatHistory?): String? {
        val prompt = history?.pendingQuestions?.firstOrNull() ?: return null
        val detail = prompt.title.trim().ifEmpty { return null }
        return "$APPROVAL: $detail"
    }

    private fun sentence(reply: String): String? {
        val text = reply.trim().replace(Regex("\\s+"), " ")
        if (text.isEmpty() || text.startsWith("/")) return null
        val sentences = BreakIterator.getSentenceInstance(Locale.ENGLISH)
        sentences.setText(text)
        return text.substring(0, sentences.next().takeUnless { it == BreakIterator.DONE } ?: text.length).trim()
    }

    data class Plan(val notify: List<String>, val cancel: Set<String>)

    fun plan(
        baselined: Boolean,
        replied: Set<String>,
        current: Map<String, Int>,
        frontKey: String?,
        active: Set<String>,
        favorites: Set<String>,
        urgentKeys: Set<String> = emptySet(),
    ): Plan {
        val urgent = urgentKeys - setOfNotNull(frontKey)
        val cancel = active.filterTo(linkedSetOf()) { key ->
            val unreadFavorite = key in favorites && (current[key] ?: 0) > 0
            key == frontKey || !(unreadFavorite || key in urgent)
        }
        if (!baselined) return Plan(emptyList(), cancel)
        val repliedFavorites = replied.filter { key ->
            key in favorites && key != frontKey && (current[key] ?: 0) > 0
        }
        val notify = (repliedFavorites + urgent).distinct().sorted()
        return Plan(notify, cancel)
    }

    fun urgencyKey(
        waitingForPermission: Boolean,
        escalation: String?,
        muted: Boolean,
        inboxExcluded: Boolean,
        dissolved: Boolean,
        hibernating: Boolean,
    ): Boolean = (waitingForPermission || escalation == NOTIFY_ESCALATION) &&
        !muted && !inboxExcluded && !dissolved && !hibernating
}
