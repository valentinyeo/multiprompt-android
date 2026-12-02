package dev.multiprompt.companion.data

import dev.multiprompt.companion.model.TmuxSession
import dev.multiprompt.companion.model.Workspace
import org.junit.Assert.assertEquals
import org.junit.Test

class PaletteSearchTest {
    private fun chat(
        name: String,
        title: String,
        usedMs: Long = 1_000L,
        preview: String = "",
        directory: String = "",
    ) = TmuxSession(
        hostId = "host",
        name = name,
        windows = 1,
        attachedClients = 0,
        lastActivityEpochSeconds = usedMs / 1000,
        title = title,
        preview = preview,
        workingDirectory = directory,
        multibotSessionId = name,
        multibotAgent = "claude",
        multibotUpdatedAtMs = usedMs,
    )

    @Test
    fun textRankFollowsDesktopPaletteOrder() {
        assertEquals(4, SessionSearch.paletteTextMatchRank("Android", "android"))
        assertEquals(3, SessionSearch.paletteTextMatchRank("Android app", "andr"))
        assertEquals(2, SessionSearch.paletteTextMatchRank("Multi Bot Android", "andr"))
        assertEquals(2, SessionSearch.paletteTextMatchRank("multi-android", "andr"))
        assertEquals(1, SessionSearch.paletteTextMatchRank("Wandr notes", "andr"))
        assertEquals(0, SessionSearch.paletteTextMatchRank("Desktop", "andr"))
        assertEquals(0, SessionSearch.paletteTextMatchRank("and", "andr"))
        assertEquals(0, SessionSearch.paletteTextMatchRank("Android", "   "))
        assertEquals(4, SessionSearch.paletteTextMatchRank("ANDROID", "  android "))
    }

    @Test
    fun previewProseNeverMatches() {
        val desktop = chat("mb-desktop", "Multi Bot Desktop", preview = "Shipped the Android build")
        val android = chat("mb-mobile", "Multi Bot Android")

        assertEquals(0, SessionSearch.matchRank(desktop, "andr"))
        assertEquals(listOf(android), SessionSearch.rankPalette(listOf(desktop, android), "andr"))
    }

    @Test
    fun folderLeafAgentLabelAndSessionNameAreSearched() {
        val folder = chat("one", "Alpha", directory = "/home/valentin/projects/hypertasks/")
        val parent = chat("two", "Beta", directory = "/home/valentin/projects/other")
        val named = chat("live-pi_probe", "Gamma")

        assertEquals(3, SessionSearch.matchRank(folder, "hyper"))
        assertEquals(0, SessionSearch.matchRank(parent, "valentin"))
        assertEquals(3, SessionSearch.matchRank(folder, "clau"))
        assertEquals(4, SessionSearch.matchRank(named, "live-pi_probe"))
    }

    @Test
    fun rankBeatsRecencyAndRecencyBeatsTitle() {
        val substring = chat("s", "Wandr notes", usedMs = 9_000L)
        val wordStart = chat("w", "Multi Bot Android", usedMs = 5_000L)
        val prefix = chat("p", "Android app", usedMs = 1_000L)
        val exact = chat("e", "Andr", usedMs = 500L)
        val olderPrefix = chat("p2", "Android zeta", usedMs = 800L)
        val tiedB = chat("tb", "Android beta", usedMs = 800L)

        assertEquals(
            listOf("e", "p", "tb", "p2", "w", "s"),
            SessionSearch.rankPalette(listOf(substring, olderPrefix, wordStart, tiedB, prefix, exact), "andr").map { it.name },
        )
    }

    @Test
    fun localUseCountsAsRecency() {
        val older = chat("older", "Android one", usedMs = 1_000L)
        val newer = chat("newer", "Android two", usedMs = 2_000L)

        assertEquals(listOf("newer", "older"), SessionSearch.rankPalette(listOf(older, newer), "andr").map { it.name })
        assertEquals(
            listOf("older", "newer"),
            SessionSearch.rankPalette(listOf(older, newer), "andr", mapOf(SessionReadStore.key("host", "older") to 10L)).map { it.name },
        )
    }

    @Test
    fun multiWordQueryNeedsEveryTermAndTakesTheWeakestTerm() {
        val android = chat("a", "Multi Bot Android")
        val desktop = chat("d", "Multi Bot Desktop")
        val phrase = chat("p", "multi android")

        assertEquals(4, SessionSearch.matchRank(phrase, "multi android"))
        assertEquals(2, SessionSearch.matchRank(android, "multi android"))
        assertEquals(0, SessionSearch.matchRank(desktop, "multi android"))
        assertEquals(listOf("p", "a"), SessionSearch.rankPalette(listOf(desktop, android, phrase), "multi android").map { it.name })
    }

    @Test
    fun blankQueryMatchesNothing() {
        assertEquals(emptyList<TmuxSession>(), SessionSearch.rankPalette(listOf(chat("a", "Alpha")), "  "))
    }

    @Test
    fun workspacesRankLiveBeforeArchivedThenByMatch() {
        val archivedExact = Workspace("w1", "Andr", "host", "/a")
        val liveWord = Workspace("w2", "Multi Android", "host", "/b")
        val livePrefix = Workspace("w3", "Android app", "host", "/c")
        val unrelated = Workspace("w4", "Desktop", "host", "/d")

        assertEquals(
            listOf("w3", "w2", "w1"),
            SessionSearch.rankWorkspaces(listOf(archivedExact, liveWord, unrelated, livePrefix), setOf("w1"), "andr").map { it.id },
        )
    }
}
