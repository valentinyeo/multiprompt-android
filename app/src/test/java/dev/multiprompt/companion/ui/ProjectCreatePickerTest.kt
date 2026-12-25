package dev.multiprompt.companion.ui

import android.app.Application
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import dev.multiprompt.companion.NewSessionMode
import dev.multiprompt.companion.NewSessionPicker
import dev.multiprompt.companion.model.HostBackend
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.ProjectCreateAction
import dev.multiprompt.companion.model.RemoteDirectory
import dev.multiprompt.companion.reader.MultibotGitHubRepoSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w411dp-h891dp-mdpi")
class ProjectCreatePickerTest {
    @get:Rule
    val compose = createComposeRule()

    private val multibotHost = HostProfile("host", "VPS", "example.com", username = "user", keySecretId = "key", backend = HostBackend.MULTIBOT)
    private val sshHost = HostProfile("host", "VPS", "example.com", username = "user", keySecretId = "key")

    private val created = mutableListOf<Pair<String, String?>>()

    private fun projectField() = compose.onNode(
        hasSetTextAction() and hasAnyAncestor(hasTestTag("new-project-field")),
    )

    private fun show(
        picker: NewSessionPicker = NewSessionPicker(
            hostId = "host",
            path = "/home/user/projects",
            directories = listOf(RemoteDirectory("multiprompt", isRepo = true), RemoteDirectory("notes", isRepo = false)),
            projectPaths = listOf("/home/user/projects/multiprompt"),
        ),
        hosts: List<HostProfile> = listOf(multibotHost),
    ) {
        compose.setContent {
            MultipromptTheme(sunlight = false, readerStyle = true) {
                NewSessionFolderScreen(
                    sunlight = false,
                    picker = picker,
                    hosts = hosts,
                    onBrowse = {},
                    onChoose = {},
                    onModeChange = { _: NewSessionMode -> },
                    onClose = {},
                    onCreateProject = { name, cloneUrl -> created += name to cloneUrl },
                )
            }
        }
    }

    @Test
    fun typingANewFolderNameOffersCreateAndCallsBack() {
        show()
        compose.onNodeWithText("Find a repo").assertDoesNotExist()
        projectField().assertExists()
        projectField().performTextInput("calorie-mcp")
        compose.onNodeWithTag("new-project-action-create-calorie-mcp").performClick()
        assertEquals(listOf("calorie-mcp" to null), created)
    }

    @Test
    fun typingAFolderNameWithSpacesOffersSluggedCreate() {
        show()
        projectField().performTextInput("My Cool App")
        compose.onNodeWithTag("new-project-action-create-my-cool-app").performClick()
        assertEquals(listOf("my-cool-app" to null), created)
    }

    @Test
    fun existingSlugFolderOffersNoCreateRowForSpacedName() {
        show(
            picker = NewSessionPicker(
                hostId = "host",
                path = "/home/user/projects",
                directories = emptyList(),
                projectPaths = listOf("/home/user/projects/my-cool-app"),
            ),
        )
        projectField().performTextInput("My Cool App")
        compose.onAllNodesWithTag("new-project-action-create-my-cool-app").assertCountEquals(0)
    }

    @Test
    fun typingAnOwnerRepoOffersCloneAndCallsBack() {
        show()
        projectField().performTextInput("valentinyeo/calorie-mcp")
        compose.onNodeWithTag("new-project-action-clone-calorie-mcp").performClick()
        assertEquals(listOf("calorie-mcp" to "https://github.com/valentinyeo/calorie-mcp.git"), created)
    }

    @Test
    fun existingFoldersOfferNoCreateRow() {
        show()
        projectField().performTextInput("multiprompt")
        compose.onAllNodesWithTag("new-project-action-create-multiprompt").assertCountEquals(0)
    }

    @Test
    fun crossHostRemoteOffersClone() {
        show(
            picker = NewSessionPicker(
                hostId = "host",
                path = "/home/user/projects",
                directories = emptyList(),
                otherHostGitRemotes = mapOf("/home/user/projects/calorie-mcp" to "git@github.com:valentinyeo/calorie-mcp.git"),
            ),
        )
        projectField().performTextInput("calorie")
        compose.onNodeWithTag("new-project-action-clone-calorie-mcp").performClick()
        assertEquals(listOf("calorie-mcp" to "git@github.com:valentinyeo/calorie-mcp.git"), created)
    }

    @Test
    fun busyPickerDisablesTheRowsAndShowsProgress() {
        show(
            picker = NewSessionPicker(
                hostId = "host",
                path = "/home/user/projects",
                directories = emptyList(),
                creatingProject = true,
            ),
        )
        projectField().performTextInput("calorie-mcp")
        compose.onNodeWithText("Creating…").assertExists()
        compose.onNodeWithTag("new-project-action-create-calorie-mcp").assertIsNotEnabled()
        assertEquals(emptyList<Pair<String, String?>>(), created)
    }

    @Test
    fun errorStaysVisible() {
        show(
            picker = NewSessionPicker(
                hostId = "host",
                path = "/home/user/projects",
                directories = emptyList(),
                error = "Folder already exists: /home/user/projects/calorie-mcp",
            ),
        )
        compose.onNodeWithText("Folder already exists: /home/user/projects/calorie-mcp").assertExists()
    }

    @Test
    fun sshHostsKeepThePlainSearchOnly() {
        show(hosts = listOf(sshHost))
        compose.onNodeWithText("Find a repo").assertExists()
        compose.onAllNodesWithTag("new-project-field").assertCountEquals(0)
        compose.onAllNodesWithTag("new-project-action-create-calorie-mcp").assertCountEquals(0)
    }

    @Test
    fun repositoryRowsStayReachable() {
        show()
        compose.onNodeWithText("multiprompt").assertExists()
        assertNull(created.firstOrNull())
    }

    private val githubRepo = MultibotGitHubRepoSummary(
        "valentinyeo/multiprompt",
        "https://github.com/valentinyeo/multiprompt",
        "Multi agent chat workspace",
        true,
        "2026-11-26T10:00:00Z",
    )

    private fun pickerWithGitHubRepos(
        projectPaths: List<String> = listOf("/home/user/projects/multiprompt"),
    ) = NewSessionPicker(
        hostId = "host",
        path = "/home/user/projects",
        directories = emptyList(),
        projectPaths = projectPaths,
        githubRepos = listOf(githubRepo),
    )

    @Test
    fun typingAGitHubRepoNameOrDescriptionOffersCloneAndCallsBack() {
        show(picker = pickerWithGitHubRepos(projectPaths = emptyList()))
        projectField().performTextInput("chat workspace")
        compose.onNodeWithTag("new-project-action-clone-multiprompt").performClick()
        assertEquals(listOf("multiprompt" to "https://github.com/valentinyeo/multiprompt.git"), created)
        compose.onNodeWithText("Private · Multi agent chat workspace").assertExists()
    }

    @Test
    fun alreadyClonedFoldersDoNotDuplicateAsGitHubCloneActions() {
        show(picker = pickerWithGitHubRepos())
        projectField().performTextInput("multiprompt")
        compose.onAllNodesWithTag("new-project-action-clone-multiprompt").assertCountEquals(0)
    }

    @Test
    fun emptyQueryBrowsesUnclonedGitHubRepositories() {
        val picker = pickerWithGitHubRepos(projectPaths = listOf("/home/user/projects/other"))
        assertEquals(
            listOf(ProjectCreateAction.Clone("multiprompt", "https://github.com/valentinyeo/multiprompt.git", "Private · Multi agent chat workspace")),
            ProjectCreatePicker.browseGitHubRepos(picker),
        )
        show(picker = picker)
        compose.onNodeWithText("GITHUB REPOSITORIES").assertExists()
        compose.onNodeWithTag("new-project-action-clone-multiprompt").performClick()
        assertEquals(listOf("multiprompt" to "https://github.com/valentinyeo/multiprompt.git"), created)
    }
}
