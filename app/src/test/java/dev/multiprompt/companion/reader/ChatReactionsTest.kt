package dev.multiprompt.companion.reader

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatReactionsTest {
    private fun message(id: String, text: String, role: String = "assistant") =
        ChatHistoryMessage(id, role, text, "", 0, 1, id)

    @Test
    fun bothAppsUseTheSameQuotedWireFormat() {
        assertEquals("a430d84680aabd0b", ChatReactions.reference("hello"))
        val fixture = javaClass.getResourceAsStream("/reaction-fixture.json")!!.bufferedReader().use { it.readText() }
        val cases = JSONArray(fixture)
        for (index in 0 until cases.length()) {
            val row = cases.getJSONObject(index)
            val emoji = ChatReactions.Emoji.entries.single { it.text == row.getString("emoji") }
            val actual = ChatReactions.format(emoji, row.getString("id"), row.getString("text"))
            assertEquals(row.getString("expected"), actual)
            assertEquals(emoji, ChatReactions.parse(actual!!)!!.emoji)
        }
        assertEquals(ChatReactions.Reaction(ChatReactions.Emoji.LIKE, null, "Same first words"), ChatReactions.parse("👍 to: Same first words"))
        assertNull(ChatReactions.parse("ordinary message"))
        assertNull(ChatReactions.format(ChatReactions.Emoji.LIKE, "id", " \n "))
    }

    @Test
    fun repeatedPrefixesKeepTheSameTargetAfterRestartAndTranscriptConfirmation() {
        val first = message("msg_first", "Same first words")
        val second = message("msg_second", "Same first words")
        val line = ChatReactions.format(ChatReactions.Emoji.LIKE, second.requestId, second.text)!!
        val pending = message("pending", line, "user").copy(pending = true)
        val waiting = ChatReactions.present(listOf(first, second, pending))
        assertEquals(listOf(first, second), waiting.messages)
        assertFalse(waiting.badges.containsKey(first.key))
        assertEquals(setOf(ChatReactions.Emoji.LIKE), waiting.badges[second.key])
        val raw = listOf(first, second, message("reaction", line, "user"))
        val confirmed = ChatReactions.present(raw)
        assertEquals(listOf(first, second), confirmed.messages)
        assertEquals(waiting.badges, confirmed.badges)
        val restarted = ChatReactions.present(raw.map { it.copy() })
        assertEquals(confirmed.messages, restarted.messages)
        assertEquals(confirmed.badges, restarted.badges)
    }

    @Test
    fun unmatchedWrongQuotedFutureAmbiguousAndFailedReactionsNeverDisappear() {
        val reply = message("msg_first", "Same first words")
        val unknown = ChatReactions.format(ChatReactions.Emoji.HEART, "not-loaded", reply.text)!!
        val wrong = ChatReactions.format(ChatReactions.Emoji.DISLIKE, reply.requestId, "Wrong quote")!!
        for (line in listOf(unknown, wrong, "ordinary message", "👍 to: Unmatched words")) {
            val raw = listOf(reply, message("user", line, "user"))
            val shown = ChatReactions.present(raw)
            assertEquals(raw, shown.messages)
            assertTrue(shown.badges.isEmpty())
            val pending = raw.dropLast(1) + raw.last().copy(pending = true)
            assertEquals(pending, ChatReactions.present(pending).messages)
        }
        val line = ChatReactions.format(ChatReactions.Emoji.LIKE, reply.requestId, reply.text)!!
        val before = listOf(message("user", line, "user"), reply)
        assertEquals(before, ChatReactions.present(before).messages)
        val ambiguous = listOf(reply, reply.copy(key = "other"), message("user", line, "user"))
        val ambiguousShown = ChatReactions.present(ambiguous)
        assertEquals(listOf(reply, reply.copy(key = "other")), ambiguousShown.messages)
        assertEquals(setOf(ChatReactions.Emoji.LIKE), ambiguousShown.badges["other"])
        val pending = listOf(reply, message("pending", line, "user").copy(pending = true))
        val failed = ChatReactions.present(pending, collapsePending = false)
        assertEquals(pending, failed.messages)
        assertTrue(failed.badges.isEmpty())
    }

    @Test
    fun mixedReactionLinesHideOnlyTheWireAndPreserveUserWordsAndReceipt() {
        val reply = message("msg_reply", "Synthetic answer for a reaction")
        val line = ChatReactions.format(ChatReactions.Emoji.LIKE, reply.requestId, reply.text)!!
        val words = "My synthetic follow-up stays here"
        for (text in listOf("$words\n\n$line", "$line\n\n$words", "$words\n$line\nMore words")) {
            val user = message("mixed", text, "user")
            val raw = listOf(reply, user)
            val shown = ChatReactions.present(raw)
            assertEquals(text.lines().filterNot { it == line }.joinToString("\n").trim('\n'), shown.messages.last().text)
            assertEquals(user.copy(text = shown.messages.last().text), shown.messages.last())
            assertEquals(setOf(ChatReactions.Emoji.LIKE), shown.badges[reply.key])
            assertEquals(text, raw.last().text)
            assertEquals(text, raw.last().transcript().text)
        }
    }

    @Test
    fun onlyReactionLinesLeaveNoBubbleEvenWithBlankLinesOrPendingEcho() {
        val reply = message("msg_reply", "Synthetic answer for a reaction")
        val like = ChatReactions.format(ChatReactions.Emoji.LIKE, reply.requestId, reply.text)!!
        val heart = ChatReactions.format(ChatReactions.Emoji.HEART, reply.requestId, reply.text)!!
        for (pending in listOf(false, true)) {
            val user = message("reactions", "\n$like\n\n$heart\n", "user").copy(pending = pending)
            val shown = ChatReactions.present(listOf(reply, user))
            assertEquals(listOf(reply), shown.messages)
            assertEquals(setOf(ChatReactions.Emoji.LIKE, ChatReactions.Emoji.HEART), shown.badges[reply.key])
            val failed = user.copy(pending = true)
            val uncollapsed = ChatReactions.present(listOf(reply, failed), collapsePending = false)
            assertEquals(listOf(reply, failed), uncollapsed.messages)
            assertTrue(uncollapsed.badges.isEmpty())
        }
    }

    @Test
    fun mixedInvalidReactionLinesAndAssistantTextRemainUntouched() {
        val reply = message("msg_reply", "Synthetic answer for a reaction")
        val valid = ChatReactions.format(ChatReactions.Emoji.LIKE, reply.requestId, reply.text)!!
        val wrong = ChatReactions.format(ChatReactions.Emoji.LIKE, reply.requestId, "Wrong quote")!!
        val unknown = ChatReactions.format(ChatReactions.Emoji.LIKE, "unloaded", reply.text)!!
        for (text in listOf("My words\n$wrong", "My words\n$unknown", "My words\n👍 to: plain text", "My words\n$valid extra", "My words\n[mp:ordinary]")) {
            val raw = listOf(reply, message("user", text, "user"))
            assertEquals(raw, ChatReactions.present(raw).messages)
            assertTrue(ChatReactions.present(raw).badges.isEmpty())
        }
        val raw = listOf(reply, message("assistant", "An example\n$valid"))
        assertEquals(raw, ChatReactions.present(raw).messages)
    }

    @Test
    fun mixedUserWordsKeepTheirAnswerWhilePaddedReactionOnlyRepliesStayHidden() {
        val target = message("msg_target", "Synthetic answer")
        val line = ChatReactions.format(ChatReactions.Emoji.LIKE, target.requestId, target.text)!!
        val reply = message("answer", "Answer to the follow-up")
        val mixed = message("mixed", "Please explain\n\n$line", "user")
        val shown = ChatReactions.present(listOf(target, mixed, reply))
        assertEquals(listOf(target, mixed.copy(text = "Please explain"), reply), shown.messages)
        assertEquals(setOf(ChatReactions.Emoji.LIKE), shown.badges[target.key])
        val only = mixed.copy(text = "\n$line\n")
        assertEquals(listOf(target), ChatReactions.present(listOf(target, only, reply)).messages)
        assertEquals("Please explain\n\n$line", mixed.transcript().text)
    }

    @Test
    fun quotesStayShortWithoutSplittingAnEmoji() {
        val line = ChatReactions.format(ChatReactions.Emoji.HEART, "id", "a".repeat(79) + "🙂 later")!!
        val quote = ChatReactions.parse(line)!!.quote
        assertEquals("a".repeat(79) + "…", quote)
    }

    @Test
    fun aLoneSessionReplyToAReactionIsHiddenAndOtherRepliesStay() {
        val target = message("msg_target", "Everything is done")
        val line = ChatReactions.format(ChatReactions.Emoji.LIKE, target.requestId, target.text)!!
        val reaction = message("reaction", line, "user")
        val ack = message("ack", "Noted, thanks.")
        val shown = ChatReactions.present(listOf(target, reaction, ack))
        assertEquals(listOf(target), shown.messages)
        assertEquals(setOf(ChatReactions.Emoji.LIKE), shown.badges[target.key])
        val ordinary = message("ordinary", "Please continue", "user")
        val kept = listOf(target, ordinary, ack)
        assertEquals(kept, ChatReactions.present(kept).messages)
        val work = listOf(target, reaction, ack, message("report", "Finished the follow-up"))
        assertEquals(listOf(target, ack, work.last()), ChatReactions.present(work).messages)
        val next = message("next", "Thanks, what is next?", "user")
        val later = message("answer", "Next up is the Settings page")
        assertEquals(listOf(target, next, later), ChatReactions.present(listOf(target, reaction, ack, next, later)).messages)
    }
    @Test
    fun aReactionSentFromTheSharedStoreLeavesABadgeAndNoBubble() {
        val first = message("msg_first", "Same first words")
        val line = ChatReactions.format(ChatReactions.Emoji.LIKE, first.requestId, first.text)!!
        val shared = ChatHistoryMessage("@shared:sent", "user", line, "", 0, 0, "sent")
        val shown = ChatReactions.present(listOf(first, shared))
        assertEquals(listOf(first), shown.messages)
        assertEquals(setOf(ChatReactions.Emoji.LIKE), shown.badges[first.key])
    }

    @Test
    fun quotesTruncateAt79Utf16UnitsOnAWordBoundary() {
        val sentence = ("word ".repeat(20)).trim()
        val line = ChatReactions.format(ChatReactions.Emoji.LIKE, "msg_long", sentence)!!
        val quote = ChatReactions.parse(line)!!.quote
        assertTrue(quote, quote.endsWith("…"))
        assertTrue(quote, quote.length <= 80)
        assertEquals("word word word word word word word word word word word word word word word…", quote)
        assertFalse(quote.removeSuffix("…").endsWith(" "))
    }

    @Test
    fun quotesKeepAWholeShortTextAndAnUnbreakableLongRunIsCutAt79Units() {
        val short = "Short reply that fits"
        assertEquals(short, ChatReactions.parse(ChatReactions.format(ChatReactions.Emoji.LIKE, "id", short)!!)!!.quote)
        val run = "a".repeat(200)
        val cut = ChatReactions.parse(ChatReactions.format(ChatReactions.Emoji.LIKE, "id", run)!!)!!.quote
        assertEquals("a".repeat(79) + "…", cut)
    }

    @Test
    fun quotesNeverSplitASurrogatePairAndCollapseWhitespace() {
        val text = "x ".repeat(39) + "🙂" + " end"
        val quote = ChatReactions.parse(ChatReactions.format(ChatReactions.Emoji.HEART, "id", text)!!)!!.quote
        assertEquals("x ".repeat(39).trimEnd() + "…", quote)
        assertTrue(quote, quote.endsWith("…"))
        assertTrue(quote, quote.length <= 80)
        val tight = ChatReactions.parse(ChatReactions.format(ChatReactions.Emoji.HEART, "id", "a".repeat(78) + "🙂 tail")!!)!!.quote
        assertEquals("a".repeat(78) + "…", tight)
        val collapsed = ChatReactions.parse(ChatReactions.format(ChatReactions.Emoji.LIKE, "id", "  Two\u00a0lines\n\nhere  ")!!)!!.quote
        assertEquals("Two lines here", collapsed)
    }

    @Test
    fun blankRequestIdsSendTheSpokenFormatDesktopAlsoSpeaks() {
        val spoken = ChatReactions.format(ChatReactions.Emoji.LIKE, "", "A reply with no request id")
        assertEquals("👍 to: A reply with no request id", spoken)
        val parsed = ChatReactions.parse(spoken!!)!!
        assertNull(parsed.reference)
        assertEquals("A reply with no request id", parsed.quote)
        assertNull(ChatReactions.parse("👍 to: trailing space "))
        assertNull(ChatReactions.parse("👍 to:  double space"))
        assertNull(ChatReactions.parse("👍 to: tab\there"))
        assertNull(ChatReactions.parse("👍 to: line\nbreak"))
        assertNull(ChatReactions.parse("👍 to: " + "a".repeat(81)))
        assertNull(ChatReactions.parse("👍 to: bad [mp:0000000000000000]"))
        assertNull(ChatReactions.parse("👍 to: bad [mp:000000000000000g]"))
    }

    @Test
    fun spokenReactionsMatchTheNewestAssistantPrefix() {
        val old = message("msg_old", "Same first words and more")
        val newest = message("msg_new", "Same first words again")
        val spoken = message("spoken", "👍 to: Same first words", "user")
        val shown = ChatReactions.present(listOf(old, newest, spoken))
        assertEquals(listOf(old, newest), shown.messages)
        assertEquals(setOf(ChatReactions.Emoji.LIKE), shown.badges[newest.key])
        assertFalse(shown.badges.containsKey(old.key))
        val userTarget = message("msg_user", "Same first words from me", "user")
        val onlyUser = ChatReactions.present(listOf(userTarget, spoken))
        assertEquals(listOf(userTarget, spoken), onlyUser.messages)
        assertTrue(onlyUser.badges.isEmpty())
    }

    @Test
    fun truncatedQuotesMatchTheirTargetAndSpokenQuotesRespectTheWordBoundary() {
        val target = message("msg_target", "The quick brown fox jumps over the lazy dog and keeps running past the fence")
        val line = ChatReactions.format(ChatReactions.Emoji.LIKE, target.requestId, target.text)!!
        val shown = ChatReactions.present(listOf(target, message("reaction", line, "user")))
        assertEquals(listOf(target), shown.messages)
        assertEquals(setOf(ChatReactions.Emoji.LIKE), shown.badges[target.key])
        val spoken = message("spoken", "👍 to: The quick", "user")
        val wholeWord = message("whole", "The quick brown fox", "assistant")
        assertEquals(setOf(ChatReactions.Emoji.LIKE), ChatReactions.present(listOf(wholeWord, spoken)).badges[wholeWord.key])
        val sharedPrefix = message("shared", "The quickly browned fox", "assistant")
        val raw = listOf(sharedPrefix, spoken)
        assertEquals(raw, ChatReactions.present(raw).messages)
        assertTrue(ChatReactions.present(raw).badges.isEmpty())
    }

    @Test
    fun reactionsWorkOnEveryAgentAndBothRoles() {
        val rows = listOf(
            message("antigravity", "Antigravity says hello", "assistant"),
            message("codex", "Codex says hello", "assistant"),
            message("pi", "Pi says hello", "assistant"),
            message("cursor", "Cursor says hello", "assistant"),
            message("question", "My own user question", "user"),
        )
        val reactions = rows.mapIndexed { index, row ->
            message("reaction-$index", ChatReactions.format(ChatReactions.Emoji.LIKE, row.requestId, row.text)!!, "user")
        }
        val shown = ChatReactions.present(rows + reactions)
        assertEquals(rows, shown.messages)
        rows.forEach { assertEquals(setOf(ChatReactions.Emoji.LIKE), shown.badges[it.key]) }
    }

    @Test
    fun optimisticAddsAndRemovalsLayerOnTopOfTheServerBadges() {
        val reply = message("msg_reply", "A reply worth a thumbs up")
        val line = ChatReactions.format(ChatReactions.Emoji.LIKE, reply.requestId, reply.text)!!
        val raw = listOf(reply, message("reaction", line, "user"))
        assertEquals(setOf(ChatReactions.Emoji.LIKE), ChatReactions.present(raw).badges[reply.key])
        val removed = ChatReactions.present(raw, localRemovals = mapOf(reply.key to setOf(ChatReactions.Emoji.LIKE)))
        assertTrue(removed.badges.isEmpty())
        val added = ChatReactions.present(listOf(reply), localAdds = mapOf(reply.key to setOf(ChatReactions.Emoji.HEART)))
        assertEquals(setOf(ChatReactions.Emoji.HEART), added.badges[reply.key])
        val byRequestId = ChatReactions.present(listOf(reply), localAdds = mapOf(reply.requestId to setOf(ChatReactions.Emoji.DISLIKE)))
        assertEquals(setOf(ChatReactions.Emoji.DISLIKE), byRequestId.badges[reply.key])
        val both = ChatReactions.present(
            listOf(reply),
            localAdds = mapOf(reply.key to setOf(ChatReactions.Emoji.HEART)),
            localRemovals = mapOf(reply.key to setOf(ChatReactions.Emoji.LIKE)),
        )
        assertEquals(setOf(ChatReactions.Emoji.HEART), both.badges[reply.key])
    }

    @Test
    fun toggleAddsThenRemovesLocallyAndFlipsAServerBackedReactionOffAndOn() {
        val like = ChatReactions.Emoji.LIKE
        val (added, noRemovals) = ChatReactions.toggle(emptySet(), emptySet(), emptySet(), emptySet(), like)
        assertEquals(setOf(like), added)
        assertTrue(noRemovals.isEmpty())
        val (stillAdded, stillNoRemovals) = ChatReactions.toggle(setOf(like), emptySet(), added, noRemovals, like)
        assertTrue(stillAdded.isEmpty())
        assertTrue(stillNoRemovals.isEmpty())
        val (noAdds, removed) = ChatReactions.toggle(setOf(like), setOf(like), emptySet(), emptySet(), like)
        assertTrue(noAdds.isEmpty())
        assertEquals(setOf(like), removed)
        val (readded, clearedRemovals) = ChatReactions.toggle(emptySet(), setOf(like), emptySet(), removed, like)
        assertTrue(readded.isEmpty())
        assertTrue(clearedRemovals.isEmpty())
        val (unknown, unknownRemovals) = ChatReactions.toggle(setOf(like), emptySet(), setOf(like), setOf(like), like)
        assertTrue(unknown.isEmpty())
        assertEquals(setOf(like), unknownRemovals)
    }

    @Test
    fun hiddenReactionLinesAreNeverATargetAndPendingEchoesStayHidden() {
        val reply = message("msg_reply", "A reply that keeps its badge")
        val wrong = ChatReactions.format(ChatReactions.Emoji.LIKE, "unloaded", reply.text)!!
        val pending = message("pending", wrong, "user").copy(pending = true)
        assertEquals(listOf(reply, pending), ChatReactions.present(listOf(reply, pending), collapsePending = false).messages)
        val spoken = message("spoken", "👍 to: A reply that keeps its badge", "user")
        val later = message("later", "A later reply that starts the same", "assistant")
        val chained = listOf(reply, spoken, later)
        val chainedShown = ChatReactions.present(chained)
        assertEquals(listOf(reply), chainedShown.messages)
        assertEquals(setOf(ChatReactions.Emoji.LIKE), chainedShown.badges[reply.key])
        val chainedSpoken = message("spoken2", "👍 to: 👍 to: A reply", "user")
        val doubly = listOf(reply, spoken, chainedSpoken)
        val doublyShown = ChatReactions.present(doubly)
        assertEquals(listOf(reply, chainedSpoken), doublyShown.messages)
        assertEquals(setOf(ChatReactions.Emoji.LIKE), doublyShown.badges[reply.key])
        assertFalse(doublyShown.badges.containsKey(spoken.key))
    }
}
