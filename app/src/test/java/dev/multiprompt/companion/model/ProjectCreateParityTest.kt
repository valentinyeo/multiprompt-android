package dev.multiprompt.companion.model

import dev.multiprompt.companion.reader.MultibotGitHubRepoSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectCreateParityTest {
    private val github = "https://github.com/valentinyeo/calorie-mcp.git"

    @Test
    fun validNamesMatchTheDaemonRule() {
        listOf("calorie-mcp", "a", "repo.v2", "my_app", "X1", "a".repeat(128)).forEach {
            assertTrue(it, ProjectCreate.isValidNewProjectName(it))
        }
        listOf(
            "", ".", "..", ".hidden", "-flag", "../evil", "a/b", "a\\b", "a..b", "with space",
            "ümlaut", "a".repeat(129),
        ).forEach { assertFalse(it, ProjectCreate.isValidNewProjectName(it)) }
    }

    @Test
    fun normalizeNewProjectNameSlugsSpaces() {
        listOf(
            "my cool app" to "my-cool-app",
            "  My   Cool  App  " to "my-cool-app",
            "MyApp" to "MyApp",
            "My App - " to "my-app",
        ).forEach { (raw, expected) ->
            assertEquals(raw, expected, ProjectCreate.normalizeNewProjectName(raw))
        }
        listOf(
            "", "   ", "-flag app", ".hidden app", "a/b c", "a\\b c", "a..b c", "ümlaut app", "--- ---",
        ).forEach { assertNull(it, ProjectCreate.normalizeNewProjectName(it)) }
    }

    @Test
    fun spacesCreateActionsSkipTakenFolders() {
        assertEquals(
            listOf(ProjectCreateAction.Create("my-cool-app")),
            ProjectCreate.projectCreateActions("my cool app", listOf("/home/me/projects/other")),
        )
        assertTrue(
            ProjectCreate.projectCreateActions("my cool app", listOf("/home/me/projects/my-cool-app")).isEmpty(),
        )
    }

    @Test
    fun cloneQueriesInferTheFolder() {
        listOf(
            "valentinyeo/calorie-mcp" to github,
            "valentinyeo/calorie-mcp.git" to github,
            github to github,
            "https://github.com/valentinyeo/calorie-mcp/" to "https://github.com/valentinyeo/calorie-mcp/",
            "http://git.example/team/calorie-mcp.git" to "http://git.example/team/calorie-mcp.git",
            "git@github.com:valentinyeo/calorie-mcp.git" to "git@github.com:valentinyeo/calorie-mcp.git",
            "ssh://git@host.example/team/calorie-mcp" to "ssh://git@host.example/team/calorie-mcp",
        ).forEach { (query, url) ->
            assertEquals(query, Pair(url, "calorie-mcp"), ProjectCreate.parseCloneQuery(query))
        }
    }

    @Test
    fun cloneQueriesRejectPathsFlagsAndPlainNames() {
        listOf(
            "", "calorie-mcp", "../evil", "-flag", "-o/evil", "owner/repo/extra", "owner/",
            "/repo", "owner/../x", "owner/repo name", "https://github.com", "https://github.com/",
            "git@github.com:repo", "git@:owner/repo", "file:///tmp/repo",
        ).forEach { assertNull(it, ProjectCreate.parseCloneQuery(it)) }
    }

    @Test
    fun cloneActionsSkipExistingFolders() {
        val actions = ProjectCreate.projectCreateActions("valentinyeo/calorie-mcp", listOf("/home/me/projects/calorie-mcp"))
        assertTrue(actions.toString(), actions.isEmpty())
        val fresh = ProjectCreate.projectCreateActions("valentinyeo/calorie-mcp", listOf("/home/me/projects/other"))
        assertEquals(listOf(ProjectCreateAction.Clone("calorie-mcp", github)), fresh)
    }

    @Test
    fun createActionsNeedAValidFreeName() {
        assertEquals(
            listOf(ProjectCreateAction.Create("calorie-mcp")),
            ProjectCreate.projectCreateActions("calorie-mcp", listOf("/home/me/projects/other")),
        )
        assertTrue(ProjectCreate.projectCreateActions("../evil", emptyList()).isEmpty())
        assertTrue(ProjectCreate.projectCreateActions("   ", emptyList()).isEmpty())
        assertTrue(ProjectCreate.projectCreateActions("calorie-mcp", listOf("/home/me/projects/calorie-mcp")).isEmpty())
    }

    @Test
    fun otherHostRemotesOfferCrossHostClones() {
        val remotes = mapOf(
            "/home/me/projects/calorie-mcp" to github,
            "/home/me/projects/calorie-web" to "https://github.com/valentinyeo/calorie-web.git",
            "/home/me/projects/broken" to "/tmp/local-only",
        )
        assertEquals(
            listOf(
                ProjectCreateAction.Clone("calorie-mcp", github),
                ProjectCreateAction.Clone("calorie-web", "https://github.com/valentinyeo/calorie-web.git"),
                ProjectCreateAction.Create("calorie"),
            ),
            ProjectCreate.projectCreateActions("calorie", emptyList(), remotes),
        )
        assertEquals(
            listOf(
                ProjectCreateAction.Clone("calorie-web", "https://github.com/valentinyeo/calorie-web.git"),
                ProjectCreateAction.Create("calorie"),
            ),
            ProjectCreate.projectCreateActions("calorie", listOf("/home/me/projects/calorie-mcp"), remotes),
        )
        assertEquals(
            listOf(ProjectCreateAction.Create("calorie")),
            ProjectCreate.projectCreateActions("calorie", remotes.keys.toList(), remotes),
        )
        assertTrue(
            ProjectCreate.projectCreateActions("calorie", remotes.keys + "/home/me/projects/calorie", remotes).isEmpty(),
        )
    }

    @Test
    fun cloneRowWinsOverCreateForTheSameTypedUrl() {
        val actions = ProjectCreate.projectCreateActions("owner/repo", emptyList())
        assertEquals(listOf(ProjectCreateAction.Clone("repo", "https://github.com/owner/repo.git")), actions)
    }

    @Test
    fun githubRepoFolderAndCloneUrlAreDerived() {
        val repo = MultibotGitHubRepoSummary(" valentinyeo/multiprompt.git/", "https://github.com/valentinyeo/multiprompt/")
        assertEquals("multiprompt", ProjectCreate.githubRepoFolderName(repo))
        assertEquals("https://github.com/valentinyeo/multiprompt.git", ProjectCreate.githubRepoCloneUrl(repo))
        val blankUrl = MultibotGitHubRepoSummary(" valentinyeo/multiprompt ", "   ")
        assertEquals("https://github.com/valentinyeo/multiprompt.git", ProjectCreate.githubRepoCloneUrl(blankUrl))
        val alreadyGit = MultibotGitHubRepoSummary("owner/repo", "https://github.com/owner/repo.git")
        assertEquals("https://github.com/owner/repo.git", ProjectCreate.githubRepoCloneUrl(alreadyGit))
        assertEquals("owner/repo", ProjectCreate.githubRepoFolderName(MultibotGitHubRepoSummary("owner/repo", "")))
    }

    @Test
    fun mergeGitHubReposPrefersNewestAndSortsByUpdatedAtThenName() {
        val older = MultibotGitHubRepoSummary("owner/repo", "", "old", false, "2026-01-01T00:00:00Z")
        val newer = MultibotGitHubRepoSummary(" Owner/Repo ", "", "new", true, "2026-02-01T00:00:00Z")
        val noDate = MultibotGitHubRepoSummary("owner/alpha", "", "alpha")
        val dated = MultibotGitHubRepoSummary("owner/beta", "", "beta", false, "2026-01-15T00:00:00Z")
        val merged = ProjectCreate.mergeGitHubRepos(
            mapOf(
                "host-a" to listOf(older, noDate),
                "host-b" to listOf(newer, dated, MultibotGitHubRepoSummary("owner/gamma", "", "gamma", false, "2026-01-15T00:00:00Z")),
            ),
        )
        assertEquals(listOf("new", "beta", "gamma", "alpha"), merged.map { it.description })
        assertEquals("Owner/Repo", merged.first().nameWithOwner)
        val nullLoses = ProjectCreate.mergeGitHubRepos(
            mapOf("a" to listOf(noDate), "b" to listOf(dated.copy(nameWithOwner = "owner/alpha"))),
        )
        assertEquals("beta", nullLoses.single().description)
    }

    @Test
    fun githubRepoMatchesQueryByNameOwnerOrDescription() {
        val repo = MultibotGitHubRepoSummary(
            "valentinyeo/multiprompt",
            "https://github.com/valentinyeo/multiprompt",
            "Multi agent chat workspace",
            true,
            "2026-11-26T10:00:00Z",
        )
        val byName = ProjectCreate.projectCreateActions("multiprompt", emptyList(), githubRepos = listOf(repo))
        assertEquals(
            ProjectCreateAction.Clone("multiprompt", "https://github.com/valentinyeo/multiprompt.git", "Private · Multi agent chat workspace"),
            byName.first(),
        )
        val byOwnerAndDescription = ProjectCreate.projectCreateActions("valentine chat", emptyList(), githubRepos = listOf(repo))
        assertEquals("multiprompt", byOwnerAndDescription.first().folder)
        assertTrue(ProjectCreate.projectCreateActions("nomatch", emptyList(), githubRepos = listOf(repo)).none { it is ProjectCreateAction.Clone })
        val publicBlank = MultibotGitHubRepoSummary("owner/repo", "", "")
        assertEquals(
            ProjectCreateAction.Clone("repo", "https://github.com/owner/repo.git", "owner/repo"),
            ProjectCreate.projectCreateActions("repo", emptyList(), githubRepos = listOf(publicBlank)).first(),
        )
        val privateBlank = MultibotGitHubRepoSummary("owner/priv", "", "", true)
        assertEquals("Private", ProjectCreate.githubRepoSubtitle(privateBlank))
    }

    @Test
    fun githubRepoClonesSkipExistingAndOtherHostFolders() {
        val repo = MultibotGitHubRepoSummary("valentinyeo/multiprompt", "https://github.com/valentinyeo/multiprompt", "Chat")
        assertTrue(
            ProjectCreate.projectCreateActions(
                "multiprompt",
                listOf("/home/me/projects/multiprompt"),
                githubRepos = listOf(repo),
            ).none { it is ProjectCreateAction.Clone },
        )
        val remote = mapOf("/home/me/projects/multiprompt" to github)
        val actions = ProjectCreate.projectCreateActions("multiprompt", emptyList(), remote, listOf(repo))
        assertEquals(1, actions.count { it is ProjectCreateAction.Clone })
        assertEquals(github, (actions.first { it is ProjectCreateAction.Clone } as ProjectCreateAction.Clone).cloneUrl)
    }

    @Test
    fun unclonedGitHubReposListsFreshReposOnly() {
        val valid = MultibotGitHubRepoSummary("valentinyeo/multiprompt", "https://github.com/valentinyeo/multiprompt", "Chat")
        val dup = MultibotGitHubRepoSummary("other/multiprompt", "https://github.com/other/multiprompt", "Dup")
        val existing = MultibotGitHubRepoSummary("owner/taken", "https://github.com/owner/taken", "Taken")
        val otherHost = MultibotGitHubRepoSummary("owner/remote", "https://github.com/owner/remote", "Remote")
        val invalid = MultibotGitHubRepoSummary("owner/.hidden", "https://github.com/owner/.hidden", "Bad")
        val listed = ProjectCreate.unclonedGitHubRepos(
            existingPaths = listOf("/projects/taken"),
            otherHostRemotes = mapOf("/projects/remote" to github),
            githubRepos = listOf(valid, dup, existing, otherHost, invalid),
        )
        assertEquals(listOf("multiprompt"), listed.map { it.folder })
        assertEquals("https://github.com/valentinyeo/multiprompt.git", listed.single().cloneUrl)
        assertEquals("Chat", listed.single().subtitle)
    }
}
