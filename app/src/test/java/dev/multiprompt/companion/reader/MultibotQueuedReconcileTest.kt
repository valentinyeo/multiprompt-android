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
        assertEquals("é".repeat(200), long)
        assertEquals(200, long.codePointCount(0, long.length))
        assertEquals("mention [Multibot cross-session depth] inline",
            MessageIdentity.normalizeQueuedMatchKey("mention [Multibot cross-session depth] inline"))
    }

    @Test fun mentionTokensAndCrossMentionNotesNormalizeAway() {
        assertEquals("@Ontology please check, @Other: done",
            MessageIdentity.normalizeQueuedMatchKey("@Ontology{1234-abcd} please check, @Other{X9}: done"))
        assertEquals("@{1234} @Name{} @Name{bad_id} @Name{12",
            MessageIdentity.normalizeQueuedMatchKey("@{1234} @Name{} @Name{bad_id} @Name{12"))
        assertEquals("mail{1234-abcd}", MessageIdentity.normalizeQueuedMatchKey("mail{1234-abcd}"))
        assertEquals("@Ontology review the plan", MessageIdentity.normalizeQueuedMatchKey(
            "@Ontology{1234-abcd} review the plan\n\n(Valentin wrote this to you. It also mentions @Other; reply only to your part.)"))
        assertEquals("keep (Valentin wrote this to you. It also mentions @Other)",
            MessageIdentity.normalizeQueuedMatchKey("keep (Valentin wrote this to you. It also mentions @Other)"))
    }

    @Test fun promptTextMatchesDeliveredCrossSessionPreviews() {
        val delivered = "[Message from Valentin (uuid)]: @Ontology{1234-abcd} review   the plan" +
            "\n\n(Valentin wrote this to you. It also mentions @Other; reply only to your part.)" +
            "\n[Multibot cross-session depth 1/4; no reply.]"
        assertTrue(MessageIdentity.promptTextMatchesDelivered("@Ontology{1234-abcd} review the plan", delivered))
        assertTrue(MessageIdentity.promptTextMatchesDelivered("@Ontology review the plan", delivered))
        assertTrue(MessageIdentity.promptTextMatchesDelivered("From Valentin: @Ontology review the plan", delivered))
        assertTrue(MessageIdentity.promptTextMatchesDelivered("  Ship it \n", "Ship it"))
        val body = "é long body ".repeat(40)
        val preview = preview("From AB Test Manager: $body")
        val long = "[Message from AB Test Manager (uuid)]: $body\n[Multibot cross-session depth 1/4; no reply.]"
        assertTrue(MessageIdentity.promptTextMatchesDelivered(preview, long))
        assertTrue(MessageIdentity.promptTextMatchesDelivered(preview.replace("…", "..."), long))
        assertTrue(MessageIdentity.promptTextMatchesDelivered(body, long))
    }

    @Test fun promptTextMatchesDeliveredRejectsUnrelatedMessages() {
        assertFalse(MessageIdentity.promptTextMatchesDelivered("Run the tests", "Ship it"))
        assertFalse(MessageIdentity.promptTextMatchesDelivered("", "Ship it"))
        assertFalse(MessageIdentity.promptTextMatchesDelivered("…", "Ship it"))
        assertFalse(MessageIdentity.promptTextMatchesDelivered("Ship", "Ship it"))
        val shared = "Please review the migration plan for the billing tables and confirm each step ".repeat(3)
        assertTrue(shared.length > 200)
        assertFalse(MessageIdentity.promptTextMatchesDelivered(shared + "accept", shared + "reject"))
        assertFalse(MessageIdentity.promptTextMatchesDelivered(shared + "reject", "[Message from CLI]: ${shared}accept"))
        assertFalse(MessageIdentity.promptTextMatchesDelivered("${shared}reject…", shared + "accept"))
        assertFalse(MessageIdentity.promptTextMatchesDelivered("@Ontology{bad_id} review", "@Ontology review"))
        assertFalse(MessageIdentity.promptTextMatchesDelivered("@Ontology review",
            "@Other{1234-abcd} review\n\n(Valentin wrote this to you. It also mentions @Ontology; reply only to your part.)"))
    }

    @Test fun longQueuedPromptsSharingAPrefixNeverClearEachOther() {
        val shared = "Please review the migration plan for the billing tables and confirm each step ".repeat(3)
        val queued = ChatHistory("s", multibotHostId = "h")
            .queueMultibot(MultibotQueuedPrompt("q-1000-1", shared + "accept"))
            .queueMultibot(MultibotQueuedPrompt("q-1000-2", shared + "reject"))
        val landed = queued.applyMultibot("h", MultibotProtocol.Event.History("s",
            listOf(MultibotMessage("m-1", "user", shared + "accept", 1005))))
        assertEquals(listOf(MultibotQueuedPrompt("q-1000-2", shared + "reject")), landed.multibotQueued)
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


    @Test fun hoistedSlashCommandQuotedReplyMatchesQuoteFirstEcho() {
        val hoisted = "/pstack:poteto-mode\n> The ticket is INBO-509 | All ads: pick ads and compare them side by side.\n\nshow me a wireframe for this"
        val echo = "> The ticket is INBO-509 | All ads: pick ads and compare them side by side.\n\n/pstack:poteto-mode show me a wireframe for this"
        assertTrue(MessageIdentity.promptTextMatchesDelivered(hoisted, echo))
        assertEquals(MessageIdentity.normalizeQueuedMatchKey(hoisted), MessageIdentity.normalizeQueuedMatchKey(echo))
        val multiLine = "/plan\n> line 1\n> line 2"
        val multiLineEcho = "> line 1\n> line 2\n\n/plan"
        assertTrue(MessageIdentity.promptTextMatchesDelivered(multiLine, multiLineEcho))
        assertEquals(MessageIdentity.normalizeQueuedMatchKey(multiLine), MessageIdentity.normalizeQueuedMatchKey(multiLineEcho))
        val inlineArgs = "/pstack:poteto-help why?\n> error here\n\nmore details"
        val inlineArgsEcho = "> error here\n\n/pstack:poteto-help why? more details"
        assertTrue(MessageIdentity.promptTextMatchesDelivered(inlineArgs, inlineArgsEcho))
        assertEquals(MessageIdentity.normalizeQueuedMatchKey(inlineArgs), MessageIdentity.normalizeQueuedMatchKey(inlineArgsEcho))
        val trailingBody = "/plan body\n> quoted"
        val trailingBodyEcho = "> quoted\n\n/plan body"
        assertTrue(MessageIdentity.promptTextMatchesDelivered(trailingBody, trailingBodyEcho))
        assertTrue(MessageIdentity.promptTextMatchesDelivered(trailingBodyEcho, trailingBody))
        assertEquals(MessageIdentity.normalizeQueuedMatchKey(trailingBody), MessageIdentity.normalizeQueuedMatchKey(trailingBodyEcho))
        val blankBetweenQuoteLines = "/plan\n> line 1\n\n> line 2\n\nbody"
        val blankBetweenQuoteLinesEcho = "> line 1\n\n> line 2\n\n/plan body"
        assertTrue(MessageIdentity.promptTextMatchesDelivered(blankBetweenQuoteLines, blankBetweenQuoteLinesEcho))
        assertEquals(MessageIdentity.normalizeQueuedMatchKey(blankBetweenQuoteLines), MessageIdentity.normalizeQueuedMatchKey(blankBetweenQuoteLinesEcho))
        val crlf = "/pstack:poteto-mode\r\n> quoted\r\n\r\nbody"
        val crlfEcho = "> quoted\n\n/pstack:poteto-mode body"
        assertTrue(MessageIdentity.promptTextMatchesDelivered(crlf, crlfEcho))
        assertEquals(MessageIdentity.normalizeQueuedMatchKey(crlf), MessageIdentity.normalizeQueuedMatchKey(crlfEcho))
        val filePath = "/tmp/foo\n> quoted\n\nbody"
        val filePathEcho = "> quoted\n\n/tmp/foo body"
        assertFalse(MessageIdentity.promptTextMatchesDelivered(filePath, filePathEcho))
        assertFalse(MessageIdentity.promptTextMatchesDelivered(hoisted, "> The ticket is INBO-509 | All ads: pick ads and compare them side by side.\n\n/pstack:poteto-mode show me a mockup for this"))
        assertFalse(MessageIdentity.promptTextMatchesDelivered(hoisted, "> The ticket is INBO-509 | All ads: pick ads and compare them side by side.\n\n/plan show me a wireframe for this"))
        assertFalse(MessageIdentity.promptTextMatchesDelivered(hoisted, "> Different quoted block\n\n/pstack:poteto-mode show me a wireframe for this"))
    }

    @Test fun quoteFirstEchoClearsQueuedHoistedSlashCommandQuotedPrompt() {
        val hoisted = "/pstack:poteto-mode\n> quoted earlier reply\n\nshow me a wireframe for this"
        val echo = "> quoted earlier reply\n\n/pstack:poteto-mode show me a wireframe for this"
        val queued = ChatHistory("s", multibotHostId = "h")
            .queueMultibot(MultibotQueuedPrompt("q-90000-1", hoisted))
        val landed = queued.applyMultibot("h", MultibotProtocol.Event.History("s",
            listOf(MultibotMessage("m-1", "user", echo, 90_005))))
        assertTrue(landed.multibotQueued.isEmpty())
        val loaded = ChatHistory().applyMultibot("h", MultibotProtocol.Event.History("s", emptyList()))
            .queueMultibot(MultibotQueuedPrompt("q-90000-1", hoisted))
        val replaced = loaded.applyMultibot("h", MultibotProtocol.Event.History("s",
            listOf(MultibotMessage("m-1", "user", echo, 90_005))))
        assertTrue(replaced.multibotQueued.isEmpty())
    }

    @Test fun hoistedSlashCommandAllowsBlankLineBeforeQuote() {
        val separated = "/pstack:poteto-mode\n\n> 1. Your yes reached me...\n\nwhere does this nonsense come from"
        val separatedEcho = "> 1. Your yes reached me...\n\n/pstack:poteto-mode where does this nonsense come from"
        assertTrue(MessageIdentity.promptTextMatchesDelivered(separated, separatedEcho))
        assertEquals(MessageIdentity.normalizeQueuedMatchKey(separated), MessageIdentity.normalizeQueuedMatchKey(separatedEcho))
        val multipleBlankLines = "/plan\n\n\n> quoted\n\nbody"
        val multipleBlankLinesEcho = "> quoted\n\n/plan body"
        assertTrue(MessageIdentity.promptTextMatchesDelivered(multipleBlankLines, multipleBlankLinesEcho))
        assertEquals(MessageIdentity.normalizeQueuedMatchKey(multipleBlankLines), MessageIdentity.normalizeQueuedMatchKey(multipleBlankLinesEcho))
        val leadingWhitespace = "  /plan\n\n> quoted\n\nbody"
        assertTrue(MessageIdentity.promptTextMatchesDelivered(leadingWhitespace, multipleBlankLinesEcho))
        assertEquals(MessageIdentity.normalizeQueuedMatchKey(leadingWhitespace), MessageIdentity.normalizeQueuedMatchKey(multipleBlankLinesEcho))
        val mismatched = "/plan\n\n> quoted one\n\nbody"
        val mismatchedEcho = "> quoted two\n\n/plan body"
        assertFalse(MessageIdentity.promptTextMatchesDelivered(mismatched, mismatchedEcho))
    }

    @Test fun collapsedSlashQuoteRestoresBlockquoteAndMatchesDelivery() {
        val quote = "How to enforce it: Add a Stop hook."
        val sent = "/poteto-mode /correct\n\n> $quote\n\nhow would lauren tan do this?"
        val echo = "/poteto-mode /correct > $quote\n\nhow would lauren tan do this?"
        assertEquals(sent, MessageIdentity.restoreCollapsedSlashQuote(echo))
        assertEquals("/plan\n\n> quoted\n\nbody", MessageIdentity.restoreCollapsedSlashQuote("  /plan   > quoted\n\nbody"))
        assertEquals("/pstack:poteto-mode\n\n> quoted", MessageIdentity.restoreCollapsedSlashQuote("/pstack:poteto-mode > quoted"))
        assertEquals("/tmp/foo > not a skill", MessageIdentity.restoreCollapsedSlashQuote("/tmp/foo > not a skill"))
        assertEquals("/plan >not-spaced", MessageIdentity.restoreCollapsedSlashQuote("/plan >not-spaced"))
        assertEquals("plain text > quote", MessageIdentity.restoreCollapsedSlashQuote("plain text > quote"))
        assertTrue(MessageIdentity.promptTextMatchesDelivered(sent, echo))
        assertTrue(MessageIdentity.promptTextMatchesDelivered(echo, sent))
        assertEquals(MessageIdentity.normalizeQueuedMatchKey(sent), MessageIdentity.normalizeQueuedMatchKey(echo))
        val differentQuote = "/poteto-mode /correct > Something else\n\nhow would lauren tan do this?"
        assertFalse(MessageIdentity.promptTextMatchesDelivered(sent, differentQuote))
    }

    @Test fun pluginPrefixedSlashCommandEchoesMatchInBothDirections() {
        listOf(
            "/poteto-mode" to "/pstack:poteto-mode",
            "/poteto-mode fix bug" to "/pstack:poteto-mode fix bug",
            "/poteto-mode https://screencast2.com/GMgsJ.png some text" to
                "/pstack:poteto-mode https://screencast2.com/GMgsJ.png some text",
            "/Poteto-Mode" to "/pstack:poteto-mode",
            "/Plan body" to "/plan body",
            "/PSTACK:poteto-mode body" to "/pstack:poteto-mode body",
            "/poteto-mode\n> quoted\n\nbody" to "> quoted\n\n/pstack:poteto-mode body",
            "> quoted\n\n/poteto-mode check" to "/pstack:poteto-mode\n\n> quoted\ncheck",
        ).forEach { (left, right) ->
            assertTrue("$left -> $right", MessageIdentity.promptTextMatchesDelivered(left, right))
            assertTrue("$right -> $left", MessageIdentity.promptTextMatchesDelivered(right, left))
        }
    }

    @Test fun truncatedSlashCommandsMatchPluginPrefixedEchoes() {
        listOf(
            "/poteto-mode some long text…" to "/pstack:poteto-mode some long text with more words",
            "/poteto-mode some long text..." to "/pstack:poteto-mode some long text with more words",
            "/pstack:poteto-mode some long text…" to "/poteto-mode some long text with more words",
            "/poteto-mode…" to "/pstack:poteto-mode body",
        ).forEach { (sent, delivered) ->
            assertTrue("$sent -> $delivered", MessageIdentity.promptTextMatchesDelivered(sent, delivered))
        }
    }

    @Test fun pluginPrefixedSlashCommandsRejectDifferentCommandsAndArguments() {
        listOf(
            "/pstack:poteto-mode" to "/vstack:poteto-mode",
            "/pstack:poteto-mode body" to "/other:poteto-mode body",
            "/:poteto-mode" to "/poteto-mode",
            "/poteto-mode" to "/:poteto-mode",
            "/plan body" to "/a:b:plan body",
            "/plan body" to "/pstack:review body",
            "/poteto-mode foo" to "/pstack:poteto-mode bar",
            "/poteto-mode some text" to "/pstack:poteto-mode some text more",
            "/pot…" to "/pstack:poteto-mode body",
            "poteto-mode" to "pstack:poteto-mode",
            "poteto-mode body" to "/pstack:poteto-mode body",
            "/poteto-mode\n> quoted one\n\nbody" to "> quoted two\n\n/pstack:poteto-mode body",
        ).forEach { (sent, delivered) ->
            assertFalse("$sent -> $delivered", MessageIdentity.promptTextMatchesDelivered(sent, delivered))
        }
    }

    @Test fun pluginPrefixedEchoClearsOnlyTheMatchingQueuedSlashCommand() {
        val other = MultibotQueuedPrompt("q-90000-2", "/poteto-mode ship it")
        val queued = ChatHistory("s", multibotHostId = "h")
            .queueMultibot(MultibotQueuedPrompt("q-90000-1", "/poteto-mode fix bug"))
            .queueMultibot(other)
        val landed = queued.applyMultibot("h", MultibotProtocol.Event.History("s",
            listOf(MultibotMessage("m-1", "user", "/pstack:poteto-mode fix bug", 90_005))))
        assertEquals(listOf(other), landed.multibotQueued)
    }

    private fun preview(text: String): String =
        text.split(' ', '\n').filter { it.isNotEmpty() }.joinToString(" ").take(159).trimEnd() + "…"
}
