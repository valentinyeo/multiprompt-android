package dev.multiprompt.companion.reader

import dev.multiprompt.companion.skills.NativeSkill
import dev.multiprompt.companion.skills.NativeSkills
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MultibotForkTest {
    private fun message(id: String, role: String, text: String = id, blocks: List<MultibotMessageBlock> = emptyList()) =
        ChatHistoryMessage(
            key = "@multibot:h:s:$id", role = role, text = text, timestamp = "", offset = 0, end = 0,
            requestId = id, multibot = MultibotMessage(id, role, text, blocks = blocks),
        )

    private val ask = message("ask", "user")
    private val answer = message("answer", "assistant")
    private val next = message("next", "user")
    private val partial = message("partial", "assistant")

    private fun turns(vararg messages: ChatHistoryMessage, busy: Boolean = false) =
        MultibotFork.forkContext(messages.toList(), busy).turns.map { it.text }

    @Test fun onlyAWholeForkCommandIsAFork() {
        assertEquals(ForkCommand(null), MultibotFork.parseCommand("/fork"))
        assertEquals(ForkCommand(null), MultibotFork.parseCommand("  /fork  "))
        assertEquals(ForkCommand("Try Sonnet"), MultibotFork.parseCommand("/fork Try Sonnet "))
        for (text in listOf("/forked", "/fork-now", "hello /fork", "fork", "")) {
            assertNull(text, MultibotFork.parseCommand(text))
        }
    }

    @Test fun theForkEndsAtTheLastReply() {
        assertEquals(listOf("ask", "answer"), turns(ask, answer))
        assertEquals(listOf("ask", "answer"), turns(ask, answer, next))
        assertEquals(listOf("ask", "answer"), turns(ask, message("note", "system"), answer, next))
        assertEquals(listOf("ask", "next"), turns(ask, next))
        assertEquals(emptyList<String>(), turns())
    }

    @Test fun repliesHeldOnlyInBlocksCountButTextlessOnesDoNot() {
        val inBlocks = message("blocks", "assistant", "", listOf(MultibotMessageBlock.Text("From blocks")))
        val textless = message("textless", "assistant", "", listOf(MultibotMessageBlock.Unknown("thinking", "{}")))
            .copy(text = "[thinking]")
        assertEquals(listOf("ask", "From blocks"), turns(ask, inBlocks, next, textless))
    }

    @Test fun messagesTheServerNeverConfirmedAreLeftOut() {
        val unsent = listOf(
            next.copy(pending = true),
            next.copy(key = "@local:1"),
            next.copy(delivery = ChatHistory.NOT_SENT),
            next.copy(delivery = PendingPrompts.WAITING_LABEL),
        )
        for (message in unsent) assertEquals(listOf("ask", "answer", "partial"), turns(ask, answer, message, partial))
    }

    @Test fun aRunningTurnIsLeftOutOnceThereIsAnEarlierReply() {
        assertEquals(listOf("ask", "answer"), turns(ask, answer, next, partial, busy = true))
        assertEquals(listOf("ask", "answer", "next", "partial"), turns(ask, answer, next, partial))
        assertEquals(listOf("ask", "partial"), turns(ask, partial, busy = true))
    }

    @Test fun aFinishedReplySurvivesWhenTheRunningTurnIsStillUnsent() {
        val unsent = message("unsent", "user").copy(pending = true)
        assertEquals(listOf("ask", "answer", "next", "partial"), turns(ask, answer, next, partial, unsent, busy = true))
    }

    @Test fun theSlashPickerOffersForkOnceAndNeverInTheTerminal() {
        val catalogs = listOf(
            emptyList(),
            listOf(NativeSkill("compact", "Compact")),
            listOf(NativeSkill("fork", "Fork current conversation", opensInTerminal = true), NativeSkill("compact", "Compact")),
        )
        for (catalog in catalogs) {
            val menu = NativeSkills.menu(MultibotFork.withCommand(catalog), "fork", includeBuiltin = false)
            assertEquals(listOf(NativeSkill("fork", MultibotFork.DESCRIPTION)), menu)
        }
        val merged = MultibotFork.withCommand(catalogs.last())
        assertTrue(merged.any { it.name == "compact" })
        assertNull(NativeSkills.terminalCommand("/fork", merged))
    }

    @Test fun onlyMultibotAgentChatsCanFork() {
        val chat = MultibotSessionSummary("s", "claude", "Demo", "/repo", "/p", 0, false)
        assertTrue(MultibotFork.supports(chat.toTmuxSession("h")))
        assertFalse(MultibotFork.supports(chat.copy(agent = "shell").toTmuxSession("h")))
    }
}
