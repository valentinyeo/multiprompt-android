package dev.multiprompt.companion.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import dev.multiprompt.companion.reader.ChatSessionLink
import dev.multiprompt.companion.reader.MentionChat
import dev.multiprompt.companion.reader.SessionNameSpan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownSessionLinkTest {
    private val chats = listOf(MentionChat("HT Product Lead", "live-product-5511"))

    private fun chatRuns(text: String, codeColor: Color = Color.Black, mentionChats: List<MentionChat> = chats) =
        markdownChatAnnotated(
            MarkdownParser.parseInline(text),
            Color.Gray,
            codeColor,
            Color.DarkGray,
            FontFamily.Monospace,
            mentionChats,
            {},
            null,
        )

    @Test fun assistantReplyTextGetsOneMentionSlotForItsSession() {
        val rendered = chatRuns("Check with HT Product Lead before merging.")
        assertEquals("Check with HT Product Lead before merging.", rendered.marked.text)
        assertEquals(1, rendered.mentions.size)
        val slot = rendered.mentions.single()
        assertEquals("HT Product Lead", slot.label)
        assertEquals("live-product-5511", slot.session)
        val annotations = rendered.marked.getStringAnnotations(0, rendered.marked.length)
        assertEquals(1, annotations.size)
        assertEquals("androidx.compose.foundation.text.inlineContent", annotations.single().tag)
        assertEquals(slot.slot, annotations.single().item)
    }

    @Test fun inlineCodeReplyLeavesSessionNamesPlain() {
        val rendered = chatRuns("Use `HT Product Lead` in the title.")
        assertTrue(rendered.mentions.isEmpty())
        assertEquals("Use HT Product Lead in the title.", rendered.marked.text)
    }

    @Test fun unknownNamesStayPlainInMarkdown() {
        val rendered = chatRuns("Ping Missing Chat when ready.")
        assertTrue(rendered.mentions.isEmpty())
        assertEquals("Ping Missing Chat when ready.", rendered.marked.text)
    }

    @Test fun inlineCodeKeepsSlateColourAndMonospace() {
        val rendered = chatRuns("Use `slate` here.", codeColor = SlateInlineCode)
        val styles = rendered.marked.spanStyles.filter { it.start == 4 && it.end == 9 }
        assertTrue(styles.any { it.item.color == SlateInlineCode })
        assertTrue(styles.any { it.item.background == Color.DarkGray })
        assertTrue(styles.any { it.item.fontFamily == FontFamily.Monospace })
    }

    private fun willTrace(text: String) = chatRuns(LiveMention.visible(text))

    @Test fun aWireMentionWithASessionIdResolvesToOneMentionSlot() {
        val rendered = willTrace("Check with @HT Product Lead{live-product-5511} before merging.")
        assertEquals("Check with @HT Product Lead before merging.", rendered.marked.text)
        val slot = rendered.mentions.single()
        assertEquals("@HT Product Lead", slot.label)
        assertEquals("live-product-5511", slot.session)
    }

    @Test fun aWireMentionResolvesThroughTheWholeRenderPipeline() {
        val shown = LiveMention.visible("Ask @HT Product Lead{live-product-5511} now.")
        assertEquals(
            listOf(SessionNameSpan(4, 20, "live-product-5511")),
            ChatSessionLink.spans(shown, chats),
        )
        assertEquals("@HT Product Lead", shown.substring(4, 20))
    }

    @Test fun aTableCellCarriesItsOwnMentionSlot() {
        val table = MarkdownParser.parse(
            LiveMention.visible("| Owner | Target |\n| --- | --- |\n| @HT Product Lead{live-product-5511} | done |"),
        ).filterIsInstance<MdBlock.Table>().single()
        val rendered = markdownChatAnnotated(
            table.rows.single().first(),
            Color.Gray,
            Color.Black,
            Color.DarkGray,
            FontFamily.Monospace,
            chats,
            {},
            null,
        )
        val slot = rendered.mentions.single()
        assertEquals("@HT Product Lead", slot.label)
        assertEquals("live-product-5511", slot.session)
        assertEquals("@HT Product Lead", rendered.marked.text)
    }

    @Test fun renderedQuoteDropsChevrons() {
        assertEquals(
            "First line\n\nSecond line",
            ReplyQuote.rendered("> First line\n>\n> Second line"),
        )
        assertEquals("no quote here", ReplyQuote.rendered("no quote here"))
    }
}
