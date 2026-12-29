package dev.multiprompt.companion.ui

import dev.multiprompt.companion.reader.ChatHistoryMessage
import dev.multiprompt.companion.reader.MultibotDiffBlock
import dev.multiprompt.companion.reader.MultibotMessage
import dev.multiprompt.companion.reader.MultibotMessageBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatBackgroundFoldingTest {
    private val ping = "[Message from CLI]: [Worker done] MBRU-1 rc=0"
    private val crossSession = "[Message from Lead (9ca9)]: status\n[Multibot cross-session depth 1/4; no reply.]"
    private val newer = "All three pull requests are merged."
    private val footer = "View: [Bugs](https://app.hypertask.ai/project?id=15&view=bugs)\nOpen: 3 · Done: 1h 2 · Loop: on (5m) · 12:30 CET"

    private fun message(key: String, role: String, text: String, blocks: List<MultibotMessageBlock> = emptyList()) =
        ChatHistoryMessage(key, role, text, "", 0, 1, multibot = MultibotMessage(key, role, text, blocks = blocks))

    private fun user(key: String, text: String) = message(key, "user", text)

    private fun reply(key: String, text: String, blocks: List<MultibotMessageBlock> = emptyList()) =
        message(key, "assistant", text, blocks)

    private fun tool(status: String = "completed", diff: MultibotDiffBlock? = null) =
        MultibotMessageBlock.ToolUse("call", "Bash", "", "ls", status, diff, null)

    private fun superseded(update: ChatHistoryMessage, trigger: String = ping) =
        listOf(user("ping-1", trigger), update, user("ping-2", trigger), reply("newer", newer))

    private fun foldable(messages: List<ChatHistoryMessage>) = foldableBackgroundReplyIds(messages, emptySet())

    private fun folds(text: String) = foldable(superseded(reply("update", text))) == setOf("update")

    @Test fun onlyAutomatedUserTurnsAreBackgroundTriggers() {
        listOf(ping, "[Message from CLI]: Work Hypertask Board 15 now", crossSession).forEach {
            assertTrue(it, isBackgroundTriggerMessage(user("u", it)))
            assertFalse(it, isBackgroundTriggerMessage(reply("a", it)))
        }
        listOf("yes go ahead", "why did [Worker done] show up", "[Message from Lead (9ca9)]: no routing footer", "").forEach {
            assertFalse(it, isBackgroundTriggerMessage(user("u", it)))
        }
    }

    @Test fun oldShortRepliesFoldAndTheNewestNeverDoes() {
        val first = listOf(user("ping-1", ping), reply("first", "Worker one is done."))
        assertEquals(emptySet<String>(), foldable(first))
        val second = first + listOf(user("ping-2", crossSession), reply("second", "Still running."))
        assertEquals(setOf("first"), foldable(second))
        val third = second + listOf(user("human", "thanks"), reply("third", "Welcome."))
        assertEquals(setOf("first", "second"), foldable(third))
        assertEquals(setOf("update"), foldable(superseded(reply("update", "Merged."), crossSession)))
    }

    @Test fun aToolOnlyTurnDoesNotSupersedeTheNewestWords() {
        val messages = listOf(user("ping", ping), reply("update", "Merged."), reply("tools", "", listOf(tool())))
        assertEquals(emptySet<String>(), foldable(messages))
    }

    @Test fun repliesThatMayAnswerAPersonNeverFold() {
        val direct = listOf(user("human", "is it done"), reply("answer", "Yes, it is live."), user("ping", ping), reply("newer", newer))
        assertEquals(emptySet<String>(), foldable(direct))
        val pingInBetween = listOf(
            user("human", "is it done"),
            user("ping", ping),
            reply("answer", "Yes, it is live."),
            reply("more", "The release is out."),
            user("ping-2", ping),
            reply("newer", newer),
        )
        assertEquals(emptySet<String>(), foldable(pingInBetween))
        val thumbsUp = listOf(
            reply("start", "Ready."),
            user("like", "👍 to: Ready."),
            reply("answer", "Shipping it now."),
            user("ping", ping),
            reply("newer", newer),
        )
        assertEquals(emptySet<String>(), foldable(thumbsUp))
        assertEquals(emptySet<String>(), foldable(listOf(reply("cut", "Done."), reply("newer", newer))))
    }

    @Test fun problemsAndQuestionsNeverFold() {
        assertTrue(folds("Merged and released."))
        listOf(
            "Should I merge it?",
            "Merge it？",
            "Is this right (yes or no?)",
            "See [the ticket](https://example.com/a)?",
            "The build failed.",
            "Error in the release job.",
            "Blocked: the key is missing.",
            "The worker panicked.",
            "Alert from the server.",
            "Reverted the change.",
            "The link is broken.",
            "Access denied.",
            "I cannot reach the host.",
            "I can't reach the host.",
            "I can’t reach the host.",
            "I couldn’t reach the host.",
            "Warning: disk is nearly full.",
            "Two tickets are waiting on you.",
        ).forEach { assertFalse(it, folds(it)) }
    }

    @Test fun aLinkQueryIsNotAQuestion() {
        assertFalse(asksAQuestion("Merged https://example.com/project?id=1"))
        assertTrue(folds("Merged https://example.com/project?id=1"))
        assertTrue(asksAQuestion("Merged https://example.com/project?"))
        assertTrue(asksAQuestion("what?now"))
    }

    @Test fun statusFooterLinksDoNotKeepAReplyOpen() {
        assertEquals("Merged.", withoutStatusFooter("Merged.\n\nBoard: [Fifteen](https://example.com/15)\nOpen: 3\n"))
        assertTrue(folds("**Merged.** Next ticket started.\n\n$footer"))
        assertTrue(folds("a".repeat(360) + "\n\n" + footer))
        assertTrue(folds("one\ntwo\nthree\nfour\nfive\n\n$footer"))
        assertFalse(folds(footer))
        assertFalse(folds("Merge it?\n\n$footer"))
    }

    @Test fun longOrRichRepliesNeverFold() {
        assertTrue(folds("é".repeat(360)))
        assertFalse(folds("é".repeat(361)))
        assertTrue(folds("one\ntwo\n\nthree\nfour\nfive"))
        assertFalse(folds("one\ntwo\nthree\nfour\nfive\nsix"))
        listOf(
            "Changed:\n```rust\nlet a = 1;\n```",
            "Changed:\n~~~\na\n~~~",
            "| Lane | Left |\n| --- | --- |\n| A | 3 |",
            "Lane | Left\n--- | ---\nA | 3",
            "![shot](shot.png)",
            "Proof: https://screencast2.com/abc.png",
            "Proof: [shot](https://screencast2.com/abc.png)",
        ).forEach { assertFalse(it, folds(it)) }
        listOf(
            MultibotMessageBlock.Image(null, "/tmp/a.png", ""),
            MultibotMessageBlock.QuestionPrompt("p", "", emptyList()),
            MultibotMessageBlock.Unknown("chart", "{}"),
            tool(diff = MultibotDiffBlock("a.kt", 1, 0, listOf("+a"), 0)),
            tool(status = "error"),
        ).forEach { block ->
            val update = reply("update", "Done.", listOf(MultibotMessageBlock.Text("Done."), block))
            assertEquals(block.toString(), emptySet<String>(), foldable(superseded(update)))
        }
        val quiet = reply("update", "Done.", listOf(MultibotMessageBlock.Text("Done."), tool()))
        assertEquals(setOf("update"), foldable(superseded(quiet)))
    }

    @Test fun findHitsNeverFold() {
        assertEquals(emptySet<String>(), foldableBackgroundReplyIds(superseded(reply("update", "Merged.")), setOf("update")))
    }

    @Test fun theNewestVisibleReplyStaysOpenWhenANewerOneIsHidden() {
        val messages = superseded(reply("update", "Merged."))
        assertEquals(setOf("update"), foldableVisibleIds(messages, messages, emptySet()))
        assertEquals(emptySet<String>(), foldableVisibleIds(messages, messages.dropLast(1), emptySet()))
        val empty = messages.dropLast(1) + reply("empty", "")
        assertEquals(emptySet<String>(), foldableVisibleIds(empty, empty, emptySet()))
    }

    @Test fun thePreviewIsTheFirstRealLineWithoutMarkdown() {
        assertEquals("Merged Fold updates", foldedUpdatePreview("\n- **Merged** [Fold updates](https://example.com/1)\nmore"))
        assertEquals("Status", foldedUpdatePreview("## Status\nmore"))
        assertEquals("", foldedUpdatePreview(" \n"))
        val long = foldedUpdatePreview("word ".repeat(60))
        assertTrue(long, long.length <= 90 && long.endsWith("…"))
    }

    @Test fun theCommandPaletteTogglesFolding() {
        var toggles = 0
        val actions = PaletteActions(
            newSession = {}, newWorkspace = {}, openSettings = {}, voiceSettings = {}, setTheme = {},
            selectBucket = {}, unreadOnly = false, toggleUnreadOnly = {}, refresh = {}, aiUsage = {},
            releaseNotes = {}, account = PaletteAccount(true, {}, {}), theme = AppTheme.DARK,
            toggleFoldOldBackgroundUpdates = { toggles++ },
        )
        val command = globalPaletteCommands(actions).single { it.label == "Fold old background updates" }
        assertEquals("On", command.detail)
        assertEquals("Off", globalPaletteCommands(actions.copy(foldOldBackgroundUpdates = false)).single { it.id == command.id }.detail)
        listOf("collapse status replies", "fold updates", "background updates").forEach {
            assertNotNull(it, CommandPaletteRanking.score(command, it))
        }
        command.onRun()
        assertEquals(1, toggles)
    }
}
