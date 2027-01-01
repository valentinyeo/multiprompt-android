package dev.multiprompt.companion.ui

import android.app.Application
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.multiprompt.companion.model.SessionWorker
import dev.multiprompt.companion.model.TmuxSession
import dev.multiprompt.companion.reader.MultibotModelChoice
import dev.multiprompt.companion.reader.MultibotOptions
import dev.multiprompt.companion.reader.MultibotQueuedPrompt
import dev.multiprompt.companion.reader.MultibotSessionOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w390dp-h844dp-mdpi")
class ChatOptionsTrayTest {
    @get:Rule val compose = createComposeRule()

    private fun render(content: @Composable () -> Unit) {
        compose.setContent { MultipromptTheme(sunlight = false) { Surface { content() } } }
    }

    @Test fun optionsPanelShowsModelEffortAndPermissionPills() {
        var selected = MultibotSessionOptions()
        render {
            MultibotOptionsPanel(
                agent = "claude",
                options = selected,
                harnesses = emptyList(),
                workers = 0,
                onSelect = { selected = it },
                onAddImage = {},
                onAddFile = {},
                onSwitchAi = {},
                onWorkers = {},
            )
        }
        listOf("Opus", "Sonnet", "Fable").forEach { compose.onNodeWithText(it).assertIsDisplayed() }
        listOf("Low", "Medium", "High", "Max").forEach { compose.onNodeWithText(it).assertIsDisplayed() }
        listOf("Ask", "Auto", "Full access").forEach { compose.onNodeWithText(it).assertIsDisplayed() }
        compose.onNodeWithTag("options-model-pills", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("options-effort-pills", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("options-permission-pills", useUnmergedTree = true).assertIsDisplayed()
    }

    private fun renderPermissions(
        options: () -> MultibotSessionOptions,
        onSelect: (MultibotSessionOptions) -> Unit,
        fullAccessDisabled: Boolean,
        hostPermission: String? = null,
    ) = render {
        MultibotOptionsPanel(
            agent = "claude",
            options = options(),
            harnesses = emptyList(),
            workers = 0,
            onSelect = onSelect,
            onAddImage = {},
            onAddFile = {},
            onSwitchAi = {},
            onWorkers = {},
            fullAccessDisabled = fullAccessDisabled,
            hostPermission = hostPermission,
        )
    }

    @Test fun anEnforcingHostDisablesFullAccessSelectsAutoAndExplainsWhy() {
        var selected by mutableStateOf(MultibotSessionOptions(permission = "full_access"))
        renderPermissions({ selected }, { selected = it }, fullAccessDisabled = true)
        compose.onNodeWithText("Full access").assertIsNotEnabled().assertIsNotSelected()
        compose.onNodeWithText("Auto").assertIsSelected()
        compose.onNodeWithText("Ask").assertIsNotSelected()
        compose.onNodeWithText("Full access is disabled on this host. Using Auto.").assertIsDisplayed()
        compose.onNodeWithText("Full access").performClick()
        compose.runOnIdle { assertEquals("full_access", selected.permission) }
        compose.onNodeWithText("Ask").performClick()
        compose.runOnIdle { assertEquals("ask", selected.permission) }
        compose.onNodeWithText("Ask").assertIsSelected()
        compose.onNodeWithText("Full access is disabled on this host. Using Ask.").assertIsDisplayed()
    }

    @Test fun anEnforcingHostInAskModeSelectsAsk() {
        renderPermissions({ MultibotSessionOptions() }, {}, fullAccessDisabled = true, hostPermission = "ask")
        compose.onNodeWithText("Ask").assertIsSelected()
        compose.onNodeWithText("Auto").assertIsNotSelected()
        compose.onNodeWithText("Full access").assertIsNotEnabled()
        compose.onNodeWithText("Full access is disabled on this host. Using Ask.").assertIsDisplayed()
    }

    @Test fun anOpenHostKeepsEveryPermissionPillAndTheExactSelection() {
        var selected by mutableStateOf(MultibotSessionOptions())
        renderPermissions({ selected }, { selected = it }, fullAccessDisabled = false, hostPermission = "ask")
        listOf("Ask", "Auto", "Full access").forEach { compose.onNodeWithText(it).assertIsEnabled().assertIsNotSelected() }
        compose.onNodeWithTag("options-permission-host-hint").assertDoesNotExist()
        compose.onNodeWithText("Ask").performClick()
        compose.runOnIdle { assertEquals("ask", selected.permission) }
        compose.onNodeWithText("Ask").assertIsSelected()
        compose.onNodeWithText("Full access").performClick()
        compose.runOnIdle { assertEquals("full_access", selected.permission) }
        compose.onNodeWithText("Full access").assertIsSelected()
        compose.onNodeWithText("Ask").assertIsNotSelected()
        compose.onNodeWithText("Auto").performClick()
        compose.runOnIdle { assertEquals("auto", selected.permission) }
        compose.onNodeWithText("Auto").assertIsSelected()
    }

    @Test fun tappingASelectedPillAgainResetsThatOptionToDefault() {
        assertNull(MultibotOptions.toggleModel(MultibotSessionOptions(model = "opus"), "opus").model)
        assertEquals("sonnet", MultibotOptions.toggleModel(MultibotSessionOptions(model = "opus"), "sonnet").model)
        assertNull(MultibotOptions.toggleEffort(MultibotSessionOptions(effort = "high"), "high").effort)
        assertEquals("max", MultibotOptions.toggleEffort(MultibotSessionOptions(effort = "high"), "max").effort)
        assertNull(MultibotOptions.togglePermission(MultibotSessionOptions(permission = "ask"), "ask").permission)
        assertEquals("full_access", MultibotOptions.togglePermission(MultibotSessionOptions(permission = "ask"), "full_access").permission)
        assertEquals(MultibotSessionOptions(), MultibotOptions.togglePermission(MultibotSessionOptions(), "auto").let { MultibotOptions.togglePermission(it, "auto") })
        val picked = MultibotSessionOptions(model = "opus", effort = "high", permission = "ask")
        val reset = MultibotOptions.togglePermission(MultibotOptions.toggleEffort(MultibotOptions.toggleModel(picked, "opus"), "high"), "ask")
        assertEquals(MultibotSessionOptions(), reset)
    }

    @Test fun optionsPanelResetsTheSelectedModelPillBackToDefault() {
        var selected = MultibotSessionOptions(model = "opus", effort = "high")
        render {
            MultibotOptionsPanel(
                agent = "claude",
                options = selected,
                harnesses = emptyList(),
                workers = 0,
                onSelect = { selected = it },
                onAddImage = {},
                onAddFile = {},
                onSwitchAi = {},
                onWorkers = {},
            )
        }
        compose.onNodeWithText("Opus").performClick()
        compose.runOnIdle { assertNull(selected.model) }
        compose.onNodeWithText("High").performClick()
        compose.runOnIdle { assertNull(selected.effort) }
        compose.onNodeWithText("Sonnet").performClick()
        compose.runOnIdle { assertEquals("sonnet", selected.model) }
    }

    @Test fun optionsPanelOffersTheLiveModelsTheHostDiscovered() {
        var selected by mutableStateOf(MultibotSessionOptions())
        render {
            MultibotOptionsPanel(
                agent = "codex",
                options = selected,
                harnesses = emptyList(),
                workers = 0,
                onSelect = { selected = it },
                onAddImage = {},
                onAddFile = {},
                onSwitchAi = {},
                onWorkers = {},
                models = listOf(
                    MultibotModelChoice("codex", "gpt-6.2-sol", "GPT-6.2-Sol"),
                    MultibotModelChoice("codex", "gpt-6.2-terra", "GPT-6.2 Terra"),
                    MultibotModelChoice("claude", "claude-opus-5-5", "Opus 5.5"),
                ),
            )
        }
        compose.onNodeWithText("GPT-6.2-Sol").assertIsDisplayed()
        compose.onNodeWithText("Opus 5.5").assertDoesNotExist()
        compose.onNodeWithText("GPT-6.1 Sol").assertDoesNotExist()
        compose.onNodeWithText("GPT-6.2-Sol").performClick()
        compose.runOnIdle { assertEquals("gpt-6.2-sol", selected.model) }
        compose.onNodeWithText("GPT-6.2-Sol").assertIsSelected()
        compose.onNodeWithText("GPT-6.2 Terra").assertExists().assertIsNotSelected()
        compose.onNodeWithText("GPT-6.2-Sol").performClick()
        compose.runOnIdle { assertNull(selected.model) }
    }

    @Test fun theHostDefaultModelIsHighlightedEvenWhenItIsNotFirst() {
        var selected by mutableStateOf(MultibotSessionOptions())
        render {
            MultibotOptionsPanel(
                agent = "codex",
                options = selected,
                harnesses = emptyList(),
                workers = 0,
                onSelect = { selected = it },
                onAddImage = {},
                onAddFile = {},
                onSwitchAi = {},
                onWorkers = {},
                models = listOf(
                    MultibotModelChoice("codex", "gpt-6.3-astra", "GPT-6.3 Astra"),
                    MultibotModelChoice("codex", "gpt-6.1-sol", "GPT-6.1 Sol", isDefault = true),
                ),
            )
        }
        compose.onNodeWithText("GPT-6.1 Sol").assertIsSelected()
        compose.onNodeWithText("GPT-6.3 Astra").assertIsNotSelected()
        compose.onNodeWithText("GPT-6.1 Sol").performClick()
        compose.runOnIdle { assertEquals("gpt-6.1-sol", selected.model) }
    }

    @Test fun theSessionReportedModelBeatsTheHostDefault() {
        var selected by mutableStateOf(MultibotSessionOptions())
        render {
            MultibotOptionsPanel(
                agent = "codex",
                options = selected,
                harnesses = emptyList(),
                workers = 0,
                onSelect = { selected = it },
                onAddImage = {},
                onAddFile = {},
                onSwitchAi = {},
                onWorkers = {},
                models = listOf(
                    MultibotModelChoice("codex", "gpt-6.1-sol", "GPT-6.1 Sol", isDefault = true),
                    MultibotModelChoice("codex", "gpt-6.3-astra", "GPT-6.3 Astra"),
                ),
                sessionModel = "gpt-6.3-astra",
            )
        }
        compose.onNodeWithText("GPT-6.3 Astra").assertIsSelected()
        compose.onNodeWithText("GPT-6.1 Sol").assertIsNotSelected()
        compose.onNodeWithText("GPT-6.3 Astra").performClick()
        compose.runOnIdle { assertEquals("gpt-6.3-astra", selected.model) }
    }

    @Test fun aSessionModelTheHostNoLongerListsStillGetsItsOwnPill() {
        var selected by mutableStateOf(MultibotSessionOptions())
        render {
            MultibotOptionsPanel(
                agent = "codex",
                options = selected,
                harnesses = emptyList(),
                workers = 0,
                onSelect = { selected = it },
                onAddImage = {},
                onAddFile = {},
                onSwitchAi = {},
                onWorkers = {},
                models = listOf(MultibotModelChoice("codex", "gpt-6.3-astra", "GPT-6.3 Astra")),
                sessionModel = "gpt-5.2-legacy",
            )
        }
        compose.onNodeWithText("gpt-5.2-legacy").assertIsDisplayed().assertIsSelected()
        compose.onNodeWithText("GPT-6.3 Astra").assertIsNotSelected()
        compose.onNodeWithText("gpt-5.2-legacy").performClick()
        compose.runOnIdle { assertEquals("gpt-5.2-legacy", selected.model) }
    }

    @Test fun anOlderReleaseHighlightsTheNewestPillWithoutAnExtraOne() {
        var selected by mutableStateOf(MultibotSessionOptions())
        render {
            MultibotOptionsPanel(
                agent = "claude",
                options = selected,
                harnesses = emptyList(),
                workers = 0,
                onSelect = { selected = it },
                onAddImage = {},
                onAddFile = {},
                onSwitchAi = {},
                onWorkers = {},
                models = listOf(
                    MultibotModelChoice("claude", "claude-opus-5-6", "Opus 5.6"),
                    MultibotModelChoice("claude", "claude-sonnet-5-6", "Sonnet 5.6"),
                ),
                sessionModel = "Opus 5.5",
            )
        }
        listOf(null, "opus", "claude-opus-5-5").forEach { picked ->
            compose.runOnIdle { selected = MultibotSessionOptions(model = picked) }
            compose.onNodeWithText("Opus 5.6").assertIsSelected()
            compose.onNodeWithText("Sonnet 5.6").assertIsNotSelected()
            listOf("Opus 5.5", "Opus", "opus", "claude-opus-5-5").forEach { compose.onNodeWithText(it).assertDoesNotExist() }
        }
        compose.onNodeWithText("Opus 5.6").performClick()
        compose.runOnIdle { assertNull(selected.model) }
        compose.onNodeWithText("Opus 5.6").performClick()
        compose.runOnIdle { assertEquals("claude-opus-5-6", selected.model) }
    }

    @Test fun anAntigravitySlugHighlightsItsModelAndEffort() {
        render {
            MultibotOptionsPanel(
                agent = "antigravity",
                options = MultibotSessionOptions(),
                harnesses = emptyList(),
                workers = 0,
                onSelect = {},
                onAddImage = {},
                onAddFile = {},
                onSwitchAi = {},
                onWorkers = {},
                sessionModel = "gemini-3-neon-low",
            )
        }
        compose.onNodeWithText("Gemini 4 Neon").assertIsSelected()
        compose.onNodeWithText("Low").assertIsSelected()
        compose.onNodeWithText("High").assertIsNotSelected()
    }

    @Test fun optionsPanelOffersPasteImageOnlyWithAnImageOnTheClipboard() {
        var pasted = 0
        var offered by mutableStateOf(false)
        render {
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
                onPasteImage = if (offered) ({ pasted++ }) else null,
            )
        }
        compose.onNodeWithText("Paste image").assertDoesNotExist()
        compose.runOnIdle { offered = true }
        compose.onNodeWithText("Paste image").performClick()
        compose.runOnIdle { assertEquals(1, pasted) }
    }

    @Test fun optionsPanelKeepsAddImageAddFileSwitchAiAndWorkersReachable() {
        var images = 0
        var files = 0
        var switched = 0
        var workers = 0
        render {
            MultibotOptionsPanel(
                agent = "claude",
                options = MultibotSessionOptions(),
                harnesses = emptyList(),
                workers = 3,
                onSelect = {},
                onAddImage = { images++ },
                onAddFile = { files++ },
                onSwitchAi = { switched++ },
                onWorkers = { workers++ },
            )
        }
        compose.onNodeWithTag("options-quick-actions", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Add image").performClick()
        compose.onNodeWithText("Add file").performClick()
        compose.onNodeWithText("Switch AI").performClick()
        compose.onNodeWithText("Workers (3)").performClick()
        compose.runOnIdle {
            assertEquals(1, images)
            assertEquals(1, files)
            assertEquals(1, switched)
            assertEquals(1, workers)
        }
    }

    @Test fun queuedTrayShowsCountPreviewAndThreeActions() {
        var sent: MultibotQueuedPrompt? = null
        var edited: MultibotQueuedPrompt? = null
        var deleted: MultibotQueuedPrompt? = null
        val first = MultibotQueuedPrompt("q1", "Please rerun the flaky test")
        val second = MultibotQueuedPrompt("q2", "And then ship it")
        render {
            QueuedPromptTray(
                prompts = listOf(first, second),
                onSendNow = { sent = it },
                onEdit = { edited = it },
                onDelete = { deleted = it },
            )
        }
        compose.onNodeWithText("Queued · 2").assertIsDisplayed()
        compose.onNodeWithText("Please rerun the flaky test").assertIsDisplayed()
        assertEquals(2, compose.onAllNodesWithText("Queued").fetchSemanticsNodes().size)
        listOf("Send now", "Edit queued message", "Delete queued message").forEach { action ->
            val nodes = compose.onAllNodesWithContentDescription(action)
            assertEquals(2, nodes.fetchSemanticsNodes().size)
            nodes[0].assertIsDisplayed()
        }
        compose.onAllNodesWithContentDescription("Send now")[0].performClick()
        compose.onAllNodesWithContentDescription("Edit queued message")[0].performClick()
        compose.onAllNodesWithContentDescription("Delete queued message")[0].performClick()
        compose.runOnIdle {
            assertEquals(first, sent)
            assertEquals(first, edited)
            assertEquals(first, deleted)
        }
    }

    @Test fun queuedTrayStaysEmptyWithoutQueuedMessages() {
        render { QueuedPromptTray(prompts = emptyList(), onSendNow = {}, onEdit = {}, onDelete = {}) }
        compose.onNodeWithTag("queued-tray", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun sessionTitlePillCarriesSessionIconAndWorkerCount() {
        val session = TmuxSession("host", "verify-session", 1, 0, 0, accountName = "Verify",
            multibotSessionId = "mb-1", multibotAgent = "claude",
            multibotSubworkers = listOf(SessionWorker(1, "One"), SessionWorker(2, "Two")))
        compose.setContent {
            MultipromptTheme(sunlight = false, readerStyle = true) {
                Surface {
                    ReaderTopBar(session = session, modelLabel = null, onModelCommand = {}, onOpenTerminal = {},
                        onReleaseNotes = {}, onMenuClick = {}, menuContent = {}, onWorkers = {})
                }
            }
        }
        compose.onNodeWithTag("reader-title-pill", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Session icon verify-session", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("reader-workers-count", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Workers (2)").assertDoesNotExist()
        compose.onNodeWithTag("app-version").assertDoesNotExist()
    }
}
