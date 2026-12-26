package dev.multiprompt.companion.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IncomingMessageRowTest {
    @Test
    fun cliWorkerDoneIsAQuietWorkerRow() {
        val incoming = classifyIncoming("[Message from CLI]: [worker-done] MBRU-12 shipped to main")!!
        assertEquals(IncomingKind.WORKER, incoming.kind)
        assertEquals("Worker", incoming.label)
        assertEquals("MBRU-12 shipped to main", incoming.preview)
        assertEquals("[worker-done] MBRU-12 shipped to main", incoming.body)
    }

    @Test
    fun workerDoneWithSpaceAndWorkerAlertAreWorkerRows() {
        assertEquals("Worker", classifyIncoming("[Message from CLI]: [worker done] finished")!!.label)
        val alert = classifyIncoming("[Message from CLI]: [worker alert: stuck] needs a key")!!
        assertEquals(IncomingKind.WORKER, alert.kind)
        assertEquals("Worker alert", alert.label)
        assertEquals("needs a key", alert.preview)
    }

    @Test
    fun ciTagsAreCiRows() {
        for (tag in listOf("[release-done]", "[ci-done]", "[tests-done]", "[verify-done]")) {
            val incoming = classifyIncoming("[Message from CLI]: $tag run 42 green")!!
            assertEquals(tag, IncomingKind.CI, incoming.kind)
            assertEquals(tag, "CI", incoming.label)
            assertEquals(tag, "run 42 green", incoming.preview)
        }
    }

    @Test
    fun heartbeatIsASystemRow() {
        val incoming = classifyIncoming("[Message from CLI]: [multibot heartbeat] still alive")!!
        assertEquals(IncomingKind.SYSTEM, incoming.kind)
        assertEquals("Heartbeat", incoming.label)
    }

    @Test
    fun proactiveCheckInIsASystemRow() {
        val incoming = classifyIncoming("[Message from CLI]: [multibot proactive] check in")!!
        assertEquals(IncomingKind.SYSTEM, incoming.kind)
        assertEquals("Proactive", incoming.label)
        assertEquals("Proactive", classifyIncoming("[multibot proactive] check in")!!.label)
    }

    @Test
    fun crossSessionSenderDropsTheTrailingId() {
        val incoming = classifyIncoming(
            "[Message from Multi Bot Desktop (3f2a9c1e-8b7d-4e21-9a0f-1c2d3e4f5a6b)]: Can you check the release?",
        )!!
        assertEquals(IncomingKind.CROSS_SESSION, incoming.kind)
        assertEquals("From Multi Bot Desktop", incoming.label)
        assertEquals("Can you check the release?", incoming.preview)
        assertEquals("Can you check the release?", incoming.body)
    }

    @Test
    fun crossSessionSenderWithoutIdKeepsTheWholeName() {
        assertEquals("From poteto", classifyIncoming("[Message from poteto]: hello there")!!.label)
    }

    @Test
    fun routingFooterIsStripped() {
        val incoming = classifyIncoming(
            "[Message from Ops (abc)]: Deploy is done\n\n[Multibot cross-session depth 2/4 from abc]",
        )!!
        assertEquals("Deploy is done", incoming.body)
        assertEquals("Deploy is done", incoming.preview)
        val tagged = classifyIncoming("[ci-done] run 7 green\n[Multibot cross-session depth 1/4]")!!
        assertEquals("[ci-done] run 7 green", tagged.body)
    }

    @Test
    fun footerWithoutClosingBracketStays() {
        val incoming = classifyIncoming("[Message from Ops]: note [Multibot cross-session depth 1 then more")!!
        assertEquals("note [Multibot cross-session depth 1 then more", incoming.body)
    }

    @Test
    fun untaggedCliBoardCheckAndPlainCli() {
        val board = classifyIncoming("[Message from CLI]: Work Hypertask Board 14063 and pick the next ticket")!!
        assertEquals(IncomingKind.BOARD_CHECK, board.kind)
        assertEquals("Board check", board.label)
        assertEquals(IncomingKind.BOARD_CHECK, classifyIncoming("[Message from CLI]: Work the review queue")!!.kind)
        val cli = classifyIncoming("[Message from CLI]: please rebase")!!
        assertEquals(IncomingKind.CLI, cli.kind)
        assertEquals("CLI", cli.label)
    }

    @Test
    fun bareTagsWithoutEnvelopeAreClassified() {
        assertEquals(IncomingKind.WORKER, classifyIncoming("[worker-done] MBRU-9 merged")!!.kind)
        assertEquals(IncomingKind.CI, classifyIncoming("  [tests-done] all green")!!.kind)
    }

    @Test
    fun humanMessagesStayNormalBubbles() {
        for (text in listOf(
            "Can you fix the login bug?",
            "Work Hypertask Board 14063",
            "Work the review queue",
            "[from Ops] hello",
            "I said [worker-done] earlier",
            "[Message from nobody",
            "[Message from CLI]:",
            "",
        )) {
            assertNull(text, classifyIncoming(text))
        }
    }

    @Test
    fun previewCollapsesWhitespaceAndTruncatesAtAWord() {
        assertEquals("a b c", oneLinePreview("  a\n\n b\t c  "))
        val long = (1..40).joinToString(" ") { "word$it" }
        val preview = oneLinePreview(long)
        assertTrue(preview, preview.length <= 90)
        assertTrue(preview, preview.endsWith("…"))
        assertTrue(preview, long.startsWith(preview.removeSuffix("…")))
        assertTrue(preview, long[preview.length - 1] == ' ')
        val exact = "x".repeat(90)
        assertEquals(exact, oneLinePreview(exact))
    }
}
