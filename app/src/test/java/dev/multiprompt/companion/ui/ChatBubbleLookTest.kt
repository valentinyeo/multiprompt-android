package dev.multiprompt.companion.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatBubbleLookTest {
    @Test
    fun darkBubbleGetsLighterTopAndOutline() {
        val look = chatBubbleLook(Color(0xFF1B1B1B))
        assertEquals(Color(0xFF232323), look.top)
        assertEquals(Color(0xFF1B1B1B), look.bottom)
        assertEquals(Color(0xFF272727), look.outline)
    }

    @Test
    fun readerBubblesAreFlatWithHairlineOutline() {
        assertEquals(ChatBubbleLook(ReaderCard, ReaderCard, ReaderOutline), chatBubbleLook(ReaderCard))
        assertEquals(ChatBubbleLook(ReaderUserCard, ReaderUserCard, ReaderOutline), chatBubbleLook(ReaderUserCard))
        assertEquals(Color(0xFF1A1A1A), chatBubbleLook(ReaderCard).bottom)
        assertEquals(Color(0xFF2B2B2B), chatBubbleLook(ReaderUserCard).bottom)
    }

    @Test
    fun dayBubblesAreFlatWarmStoneAndWhiteWithTheHairlineOutline() {
        assertEquals(ChatBubbleLook(ChatBubbleUserLight, ChatBubbleUserLight, AlabasterOutline), chatBubbleLook(ChatBubbleUserLight))
        assertEquals(ChatBubbleLook(ChatBubbleAgentLight, ChatBubbleAgentLight, AlabasterOutline), chatBubbleLook(ChatBubbleAgentLight))
        assertEquals(Color(0xFFE9E9E6), chatBubbleLook(ChatBubbleUserLight).bottom)
        assertEquals(Color(0xFFFFFFFF), chatBubbleLook(ChatBubbleAgentLight).bottom)
        assertTrue(chatBubbleLook(ChatBubbleUserLight).outline.luminance() < chatBubbleLook(ChatBubbleUserLight).bottom.luminance())
    }

    @Test
    fun agentAndUserBubblesBothDifferFromTheirOutline() {
        assertEquals(ReaderUserCard, ChatBubbleUserDark)
        assertEquals(ReaderCard, ChatBubbleAgentDark)
        listOf(ChatBubbleUserDark, ChatBubbleAgentDark).forEach {
            val look = chatBubbleLook(it)
            assertTrue(look.outline != look.bottom)
            assertEquals(it, look.top)
            assertEquals(it, look.bottom)
        }
        listOf(ChatBubbleUserLight, ChatBubbleAgentLight).forEach {
            val look = chatBubbleLook(it)
            assertEquals(it, look.top)
            assertEquals(it, look.bottom)
            assertEquals(AlabasterOutline, look.outline)
        }
    }
}
