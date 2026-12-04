package dev.multiprompt.companion.ui

import dev.multiprompt.companion.reader.ChatHistoryMessage
import dev.multiprompt.companion.reader.MultibotMessage
import dev.multiprompt.companion.reader.MultibotProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SelectionQuoteAndLinkTest {
    private fun local(role: String, text: String, key: String) =
        ChatHistoryMessage(key = key, role = role, text = text, timestamp = "", offset = 0, end = 1)

    private fun server(role: String, text: String, id: String, quoted: String? = null) = ChatHistoryMessage(
        key = id,
        role = role,
        text = text,
        timestamp = "",
        offset = 0,
        end = 1,
        multibot = MultibotMessage(id, role, text, quotedMessageId = quoted),
    )

    @Test
    fun protocolDecodesQuotedMessageIdAndDefaultsToNull() {
        val history = MultibotProtocol.decodeEvent(
            """{"event":"history","session_id":"s1","messages":[{"id":"m-2","role":"assistant","text":"answer","quoted_message_id":"m-1"},{"id":"m-3","role":"assistant","text":"plain"}]}""",
        ) as MultibotProtocol.Event.History
        assertEquals("m-1", history.messages.first().quotedMessageId)
        assertNull(history.messages.last().quotedMessageId)
    }

    @Test
    fun sourceIndexPrefersTheQuotedIdOverTextMatching() {
        val messages = listOf(
            server("user", "Fix checkout now", "m-1"),
            server("user", "Fix checkout now", "m-2"),
            server("assistant", "Done", "m-3", quoted = "m-1"),
        )
        val quoted = ReplyQuote.quote("Fix checkout now")
        assertEquals(0, ReplyQuote.sourceIndex(messages, 2, "m-1", quoted))
        assertEquals(1, ReplyQuote.sourceIndex(messages, 2, "m-2", quoted))
    }

    @Test
    fun sourceIndexFallsBackToTextWhenTheIdIsMissingOrAbsent() {
        val messages = listOf(
            local("user", "Fix checkout now", "k1"),
            local("user", "Later", "k2"),
            local("assistant", "Done", "k3"),
        )
        val quoted = ReplyQuote.quote("Fix checkout now")
        assertEquals(0, ReplyQuote.sourceIndex(messages, 2, null, quoted))
        assertEquals(0, ReplyQuote.sourceIndex(messages, 2, "gone", quoted))
        assertNull(ReplyQuote.sourceIndex(messages, 2, "gone", ReplyQuote.quote("Never said")))
    }

    @Test
    fun sourceIndexKeepsTheStringOverloadBehaviour() {
        val texts = listOf("Fix checkout", "Other", "> Fix checkout")
        assertEquals(0, ReplyQuote.sourceIndex(texts, 3, ReplyQuote.quote("Fix checkout")))
        assertNull(ReplyQuote.sourceIndex(listOf("Other"), 1, ReplyQuote.quote("Fix checkout")))
    }

    @Test
    fun sourceIndexStopsBeforeTheReplyingMessage() {
        val messages = listOf(server("assistant", "Original", "m-1"), server("user", "Reply", "m-2", quoted = "m-1"))
        assertNull(ReplyQuote.sourceIndex(messages, 0, "m-1", ReplyQuote.quote("Original")))
        assertNull(ReplyQuote.sourceIndex(messages, 1, "m-2", ReplyQuote.quote("Reply")))
        assertEquals(0, ReplyQuote.sourceIndex(messages, 1, "m-1", ReplyQuote.quote("Original")))
    }

    @Test
    fun selectedSnippetQuotesOnlyTheChosenLines() {
        val message = "First line\nSecond line with detail\nThird line"
        val snippet = ReplyQuote.snippet("Second line with detail", message)
        assertEquals("> Second line with detail", snippet)
        assertEquals("> Second line with detail\n\nhello", ReplyQuote.compose("Second line with detail", "hello"))
        assertEquals("Second line with detail", ReplyQuote.rendered(snippet!!))
    }

    @Test
    fun wholeMessageSelectionFallsBackToARegularReply() {
        val message = "First line\nSecond line"
        assertNull(ReplyQuote.snippet(message, message))
        assertNull(ReplyQuote.snippet("   \n ", message))
        assertNull(ReplyQuote.snippet("", message))
    }

    @Test
    fun longSnippetKeepsTheSameTenLineTruncation() {
        val selected = (1..14).joinToString("\n") { "Line $it" }
        val quoted = ReplyQuote.snippet(selected, "unrelated message")
        assertTrue(quoted != null)
        assertEquals(11, quoted!!.lines().size)
        assertTrue(quoted.endsWith("> …"))
    }
}
