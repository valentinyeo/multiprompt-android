package dev.multiprompt.companion.ui

import dev.multiprompt.companion.reader.ChatMention
import dev.multiprompt.companion.reader.ChatSessionLink
import dev.multiprompt.companion.reader.MentionChat
import dev.multiprompt.companion.reader.SessionNameSpan

object LiveMention {
    fun visible(text: String): String = ChatMention.visible(text)

    fun spans(text: String, chats: List<MentionChat>): List<SessionNameSpan> = ChatSessionLink.spans(text, chats)

    fun badgeColor(sunlight: Boolean) = if (sunlight) SlateAccentBlueLight else SlateAccentBlue
}
