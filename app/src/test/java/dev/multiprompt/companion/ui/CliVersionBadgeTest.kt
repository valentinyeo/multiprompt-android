package dev.multiprompt.companion.ui

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.multiprompt.companion.model.AgentHarness
import dev.multiprompt.companion.reader.HostCliVersions
import dev.multiprompt.companion.reader.MultibotCliVersionInfo
import dev.multiprompt.companion.reader.MultibotHarnessChoice
import dev.multiprompt.companion.reader.MultibotSessionOptions
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w390dp-h844dp-mdpi")
class CliVersionBadgeTest {
    @get:Rule val compose = createComposeRule()

    private fun render(content: @Composable () -> Unit) {
        compose.setContent { MultipromptTheme(sunlight = false) { Surface { content() } } }
    }

    private fun renderPanel(versions: HostCliVersions) = render {
        MultibotOptionsPanel(
            agent = "claude",
            options = MultibotSessionOptions(),
            harnesses = emptyList(),
            workers = 0,
            onSelect = {},
            onAddImage = {},
            onAddFile = {},
            onSwitchAi = {},
            onWorkers = {},
            hostId = "local",
            hostCliVersions = versions,
        )
    }

    private fun assertCurrent(agent: String, text: String) {
        compose.onNodeWithTag("cli-version-$agent-current", useUnmergedTree = true).assertIsDisplayed().assertTextEquals(text)
        compose.onNodeWithTag("cli-version-$agent-update", useUnmergedTree = true).assertDoesNotExist()
    }

    private fun assertOutdated(agent: String, text: String) {
        compose.onNodeWithTag("cli-version-$agent-update", useUnmergedTree = true).assertIsDisplayed().assertTextEquals(text)
        compose.onNodeWithTag("cli-version-$agent-current", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun theOptionsPanelShowsAnUpToDateVersion() {
        renderPanel(mapOf("local" to mapOf("claude" to MultibotCliVersionInfo("2.1.358", "2.1.358"))))
        assertCurrent("claude", "v2.1.358")
    }

    @Test fun theOptionsPanelFlagsANewerPublishedVersion() {
        renderPanel(mapOf("local" to mapOf("claude" to MultibotCliVersionInfo("2.1.358", "2.1.360"))))
        assertOutdated("claude", "v2.1.358 · 2.1.360 available")
    }

    @Test fun theOptionsPanelFlagsANewerVersionOnAnotherHost() {
        renderPanel(
            mapOf(
                "local" to mapOf("claude" to MultibotCliVersionInfo("2.1.358")),
                "peer" to mapOf("claude" to MultibotCliVersionInfo("2.1.359")),
            ),
        )
        assertOutdated("claude", "v2.1.358 · 2.1.359 available")
    }

    @Test fun theOptionsPanelHidesTheBadgeWhenTheHostReportsNoVersion() {
        renderPanel(mapOf("peer" to mapOf("claude" to MultibotCliVersionInfo("2.1.359"))))
        compose.onNodeWithTag("cli-version-claude", useUnmergedTree = true).assertDoesNotExist()
    }

    private val versions: HostCliVersions = mapOf(
        "local" to mapOf(
            "codex" to MultibotCliVersionInfo("0.160.0", "0.180.0"),
            "pi" to MultibotCliVersionInfo("1.12.0"),
        ),
    )

    @Test fun theSwitchSheetRowsShowEachHarnessVersion() {
        val chosen = mutableListOf<String>()
        render {
            Column {
                MultibotHarnessRows(
                    choices = listOf(
                        MultibotHarnessChoice("codex", null, "Codex"),
                        MultibotHarnessChoice("pi", null, "Pi"),
                        MultibotHarnessChoice("cursor", null, "Cursor"),
                    ),
                    hostId = "local",
                    hostCliVersions = versions,
                    onChoose = { chosen += it.agent },
                )
            }
        }
        assertOutdated("codex", "v0.160.0 · 0.180.0 available")
        assertCurrent("pi", "v1.12.0")
        compose.onNodeWithTag("cli-version-cursor", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("Codex", useUnmergedTree = true).performClick()
        compose.runOnIdle { assertEquals(listOf("codex"), chosen) }
    }

    @Test fun theNewSessionPickerShowsEachHarnessVersion() {
        val chosen = mutableListOf<AgentHarness>()
        render { NewSessionHarnessButtons(multibot = true, hostId = "local", hostCliVersions = versions, enabled = true, onChoose = { chosen += it }) }
        assertOutdated("codex", "v0.160.0 · 0.180.0 available")
        assertCurrent("pi", "v1.12.0")
        compose.onNodeWithText("Codex").performClick()
        compose.runOnIdle { assertEquals(listOf(AgentHarness.CODEX), chosen) }
    }
}
