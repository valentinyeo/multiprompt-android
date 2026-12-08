package dev.multiprompt.companion.ui

import android.app.Application
import dev.multiprompt.companion.data.CommandPaletteStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class CommandPaletteTest {
    private fun command(
        id: String,
        label: String,
        contexts: Set<PaletteContext> = emptySet(),
        keywords: List<String> = emptyList(),
        category: PaletteCategory = PaletteCategory.CHAT,
        detail: String? = null,
    ) = PaletteCommand(id, label, category, contexts, keywords, detail) {}

    @Test
    fun exactPrefixBeatsWordPrefixBeatsSubstringBeatsFuzzy() {
        val prefix = command("prefix", "Night mode")
        val word = command("word", "Obsidian night", keywords = emptyList())
        val substring = command("substring", "Goodnight!")
        val fuzzy = command("fuzzy", "Nebula Insight")
        val prefixScore = CommandPaletteRanking.score(prefix, "night")!!
        val wordScore = CommandPaletteRanking.score(word, "night")!!
        val substringScore = CommandPaletteRanking.score(substring, "night")!!
        val fuzzyScore = CommandPaletteRanking.score(fuzzy, "night")!!
        assertEquals(CommandPaletteRanking.EXACT_PREFIX, prefixScore)
        assertEquals(CommandPaletteRanking.WORD_PREFIX, wordScore)
        assertEquals(CommandPaletteRanking.SUBSTRING, substringScore)
        assertEquals(CommandPaletteRanking.FUZZY, fuzzyScore)
        assertTrue(prefixScore > wordScore)
        assertTrue(wordScore > substringScore)
        assertTrue(substringScore > fuzzyScore)
    }

    @Test
    fun everyQueryTokenMustMatch() {
        val copyChatId = command("copy-chat-id", "Copy Chat ID", keywords = listOf("id", "session", "uuid"))
        val copyCode = command("copy-code", "Copy latest code block")
        assertTrue(CommandPaletteRanking.score(copyChatId, "copy id")!! > 0)
        assertNull(CommandPaletteRanking.score(copyCode, "copy id"))
        assertEquals(2, CommandPaletteRanking.tokens(" copy   id ").size)
    }

    @Test
    fun keywordsCarryTheDesktopAliases() {
        val hibernate = command(
            "chat-hibernate",
            "Hibernate…",
            keywords = listOf("snooze", "remind", "later", "hibernate"),
        )
        val night = command(
            "theme-night",
            "Theme: Night (Obsidian OLED)",
            keywords = listOf("dark", "black", "oled", "night"),
        )
        val dictation = command(
            "toggle-dictation",
            "Toggle dictation",
            keywords = listOf("mic", "voice", "speak", "record"),
        )
        assertTrue(CommandPaletteRanking.score(hibernate, "snooze")!! > 0)
        assertTrue(CommandPaletteRanking.score(night, "oled")!! > 0)
        assertTrue(CommandPaletteRanking.score(dictation, "mic")!! > 0)
        assertNull(CommandPaletteRanking.score(hibernate, "database"))
    }

    @Test
    fun blankQuerySeedsSectionsInDesktopOrder() {
        val commands = listOf(
            command("chat-info", "Chat info", contextsof(PaletteContext.CHAT)),
            command("view-inbox", "View: Inbox", contextsof(PaletteContext.INBOX), category = PaletteCategory.SESSIONS),
            command("theme-day", "Theme: Day (Alabaster Paper)", category = PaletteCategory.SETTINGS),
            command("ai-usage", "AI usage & cost", category = PaletteCategory.ACCOUNT),
        )
        val sections = CommandPaletteRanking.sections(commands, PaletteContext.CHAT, "", null, emptyMap())
        assertEquals("This view", sections.first().title)
        assertEquals(listOf("chat-info"), sections.first().commands.map { it.id })
        assertEquals(PaletteCategory.SESSIONS.label, sections[1].title)
        assertEquals(PaletteCategory.SETTINGS.label, sections[2].title)
        assertEquals(PaletteCategory.ACCOUNT.label, sections[3].title)
    }

    @Test
    fun inboxOwnsItsNativeCommandsInThisView() {
        val commands = listOf(
            command("new-session", "New session", contextsof(PaletteContext.INBOX), category = PaletteCategory.SESSIONS),
            command("chat-info", "Chat info", contextsof(PaletteContext.CHAT)),
        )
        val sections = CommandPaletteRanking.sections(commands, PaletteContext.INBOX, "", null, emptyMap())
        assertEquals(listOf("new-session"), sections.first().commands.map { it.id })
        assertEquals("This view", sections.first().title)
        assertEquals(2, sections.size)
        assertEquals(PaletteCategory.CHAT.label, sections[1].title)
    }

    @Test
    fun roomOwnsItsRoomCommands() {
        val commands = listOf(
            command("edit-room", "Edit room", contextsof(PaletteContext.ROOM), category = PaletteCategory.WORKSPACES),
            command("chat-info", "Chat info", contextsof(PaletteContext.CHAT)),
            command("refresh", "Refresh", contextsof(PaletteContext.ROOM), category = PaletteCategory.SESSIONS),
        )
        val sections = CommandPaletteRanking.sections(commands, PaletteContext.ROOM, "", null, emptyMap())
        assertEquals("This view", sections.first().title)
        assertEquals(setOf("edit-room", "refresh"), sections.first().commands.map { it.id }.toSet())
        assertEquals(PaletteCategory.CHAT.label, sections[1].title)
    }

    @Test
    fun lastUsedCommandIsPinnedOnTopAndFrecencyBreaksTies() {
        val commands = listOf(
            command("chat-info", "Chat info", contextsof(PaletteContext.CHAT)),
            command("chat-done", "Done", contextsof(PaletteContext.CHAT)),
            command("theme-day", "Theme: Day (Alabaster Paper)", category = PaletteCategory.SETTINGS),
        )
        val usage = mapOf(
            "chat-done" to PaletteUsage(count = 3, lastUsedAtMs = 30),
            "chat-info" to PaletteUsage(count = 1, lastUsedAtMs = 10),
            "theme-day" to PaletteUsage(count = 5, lastUsedAtMs = 50),
        )
        val sections = CommandPaletteRanking.sections(commands, PaletteContext.CHAT, "", "chat-done", usage)
        assertEquals("Last used", sections.first().title)
        assertEquals(listOf("chat-done"), sections.first().commands.map { it.id })
        val view = sections.first { it.title == "This view" }
        assertEquals(listOf("chat-info"), view.commands.map { it.id })
        val settings = sections.first { it.title == PaletteCategory.SETTINGS.label }
        assertEquals(listOf("theme-day"), settings.commands.map { it.id })
    }

    @Test
    fun searchRanksContextAndFrecencyAfterMatchQuality() {
        val commands = listOf(
            command("theme-day", "Theme: Day (Alabaster Paper)", category = PaletteCategory.SETTINGS),
            command("chat-theme", "Theme: Night", contextsof(PaletteContext.CHAT), category = PaletteCategory.CHAT),
        )
        val usage = mapOf("theme-day" to PaletteUsage(count = 9, lastUsedAtMs = 90))
        val sections = CommandPaletteRanking.sections(commands, PaletteContext.CHAT, "theme", null, usage)
        assertEquals("Matches", sections.single().title)
        assertEquals(listOf("chat-theme", "theme-day"), sections.single().commands.map { it.id })
    }

    @Test
    fun unmatchedSearchReturnsNoSections() {
        val commands = listOf(command("chat-info", "Chat info", contextsof(PaletteContext.CHAT)))
        assertTrue(CommandPaletteRanking.sections(commands, PaletteContext.CHAT, "zzzz", null, emptyMap()).isEmpty())
    }

    @Test
    fun disabledCommandsAreNeverPinnedAsLastUsed() {
        val disabled = PaletteCommand("chat-done", "Done", PaletteCategory.CHAT, contextsof(PaletteContext.CHAT), enabled = false) {}
        val sections = CommandPaletteRanking.sections(listOf(disabled), PaletteContext.CHAT, "", "chat-done", emptyMap())
        assertEquals(listOf("This view"), sections.map { it.title })
    }

    @Test
    fun storePersistsUsageAcrossInstances() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences(CommandPaletteStore.PREFERENCES, 0).edit().clear().commit()
        val first = CommandPaletteStore(context)
        first.record("new-session", nowMs = 1_000L)
        first.record("new-session", nowMs = 2_000L)
        first.record("theme-day", nowMs = 3_000L)
        val second = CommandPaletteStore(context)
        assertEquals("theme-day", second.lastUsedId())
        assertEquals(PaletteUsage(count = 2, lastUsedAtMs = 2_000L), second.usage()["new-session"])
        assertEquals(PaletteUsage(count = 1, lastUsedAtMs = 3_000L), second.usage()["theme-day"])
    }

    @Test
    fun storeKeepsTheMostUsedHundredEntries() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences(CommandPaletteStore.PREFERENCES, 0).edit().clear().commit()
        val store = CommandPaletteStore(context)
        repeat(CommandPaletteStore.MAX_ENTRIES + 5) { index ->
            store.record("command-$index", nowMs = index.toLong())
        }
        assertEquals(CommandPaletteStore.MAX_ENTRIES, store.usage().size)
        assertTrue(store.usage().containsKey("command-${CommandPaletteStore.MAX_ENTRIES + 4}"))
    }

    @Test
    fun latestCodeBlockFindsTheLastFence() {
        val first = "Intro\n\n```kotlin\nval a = 1\n```\n"
        val second = "Done\n\n```bash\nnpm test\n```\n"
        assertEquals("npm test", LatestCodeBlock.latest(listOf(first, second)))
        assertEquals("val a = 1", LatestCodeBlock.latest(listOf(first)))
        assertNull(LatestCodeBlock.latest(listOf("no fences here")))
        assertNull(LatestCodeBlock.block("```\n```"))
    }

    private fun contextsof(vararg context: PaletteContext): Set<PaletteContext> = context.toSet()
}
