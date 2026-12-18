package dev.multiprompt.companion.model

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
}
