package dev.multiprompt.companion.model

import dev.multiprompt.companion.reader.MultibotGitHubRepoSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NewSessionLauncherTest {
    private val vps = host("vps", "hypertask-vps")
    private val hetzner = host("hz", "Hetzner")
    private val plain = HostProfile("ssh", "Old Box", "c.example.com", username = "u", keySecretId = "k3")
    private val hosts = listOf(vps, hetzner, plain)
    private val repo = MultibotGitHubRepoSummary("Acme/Launcher", "https://github.com/Acme/Launcher", "Rocket tools", true)

    private fun host(id: String, label: String) =
        HostProfile(id, label, "$id.example.com", username = "u", keySecretId = "k-$id", backend = HostBackend.MULTIBOT)

    private fun filter(query: String, scope: LauncherScope = LauncherScope.All) = resolveFilter(scope, query, hosts)

    @Test
    fun scopesListAllThenHostsThenGitHub() {
        val hostScopes = hosts.map { LauncherScope.Host(it.id) }
        assertEquals(listOf(LauncherScope.All) + hostScopes, availableScopes(hosts, false))
        assertEquals(listOf(LauncherScope.All) + hostScopes + LauncherScope.GitHub, availableScopes(hosts, true))
    }

    @Test
    fun cyclingWrapsInBothDirections() {
        val scopes = availableScopes(listOf(vps), true)
        assertEquals(LauncherScope.Host("vps"), cycleScope(LauncherScope.All, scopes))
        assertEquals(LauncherScope.All, cycleScope(LauncherScope.GitHub, scopes))
        assertEquals(LauncherScope.GitHub, cycleScope(LauncherScope.All, scopes, backwards = true))
        assertEquals(LauncherScope.All, cycleScope(LauncherScope.Host("vps"), scopes, backwards = true))
    }

    @Test
    fun prefixesNarrowTheScopeAndLeaveTheRestOfTheQuery() {
        assertEquals(ResolvedLauncherFilter(LauncherScope.GitHub, "Rocket", listOf("rocket")), filter("gh:Rocket"))
        assertEquals(ResolvedLauncherFilter(LauncherScope.GitHub, "", emptyList()), filter("GitHub: "))
        assertEquals(ResolvedLauncherFilter(LauncherScope.Host("vps"), "notes", listOf("notes")), filter("@hyper notes"))
        assertEquals(ResolvedLauncherFilter(LauncherScope.Host("hz"), "notes", listOf("notes")), filter("hetzner: notes"))
        assertEquals(ResolvedLauncherFilter(LauncherScope.Host("ssh"), "notes", listOf("notes")), filter("Old Box:notes"))
        assertEquals(LauncherScope.Host("ssh"), filter("@old-box").scope)
    }

    @Test
    fun plainQueriesKeepTheActiveScopeAndSplitIntoTokens() {
        val scope = LauncherScope.Host("hz")
        assertEquals(ResolvedLauncherFilter(scope, "My  App", listOf("my", "app")), filter(" My  App ", scope))
        assertEquals(ResolvedLauncherFilter(LauncherScope.All, "@nobody x", listOf("@nobody", "x")), filter("@nobody x"))
        assertEquals("https://github.com/a/b", filter("https://github.com/a/b").query)
        assertEquals("git@github.com:a/b.git", filter("git@github.com:a/b.git").query)
    }

    @Test
    fun gitHubRemotesNormalizeToASlug() {
        listOf(
            "https://github.com/Acme/Launcher",
            "https://github.com/Acme/Launcher.git",
            "https://token@github.com/Acme/Launcher.git/",
            "git@github.com:Acme/Launcher.git",
            "ssh://git@github.com:22/Acme/Launcher.git",
        ).forEach { assertEquals(it, "acme/launcher", normalizeGitHubRemoteSlug(it)) }
        listOf("", "https://gitlab.com/a/b.git", "git@gitlab.com:a/b.git", "https://github.com/a", "https://github.com/a/b/c", "a/b")
            .forEach { assertNull(it, normalizeGitHubRemoteSlug(it)) }
    }

    @Test
    fun checkoutsAttachByRemoteOrFolderName() {
        val merged = mergeGitHubReposWithCheckouts(
            hosts,
            listOf(repo),
            mapOf("vps" to mapOf("/p/a-worktree" to "git@github.com:acme/launcher.git", "/p/Launcher" to "https://github.com/acme/launcher")),
            mapOf("hz" to listOf("/srv/Launcher", "/srv/other"), "ssh" to listOf("/x/Launcher")),
        ).single()
        assertEquals(listOf(vps to "/p/Launcher", vps to "/p/a-worktree", hetzner to "/srv/Launcher"), merged.clonedOn)
        assertEquals("On hypertask-vps, Hetzner · Private · Rocket tools", formatGitHubRepoDetail(merged))
    }

    @Test
    fun aSameNamedFolderOfAnotherRepoIsNotACheckout() {
        val merged = mergeGitHubReposWithCheckouts(
            hosts,
            listOf(repo),
            mapOf("vps" to mapOf("/p/Launcher" to "https://github.com/else/launcher.git")),
            mapOf("vps" to listOf("/p/Launcher")),
        ).single()
        assertEquals(emptyList<Pair<HostProfile, String>>(), merged.clonedOn)
    }

    @Test
    fun detailTextStaysConcise() {
        assertEquals("Private · Rocket tools", formatGitHubRepoDetail(MergedGitHubRepo(repo, emptyList())))
        assertEquals("Rocket tools", formatGitHubRepoDetail(MergedGitHubRepo(repo.copy(isPrivate = false), emptyList())))
        val bare = repo.copy(isPrivate = false, description = "")
        assertEquals("Acme/Launcher", formatGitHubRepoDetail(MergedGitHubRepo(bare, emptyList())))
        assertEquals("On Hetzner", formatGitHubRepoDetail(MergedGitHubRepo(bare, listOf(hetzner to "/srv/Launcher"))))
    }

    private val recents = listOf(
        RecentFolder("hz", "Hetzner", "/srv/zebra"),
        RecentFolder("vps", "hypertask-vps", "/p/notes"),
        RecentFolder("gone", "Gone", "/p/lost"),
    )
    private val dirs = mapOf("vps" to listOf("/p/notes/", "/p/beta"), "hz" to listOf("/srv/Alpha", "/srv/zebra"))

    private fun paths(filter: ResolvedLauncherFilter) = collectFolders(hosts, recents, dirs, filter).map { it.hostId to it.path }

    @Test
    fun foldersKeepRecentOrderThenAddUnvisitedOnes() {
        val folders = collectFolders(hosts, recents, dirs, filter(""))
        assertEquals(listOf("zebra", "notes", "Alpha", "beta"), folders.map { it.name })
        assertEquals(listOf(true, true, false, false), folders.map { it.isRecent })
        assertEquals(listOf(2, 1, 0, 0), folders.map { it.recentScore })
    }

    @Test
    fun foldersFollowTheScopeAndEveryToken() {
        assertEquals(listOf("vps" to "/p/notes", "vps" to "/p/beta"), paths(filter("", LauncherScope.Host("vps"))))
        assertEquals(emptyList<Pair<String, String>>(), paths(filter("", LauncherScope.GitHub)))
        assertEquals(listOf("hz" to "/srv/Alpha"), paths(filter("alpha HETZ")))
        assertEquals(emptyList<Pair<String, String>>(), paths(filter("alpha vps")))
    }

    @Test
    fun repositoriesFilterByTokensAndHideOpenCheckoutsWhileBrowsingAHost() {
        val entry = MergedGitHubRepo(repo, listOf(vps to "/p/Launcher"))
        val entries = listOf(entry)
        assertEquals(entries, filterGitHubRepos(entries, filter("rocket hypertask")))
        assertEquals(emptyList<MergedGitHubRepo>(), filterGitHubRepos(entries, filter("rocket missing")))
        assertEquals(emptyList<MergedGitHubRepo>(), filterGitHubRepos(entries, filter("", LauncherScope.Host("vps"))))
        assertEquals(entries, filterGitHubRepos(entries, filter("rocket", LauncherScope.Host("vps"))))
        assertEquals(entries, filterGitHubRepos(entries, filter("", LauncherScope.Host("hz"))))
    }

    private fun actions(filter: ResolvedLauncherFilter, on: List<HostProfile> = hosts, remotes: Map<String, Map<String, String>> = emptyMap()) =
        createActions(filter, on, dirs, remotes)

    @Test
    fun createNeedsAQueryAndAMultibotHostInScope() {
        assertEquals(emptyList<ProjectCreateAction>(), actions(filter("")))
        assertEquals(emptyList<ProjectCreateAction>(), actions(filter("fresh"), listOf(plain)))
        assertEquals(emptyList<ProjectCreateAction>(), actions(filter("fresh", LauncherScope.Host("ssh"))))
        assertEquals(listOf(ProjectCreateAction.Create("fresh")), actions(filter("fresh")))
        assertEquals(
            listOf(ProjectCreateAction.Clone("tool", "https://github.com/acme/tool.git")),
            actions(filter("acme/tool")),
        )
    }

    @Test
    fun takenFoldersAreNotOfferedAgainOnThatHost() {
        assertEquals(emptyList<ProjectCreateAction>(), actions(filter("beta", LauncherScope.Host("vps"))))
        val create = ProjectCreateAction.Create("beta")
        assertEquals(listOf(create), actions(filter("beta")))
        assertEquals(listOf(LauncherDestination(hetzner, null)), createDestinations(create, filter("beta"), hosts, dirs))
        val remotes = mapOf("vps" to mapOf("/p/beta" to "https://example.com/acme/beta.git"))
        assertEquals(
            listOf(ProjectCreateAction.Clone("beta", "https://example.com/acme/beta.git"), create),
            actions(filter("beta", LauncherScope.Host("hz")), remotes = remotes),
        )
    }

    @Test
    fun repositoryDestinationsFollowTheScope() {
        val cloned = MergedGitHubRepo(repo, listOf(vps to "/p/Launcher", vps to "/p/worktree"))
        val open = LauncherDestination(vps, "/p/Launcher")
        val clone = LauncherDestination(hetzner, null)
        assertEquals(listOf(open), repoDestinations(cloned, filter(""), hosts))
        assertEquals(listOf(open, clone), repoDestinations(cloned, filter("", LauncherScope.GitHub), hosts))
        assertEquals(listOf(open), repoDestinations(cloned, filter("", LauncherScope.Host("vps")), hosts))
        assertEquals(listOf(clone), repoDestinations(cloned, filter("", LauncherScope.Host("hz")), hosts))
        assertEquals(emptyList<LauncherDestination>(), repoDestinations(cloned, filter("", LauncherScope.Host("ssh")), hosts))
    }
}
