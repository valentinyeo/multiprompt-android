package dev.multiprompt.companion.model

import dev.multiprompt.companion.account.FAVORITES_SPLIT_ID
import dev.multiprompt.companion.account.FREQUENT_SPLIT_ID
import dev.multiprompt.companion.data.SessionReadStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LauncherFolderRankTest {
    private val alpha = host("a", "Alpha")
    private val beta = host("b", "Beta")
    private val hosts = listOf(alpha, beta)

    private fun host(id: String, label: String) =
        HostProfile(id, label, "$id.example.com", username = "u", keySecretId = "k-$id", backend = HostBackend.MULTIBOT)

    private fun chat(hostId: String, cwd: String, inWorkspace: Boolean = false, activityMs: Long = 1L) =
        LauncherSessionSignal(hostId, cwd, inWorkspace, activityMs)

    private fun paths(
        dirs: Map<String, List<String>>,
        signals: LauncherFolderSignals = LauncherFolderSignals(),
        query: String = "",
        recents: List<RecentFolder> = emptyList(),
    ) = collectFolders(hosts, recents, dirs, resolveFilter(LauncherScope.All, query, hosts), signals)
        .map { "${it.hostId}:${it.path}" }

    @Test
    fun workspaceFoldersComeBeforeBusierFoldersElsewhere() {
        val dirs = mapOf("a" to listOf("/p/busy", "/p/idle"), "b" to listOf("/p/mine", "/p/neighbour", "/p/ruled"))
        val signals = LauncherFolderSignals(
            activeWorkspaceName = "Shop",
            folderRules = listOf(LauncherFolderRule("Shop", "b", "/p/ruled/", true)),
            sessions = List(5) { chat("a", "/p/busy") } + chat("b", "/p/mine/", inWorkspace = true),
        )
        assertEquals(listOf("b:/p/mine", "b:/p/ruled", "b:/p/neighbour", "a:/p/busy", "a:/p/idle"), paths(dirs, signals))
    }

    @Test
    fun workspaceNamesMatchWholeWordsOnly() {
        assertEquals(LauncherNameMatch.EXACT, launcherNameMatch("Multi Bot", "multibot"))
        assertEquals(LauncherNameMatch.EXACT, launcherNameMatch("multibot", "Multi-Bot"))
        assertEquals(LauncherNameMatch.PREFIX, launcherNameMatch("Hypertask", "hypertask-mobile"))
        assertEquals(LauncherNameMatch.NONE, launcherNameMatch("Inne", "inner"))
        assertEquals(LauncherNameMatch.NONE, launcherNameMatch("Hypertask Mobile", "hypertask"))
        assertEquals(LauncherNameMatch.NONE, launcherNameMatch(" - ", "notes"))
    }

    @Test
    fun exactWorkspaceNameComesBeforeAPrefix() {
        val dirs = mapOf("a" to listOf("/p/another", "/p/app-mobile", "/p/app", "/p/apple"))
        assertEquals(
            listOf("a:/p/app", "a:/p/app-mobile", "a:/p/another", "a:/p/apple"),
            paths(dirs, LauncherFolderSignals(activeWorkspaceName = "App")),
        )
    }

    @Test
    fun pseudoWorkspacesFallBackToTheCurrentHostThenUsageAndRecency() {
        val dirs = mapOf(
            "a" to listOf("/p/busy", "/p/quiet"),
            "b" to listOf("/p/all", "/p/favorites", "/p/general", "/p/once", "/p/twice", "/p/fresh"),
        )
        val sessions = List(9) { chat("a", "/p/busy", inWorkspace = true) } +
            List(2) { chat("b", "/p/twice") } + chat("b", "/p/once", activityMs = 5L) + chat("b", "/p/fresh", activityMs = 9L)
        val expected = listOf(
            "b:/p/twice", "b:/p/fresh", "b:/p/once", "b:/p/all", "b:/p/favorites", "b:/p/general", "a:/p/busy", "a:/p/quiet",
        )
        listOf(null, "All", "Favorites", "General").forEach { name ->
            assertEquals(name, expected, paths(dirs, LauncherFolderSignals(name, sessions = sessions, currentHostId = "b")))
        }
    }

    @Test
    fun currentFolderBreaksTiesInsideTheWorkspaceAndHomeHostTiers() {
        val dirs = mapOf("a" to listOf("/p/one", "/p/two", "/p/zed"))
        val home = LauncherFolderSignals(currentHostId = "a", currentCwd = "/p/two/")
        assertEquals(listOf("a:/p/two", "a:/p/one", "a:/p/zed"), paths(dirs, home))
        val workspace = LauncherFolderSignals(
            activeWorkspaceName = "Shop",
            sessions = listOf(chat("a", "/p/one", true, 9L), chat("a", "/p/two", true, 1L)) + List(2) { chat("a", "/p/zed", true, 5L) },
            currentHostId = "a",
            currentCwd = "/p/two",
        )
        assertEquals(listOf("a:/p/zed", "a:/p/two", "a:/p/one"), paths(dirs, workspace))
    }

    @Test
    fun chatsInSubfoldersCountForTheirProjectUnlessTheSubfolderIsListed() {
        val dirs = mapOf("a" to listOf("/home/u/projects/app", "/home/u/projects/site", "/home/u/projects/site/web"))
        val signals = LauncherFolderSignals(
            sessions = List(2) { chat("a", "/home/u/projects/site/web") } + chat("a", "/home/u/projects/app/src"),
        )
        assertEquals(
            listOf("a:/home/u/projects/site/web", "a:/home/u/projects/app", "a:/home/u/projects/site"),
            paths(dirs, signals),
        )
    }

    @Test
    fun theDeepestFolderRuleDecidesTheWorkspace() {
        val dirs = mapOf("a" to listOf("/srv/app/child", "/srv/app/other/x", "/srv/apple"))
        val signals = LauncherFolderSignals(
            activeWorkspaceName = "Shop",
            folderRules = listOf(
                LauncherFolderRule("Shop", "a", "/srv/app", true),
                LauncherFolderRule("Else", "a", "/srv/app/other", true),
            ),
        )
        assertEquals(listOf("a:/srv/app/child", "a:/srv/apple", "a:/srv/app/other/x"), paths(dirs, signals))
    }

    @Test
    fun aRuleForEveryHostDoesNotMakeEveryHostAHomeHost() {
        val dirs = mapOf("a" to listOf("/p/first"), "b" to listOf("/p/second"))
        val signals = LauncherFolderSignals(
            activeWorkspaceName = "Shop",
            folderRules = hosts.map { LauncherFolderRule("Shop", it.id, "/srv/shop", false) },
            currentHostId = "b",
        )
        assertEquals(listOf("b:/p/second", "a:/p/first"), paths(dirs, signals))
    }

    @Test
    fun pathsNormalizeSlashesWhitespaceAndHome() {
        assertEquals("/p/app", normalizeLauncherPath(" /p//app/ "))
        assertEquals("/", normalizeLauncherPath("/"))
        assertEquals("C:/work/app", normalizeLauncherPath("C:\\work\\app"))
        assertEquals("/home/u/app", normalizeLauncherPath("~/app/", "u"))
        assertEquals("/root", normalizeLauncherPath("~", "root"))
        assertEquals("~/app", normalizeLauncherPath("~/app"))
        assertNull(normalizeLauncherPath("  "))
        val dirs = mapOf("a" to listOf("/home/u/app", "/home/u/zoo"))
        val signals = LauncherFolderSignals("Shop", listOf(LauncherFolderRule("Shop", "a", "~/zoo", true)))
        assertEquals(listOf("a:/home/u/zoo", "a:/home/u/app"), paths(dirs, signals))
    }

    @Test
    fun searchQualityComesFirstAndTiesKeepTheUsageOrder() {
        val dirs = mapOf("a" to listOf("/p/notes/log", "/p/my-notes", "/p/notes-b", "/p/notes-a", "/p/notes"))
        val signals = LauncherFolderSignals(
            sessions = List(3) { chat("a", "/p/notes/log") } + List(2) { chat("a", "/p/my-notes") } + chat("a", "/p/notes-b"),
        )
        assertEquals(
            listOf("a:/p/notes", "a:/p/notes-b", "a:/p/notes-a", "a:/p/my-notes", "a:/p/notes/log"),
            paths(dirs, signals, "Notes"),
        )
        assertEquals(LauncherTextMatch.EXACT, launcherTextMatch("/p/Notes", listOf("/p/notes/")))
        assertEquals(LauncherTextMatch.IN_LEAF, launcherTextMatch("/p/my-notes", listOf("notes", "my")))
        assertEquals(LauncherTextMatch.ELSEWHERE, launcherTextMatch("/p/notes/log", listOf("notes", "log")))
    }

    @Test
    fun equalSearchMatchesKeepWorkspaceFoldersFirst() {
        val dirs = mapOf("a" to listOf("/p/web-busy"), "b" to listOf("/p/web-mine"))
        val signals = LauncherFolderSignals(
            activeWorkspaceName = "Shop",
            sessions = List(4) { chat("a", "/p/web-busy") } + chat("b", "/p/web-mine", inWorkspace = true),
        )
        assertEquals(listOf("b:/p/web-mine", "a:/p/web-busy"), paths(dirs, signals, "web"))
    }

    @Test
    fun withoutSignalsRecentFoldersStayAheadOfUnusedOnes() {
        val recents = listOf(RecentFolder("b", "Beta", "/p/zebra"), RecentFolder("a", "Alpha", "/p/notes"))
        val dirs = mapOf("a" to listOf("/p/notes/", "/p/apple"), "b" to listOf("/p/zebra"))
        assertEquals(listOf("b:/p/zebra", "a:/p/notes", "a:/p/apple"), paths(dirs, recents = recents))
    }

    private fun session(name: String) =
        TmuxSession("a", name, 1, 0, lastActivityEpochSeconds = 7L, workingDirectory = "/p/$name")

    private fun signals(selected: String?, general: String? = null) = launcherFolderSignals(
        selectedWorkspace = selected,
        generalWorkspace = general,
        sessions = listOf(
            session("replied").copy(multibotLastAssistantMs = 50L, multibotUpdatedAtMs = 60L),
            session("updated").copy(multibotUpdatedAtMs = 60L),
            session("plain"),
            session("archived").copy(multibotArchived = true),
            session("dissolved"),
        ),
        sessionWorkspaces = mapOf(
            SessionReadStore.key("a", "replied") to "Shop",
            SessionReadStore.key("a", "updated") to "Home",
            SessionReadStore.key("a", "plain") to "Else",
        ),
        dissolvedKeys = setOf(SessionReadStore.key("a", "dissolved")),
        currentChat = session("plain"),
        folderRules = emptyList(),
    )

    @Test
    fun liveChatsBecomeSignals() {
        val result = signals("Shop")
        assertEquals("Shop", result.activeWorkspaceName)
        assertEquals(
            listOf(chat("a", "/p/replied", true, 50L), chat("a", "/p/updated", false, 60L), chat("a", "/p/plain", false, 7000L)),
            result.sessions,
        )
        assertEquals("a" to "/p/plain", result.currentHostId to result.currentCwd)
    }

    @Test
    fun tabsThatAreNotWorkspacesGiveNoActiveWorkspace() {
        listOf(signals(null), signals(FAVORITES_SPLIT_ID), signals(FREQUENT_SPLIT_ID), signals("Home", general = "Home")).forEach {
            assertNull(it.activeWorkspaceName)
            assertEquals(emptyList<LauncherSessionSignal>(), it.sessions.filter(LauncherSessionSignal::inActiveWorkspace))
        }
    }
}
