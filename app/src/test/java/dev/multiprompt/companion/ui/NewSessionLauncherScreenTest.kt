package dev.multiprompt.companion.ui

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import dev.multiprompt.companion.NewSessionPicker
import dev.multiprompt.companion.model.HostBackend
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.RecentFolder
import dev.multiprompt.companion.reader.MultibotGitHubRepoSummary
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w411dp-h891dp-mdpi")
class NewSessionLauncherScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val vps = HostProfile("vps", "VPS", "a.example.com", username = "u", keySecretId = "k1", backend = HostBackend.MULTIBOT)
    private val hetzner = HostProfile("hz", "Hetzner", "b.example.com", username = "u", keySecretId = "k2", backend = HostBackend.MULTIBOT)
    private val repo = MultibotGitHubRepoSummary("acme/launcher", "https://github.com/acme/launcher", "Rocket tools")
    private val cloneUrl = "https://github.com/acme/launcher.git"

    private val chosen = mutableListOf<RecentFolder>()
    private val browsed = mutableListOf<String>()
    private val created = mutableListOf<Triple<String, String, String?>>()

    private fun show(
        hosts: List<HostProfile> = listOf(vps, hetzner),
        dirs: Map<String, List<String>> = mapOf("vps" to listOf("/p/notes", "/p/unvisited"), "hz" to listOf("/srv/shop")),
        creating: Boolean = false,
        error: String? = null,
    ) {
        compose.setContent {
            MultipromptTheme(sunlight = false, readerStyle = true) {
                NewSessionLauncherScreen(
                    picker = NewSessionPicker(
                        recentFolders = listOf(RecentFolder("vps", "VPS", "/p/notes")),
                        githubRepos = listOf(repo),
                        allHostProjectDirs = dirs,
                        creatingProject = creating,
                        error = error,
                    ),
                    hosts = hosts,
                    onChooseFolder = { chosen += it },
                    onBrowseHost = { browsed += it },
                    onCreateProject = { host, name, url -> created += Triple(host, name, url) },
                    onClose = {},
                )
            }
        }
    }

    private fun tapScope(tag: String) {
        compose.onNodeWithTag(tag).performScrollTo().performClick()
        compose.onNodeWithTag(tag).assertIsSelected()
    }

    @Test
    fun scopeChipsFilterTheResults() {
        show()
        compose.onNodeWithTag("launcher-scope-all").assertIsSelected()
        compose.onNodeWithText("notes").assertExists()
        compose.onNodeWithText("shop").assertExists()
        compose.onNodeWithText("acme/launcher").assertExists()
        tapScope("launcher-scope-host-hz")
        compose.onNodeWithText("notes").assertDoesNotExist()
        compose.onNodeWithText("shop").assertExists()
        compose.onNodeWithTag("launcher-browse-host-hz").performClick()
        assertEquals(listOf("hz"), browsed)
        tapScope("launcher-scope-github")
        compose.onNodeWithText("shop").assertDoesNotExist()
        compose.onNodeWithText("acme/launcher").assertExists()
    }

    @Test
    fun searchFindsAnUnvisitedFolder() {
        show()
        compose.onNode(hasSetTextAction()).performTextInput("unvis")
        compose.onNodeWithText("notes").assertDoesNotExist()
        compose.onNodeWithText("unvisited").performClick()
        assertEquals(listOf(RecentFolder("vps", "VPS", "/p/unvisited")), chosen)
    }

    @Test
    fun submittingOpensTheTopFolder() {
        show()
        compose.onNode(hasSetTextAction()).performTextInput("shop")
        compose.onNode(hasSetTextAction()).performImeAction()
        assertEquals(listOf(RecentFolder("hz", "Hetzner", "/srv/shop")), chosen)
    }

    @Test
    fun aRepositoryClonesAtOnceWithOneHost() {
        show(hosts = listOf(vps))
        compose.onNodeWithTag("launcher-repo-acme/launcher").performClick()
        assertEquals(listOf(Triple("vps", "launcher", cloneUrl)), created)
    }

    @Test
    fun aRepositoryAsksWhereToCloneWithTwoHosts() {
        show()
        compose.onNodeWithTag("launcher-repo-acme/launcher").performClick()
        compose.onNodeWithTag("launcher-target-host-sheet").assertExists()
        assertEquals(emptyList<Triple<String, String, String?>>(), created)
        compose.onNodeWithText("Clone to Hetzner").performClick()
        compose.runOnIdle { assertEquals(listOf(Triple("hz", "launcher", cloneUrl)), created) }
    }

    @Test
    fun aRepositoryAlreadyOnTheActiveHostOpensItsCheckout() {
        show(dirs = mapOf("vps" to listOf("/p/launcher")))
        tapScope("launcher-scope-host-vps")
        compose.onNode(hasSetTextAction()).performTextInput("rocket")
        compose.onNodeWithTag("launcher-repo-acme/launcher").performClick()
        assertEquals(listOf(RecentFolder("vps", "VPS", "/p/launcher")), chosen)
        assertEquals(emptyList<Triple<String, String, String?>>(), created)
    }

    @Test
    fun aNewNameIsCreatedOnTheScopedHost() {
        show()
        tapScope("launcher-scope-host-hz")
        compose.onNode(hasSetTextAction()).performTextInput("fresh")
        compose.onNodeWithTag("new-project-action-create-fresh").performClick()
        assertEquals(listOf(Triple("hz", "fresh", null)), created)
    }

    @Test
    fun progressBlocksASecondCloneAndErrorsStayVisible() {
        show(hosts = listOf(vps), creating = true, error = "Folder already exists")
        compose.onNodeWithTag("launcher-busy").assertExists()
        compose.onNodeWithText("Folder already exists").assertExists()
        compose.onNodeWithTag("launcher-repo-acme/launcher").performClick()
        assertEquals(emptyList<Triple<String, String, String?>>(), created)
    }

    @Test
    fun tabAndShiftTabCycleTheScopes() {
        show()
        val field = compose.onNode(hasSetTextAction())
        field.performClick()
        field.performKeyInput { pressKey(Key.Tab) }
        compose.onNodeWithTag("launcher-scope-host-vps").assertIsSelected()
        field.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Tab) } }
        compose.onNodeWithTag("launcher-scope-all").assertIsSelected()
    }

    @Test
    fun ctrlTStartsANewSessionAndOtherKeysDoNot() {
        var started = 0
        compose.setContent {
            Column(Modifier.newSessionShortcut { started++; true }) {
                BasicTextField(value = "", onValueChange = {}, modifier = Modifier.size(200.dp, 48.dp))
            }
        }
        val field = compose.onNode(hasSetTextAction())
        field.performClick()
        field.performKeyInput { pressKey(Key.T) }
        compose.runOnIdle { assertEquals(0, started) }
        field.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.T) } }
        compose.runOnIdle { assertEquals(1, started) }
        field.performKeyInput { withKeyDown(Key.CtrlLeft) { withKeyDown(Key.AltLeft) { pressKey(Key.T) } } }
        compose.runOnIdle { assertEquals(1, started) }
    }
}
