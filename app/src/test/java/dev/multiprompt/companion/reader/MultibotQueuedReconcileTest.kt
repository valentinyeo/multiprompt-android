package dev.multiprompt.companion.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MultibotQueuedReconcileTest {
    @Test fun matchKeysStripRoutingButPreserveBodyCase() {
        listOf(
            "[Message from AB Test Manager (uuid)]: hold  on...\n[Multibot cross-session depth 1/4; no reply.]",
            "[MESSAGE FROM CLI]: hold on…",
            "fRoM AB Test Manager: hold\non...",
            "> quoted earlier reply\n> second quoted line\n\nhold on",
            "hold on",
        ).forEach { text -> assertEquals(text, "hold on", MessageIdentity.normalizeQueuedMatchKey(text)) }
        assertEquals("Keep Case", MessageIdentity.normalizeQueuedMatchKey("Keep Case"))
        assertEquals("> only a quote", MessageIdentity.normalizeQueuedMatchKey("> only a quote"))
        assertEquals("hold on.", MessageIdentity.normalizeQueuedMatchKey("hold on...."))
        val long = MessageIdentity.normalizeQueuedMatchKey("é".repeat(200))
        assertEquals(159, long.codePointCount(0, long.length))
        assertEquals("mention [Multibot cross-session depth] inline",
            MessageIdentity.normalizeQueuedMatchKey("mention [Multibot cross-session depth] inline"))
    }

    @Test fun truncatedSenderPreviewsMatchWithTimestampSafety() {
        val body = "é long body ".repeat(40)
        val message = MultibotMessage("echo", "user",
            "[Message from AB Test Manager (uuid)]: $body\n[Multibot cross-session depth 1/4; no reply.]", 1005)
        val preview = preview("From AB Test Manager: $body")
        assertTrue(preview.endsWith("…"))
        assertTrue(MessageIdentity.queuedPromptMatchesMessage("q-1000-1", preview, message, true))
        assertTrue(MessageIdentity.queuedPromptMatchesMessage("q-1000-1", preview.replace("…", "..."), message, true))
        assertFalse(MessageIdentity.queuedPromptMatchesMessage("q-90000-1", preview, message, true))
        assertFalse(MessageIdentity.queuedPromptMatchesMessage("q-1000-1", "é", message, true))
        val undated = message.copy(timestampMs = null)
        assertFalse(MessageIdentity.queuedPromptMatchesMessage("q-1000-1", preview, undated, false))
        assertTrue(MessageIdentity.queuedPromptMatchesMessage("q-1000-1", preview, undated, true))
    }

    @Test fun anOlderRepeatedPromptNeverClearsANewerQueuedOne() {
        val repeated = MultibotMessage("m-1", "user", "Run the tests", 1005)
        assertFalse(MessageIdentity.queuedPromptMatchesMessage("q-90000-1", "Run the tests", repeated, true))
        assertTrue(MessageIdentity.queuedPromptMatchesMessage("q-1000-1", "Run the tests", repeated, true))
        assertTrue(MessageIdentity.queuedPromptMatchesMessage("q-6000-1", "Run the tests", repeated, false))
        assertFalse(MessageIdentity.queuedPromptMatchesMessage("q-6006-1", "Run the tests", repeated, true))
    }

    @Test fun undatedEvidenceMatchesOnlyTheTrailingUserTurn() {
        val undated = MultibotMessage("m-1", "user", "Ship it", null)
        assertFalse(MessageIdentity.queuedPromptMatchesMessage("q-1000-1", "Ship it", undated, false))
        assertTrue(MessageIdentity.queuedPromptMatchesMessage("q-1000-1", "Ship it", undated, true))
        assertFalse(MessageIdentity.queuedPromptMatchesMessage("q-1", "Ship it", MultibotMessage("m-2", "user", "Ship it", 1005), false))
        assertFalse(MessageIdentity.queuedPromptMatchesMessage("q-1000-1", "Ship it", undated.copy(role = "assistant"), true))
        assertTrue(MessageIdentity.queuedPromptMatchesMessage("m-1", "Different text", undated, false))
        assertFalse(MessageIdentity.queuedPromptMatchesMessage("q-1000-1", "", undated, true))
    }

    @Test fun liveAppendClearsADeliveredQueuedRowImmediately() {
        val earlier = MultibotMessage("m-1", "user", "Run the tests", 1005)
        val loaded = ChatHistory().applyMultibot("h", MultibotProtocol.Event.History("s", listOf(earlier)))
            .queueMultibot(MultibotQueuedPrompt("q-90000-1", "Run the tests"))
            .queueMultibot(MultibotQueuedPrompt("q-90000-2", "Then ship it"))
            .queueMultibot(MultibotQueuedPrompt("q-90000-3", ""))
        val reply = loaded.appendMultibot(MultibotProtocol.Event.HistoryAppend("s",
            listOf(MultibotMessage("m-2", "assistant", "Working on it", 89_000))))
        assertSame(loaded.multibotQueued, reply.multibotQueued)
        val delivered = reply.appendMultibot(MultibotProtocol.Event.HistoryAppend("s",
            listOf(MultibotMessage("m-3", "user", "[Message from CLI]: Run   the tests", 90_400))))
        assertEquals(listOf(MultibotQueuedPrompt("q-90000-2", "Then ship it"), MultibotQueuedPrompt("q-90000-3", "")),
            delivered.multibotQueued)
    }

    @Test fun aFullPageKeepsAQueuedRowWhoseOnlyMatchIsAnOlderRepeat() {
        val queued = ChatHistory("s", multibotHostId = "h")
            .queueMultibot(MultibotQueuedPrompt("q-90000-1", "Run the tests"))
        val page = MultibotProtocol.Event.History("s", listOf(MultibotMessage("m-1", "user", "Run the tests", 1005)))
        assertEquals(listOf(MultibotQueuedPrompt("q-90000-1", "Run the tests")), queued.applyMultibot("h", page).multibotQueued)
        val landed = MultibotProtocol.Event.History("s", page.messages + MultibotMessage("m-2", "user", "Run the tests", 90_010))
        assertTrue(queued.applyMultibot("h", landed).multibotQueued.isEmpty())
    }

    private fun preview(text: String): String =
        text.split(' ', '\n').filter { it.isNotEmpty() }.joinToString(" ").take(159).trimEnd() + "…"
}
