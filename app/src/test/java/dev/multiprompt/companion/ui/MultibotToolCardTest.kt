package dev.multiprompt.companion.ui

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.multiprompt.companion.reader.MultibotDiffBlock
import dev.multiprompt.companion.reader.MultibotMessage
import dev.multiprompt.companion.reader.MultibotMessageBlock
import dev.multiprompt.companion.reader.MultibotTodoItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class MultibotToolCardTest {
    @get:Rule val compose = createComposeRule()

    private val tool = MultibotMessageBlock.ToolUse(
        callId = "edit",
        name = "Edit",
        summary = "Update config",
        detail = "config.json",
        status = "completed",
        diff = MultibotDiffBlock("config.json", 1, 1, listOf("+added", "-removed"), 2),
        output = "TOOL_OUTPUT_218",
    )

    private fun render(todos: List<MultibotTodoItem> = emptyList()) {
        compose.setContent {
            MaterialTheme {
                MultibotMessageBlocks(
                    MultibotMessage(id = "m", role = "assistant", text = "", blocks = listOf(tool), todos = todos),
                )
            }
        }
    }

    @Test fun collapsedRowIsOneQuietLineAndTogglesDetails() {
        render()
        compose.onNodeWithText("Edited").assertIsDisplayed().assertHasClickAction()
        compose.onNodeWithText("config.json").assertIsDisplayed()
        compose.onNodeWithText("+1").assertIsDisplayed()
        compose.onNodeWithText("-1").assertIsDisplayed()
        compose.onNodeWithText("TOOL_OUTPUT_218").assertDoesNotExist()
        compose.onNodeWithText("Edited").performClick()
        compose.onNodeWithText("TOOL_OUTPUT_218").assertIsDisplayed().assertHasNoClickAction()
        compose.onNodeWithText("+added").assertIsDisplayed().assertHasNoClickAction()
        compose.onNodeWithText("-removed").assertIsDisplayed()
        compose.onNodeWithText("Edited").performClick()
        compose.onNodeWithText("TOOL_OUTPUT_218").assertDoesNotExist()
    }

    @Test fun longDiffsFoldAtSixLinesAndExpandOnDemand() {
        val lines = (1..10).map { "+line $it" }
        val long = tool.copy(diff = MultibotDiffBlock("config.json", 10, 0, lines, 0), output = null)
        compose.setContent {
            MaterialTheme {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    MultibotMessageBlocks(MultibotMessage(id = "m", role = "assistant", text = "", blocks = listOf(long)))
                }
            }
        }
        compose.onNodeWithText("Edited").performClick()
        (1..DiffFoldedRows).forEach { compose.onNodeWithText("+line $it").assertIsDisplayed() }
        compose.onNodeWithText("+line 10").assertDoesNotExist()
        compose.onNodeWithText("… 4 more lines").performClick()
        (7..10).forEach { compose.onNodeWithText("+line $it").performScrollTo().assertIsDisplayed() }
        compose.onNodeWithText("Show fewer lines").performScrollTo().performClick()
        compose.onNodeWithText("+line 10").assertDoesNotExist()
    }

    @Test fun todosCollapseToAVerifiedCount() {
        render(todos = listOf(MultibotTodoItem("Read ticket", "completed"), MultibotTodoItem("Ship fix", "in_progress")))
        compose.onNodeWithText("Tasks · 1 of 2 verified").assertIsDisplayed().assertHasClickAction()
        compose.onNodeWithText("✓ Read ticket").assertDoesNotExist()
        compose.onNodeWithText("Tasks · 1 of 2 verified").performClick()
        compose.onNodeWithText("✓ Read ticket").assertIsDisplayed()
        compose.onNodeWithText("◐ Ship fix").assertIsDisplayed()
    }

    @Test fun expandingASummaryLessCardShowsItsDetailInsteadOfAnEmptyBox() {
        val detailOnly = tool.copy(summary = "", detail = "first line\nsecond line", diff = null, output = null)
        compose.setContent {
            MaterialTheme {
                MultibotMessageBlocks(MultibotMessage(id = "m", role = "assistant", text = "", blocks = listOf(detailOnly)))
            }
        }
        compose.onNodeWithText("Edited").performClick()
        compose.onNodeWithText("first line\nsecond line").assertIsDisplayed()
    }

    @Test fun openTodosStayOpenWhenAStatusUpdateArrives() {
        val todos = mutableStateOf(listOf(MultibotTodoItem("Read ticket", "in_progress"), MultibotTodoItem("Ship fix", "pending")))
        compose.setContent {
            MaterialTheme {
                MultibotMessageBlocks(
                    MultibotMessage(id = "m", role = "assistant", text = "", blocks = listOf(tool), todos = todos.value),
                )
            }
        }
        compose.onNodeWithText("Tasks · 0 of 2 verified").performClick()
        compose.onNodeWithText("◐ Read ticket").assertIsDisplayed()
        compose.runOnIdle { todos.value = listOf(MultibotTodoItem("Read ticket", "completed"), MultibotTodoItem("Ship fix", "in_progress")) }
        compose.onNodeWithText("Tasks · 1 of 2 verified").assertIsDisplayed()
        compose.onNodeWithText("✓ Read ticket").assertIsDisplayed()
        compose.onNodeWithText("◐ Ship fix").assertIsDisplayed()
    }

    @Test fun toolVerbAndTargetDescribeTheQuietRow() {
        assertEquals("Edited", toolVerb(tool.name))
        assertEquals("Ran", toolVerb("bash"))
        assertEquals("Read", toolVerb("read_file"))
        assertEquals("Updated tasks", toolVerb("TodoWrite"))
        assertEquals("config.json", toolTarget(tool))
        assertEquals("first line", toolTarget(tool.copy(summary = "", detail = "first line\nsecond line")))
        assertEquals("Update config", toolTarget(tool.copy(detail = "")))
        assertTrue(toolTarget(tool.copy(summary = "", detail = "")).isEmpty())
    }

    private fun rows(vararg tools: MultibotMessageBlock.ToolUse) = tools.map(::toolRow)

    @Test fun aVerbTheMarkupAlreadyPrefixedIsNeverRepeated() {
        val edited = tool.copy(summary = "Edited config.json +1 -1", detail = "")
        val ran = tool.copy(name = "Bash", summary = "Ran \"Create VSTA ticket\"", detail = "", diff = null)
        val todos = tool.copy(name = "TodoWrite", summary = "TodoWrite", detail = "", diff = null)
        val rendered = rows(edited, ran, todos)
        assertEquals(listOf("Edited", "Ran", "Updated tasks"), rendered.map { it.verb })
        assertEquals(listOf("config.json", "Create VSTA ticket", ""), rendered.map { it.target })
        rendered.forEach { assertTrue("verb and target never repeat", !it.target.trim().equals(it.verb, ignoreCase = true)) }
    }

    @Test fun aDiffCountSuffixIsNeverRenderedTwice() {
        val counts = listOf("+1 -1", "+12 -3", "(+4 -2)")
        counts.forEach { suffix ->
            val row = toolRow(tool.copy(summary = "Edited config.json $suffix", detail = ""))
            assertEquals("target for $suffix", "config.json", row.target)
        }
        assertEquals("config.json", toolRow(tool.copy(summary = "config.json +1 -1", detail = "")).target)
        assertEquals("config.json", toolRow(tool.copy(summary = "Edited config.json +1 -1", detail = "config.json")).target)
    }

    @Test fun longProseAndThinkingRowsRenderQuietSansSerifText() {
        val ran = toolRow(tool.copy(name = "Bash", summary = "Ran \"Create VSTA ticket, inspect the board\"", detail = "", diff = null))
        val thinking = toolRow(tool.copy(name = "Thinking", summary = "Thinking Target selection resolved to the inbox", detail = "", diff = null))
        assertTrue(ran.prose)
        assertTrue(thinking.prose)
        assertEquals("Target selection resolved to the inbox", thinking.target)
        assertTrue(!toolRow(tool.copy(detail = "config.json")).prose)
    }

    @Test fun expandedDiffCardHidesRawJsonDetailAndShowsTheOutputOnce() {
        val json = """{"description":"Update config","file_path":"/home/verifyssh/config.json","new_string":"added","old_string":"removed"}"""
        listOf(json, "TOOL_OUTPUT_218", "Edited config.json\nTOOL_OUTPUT_218").forEach { detail ->
            assertEquals("detail $detail", null, expandedToolDetail(tool.copy(detail = detail)))
        }
        assertEquals(null, expandedToolDetail(tool.copy(detail = "config.json")))
        assertEquals("first line", expandedToolDetail(tool.copy(detail = "first line")))
        assertEquals(json, expandedToolDetail(tool.copy(detail = json, diff = null)))
        compose.setContent {
            MaterialTheme {
                MultibotMessageBlocks(MultibotMessage(id = "m", role = "assistant", text = "", blocks = listOf(tool.copy(detail = json))))
            }
        }
        compose.onNodeWithText("Edited").performClick()
        compose.onNodeWithText("TOOL_OUTPUT_218").assertIsDisplayed()
        compose.onNodeWithText("+added").assertIsDisplayed()
        compose.onNodeWithText("-removed").assertIsDisplayed()
        compose.onNodeWithText("file_path", substring = true).assertDoesNotExist()
    }

    @Test fun toolCallsChipKeepsAGapBelowTheReplyText() {
        val belowProse = mutableStateOf(true)
        compose.setContent {
            MaterialTheme {
                MultibotMessageBlocks(
                    MultibotMessage(id = "m", role = "assistant", text = "Done", blocks = listOf(tool)),
                    clusterTools = true,
                    belowProse = belowProse.value,
                )
            }
        }
        assertEquals(ToolClusterProseGap.value, compose.onNodeWithTag("tool-cluster-m").getBoundsInRoot().top.value, 0.5f)
        compose.runOnIdle { belowProse.value = false }
        assertEquals(0f, compose.onNodeWithTag("tool-cluster-m").getBoundsInRoot().top.value, 0.5f)
    }

    @Test fun tasksRowKeepsTheSameGapBelowTheReplyTextWhenToolCallsAreHidden() {
        val belowProse = mutableStateOf(false)
        val showTools = mutableStateOf(false)
        compose.setContent {
            MaterialTheme {
                MultibotMessageBlocks(
                    MultibotMessage(id = "m", role = "assistant", text = "Done", blocks = listOf(tool), todos = listOf(MultibotTodoItem("Ship fix", "in_progress"))),
                    showToolCalls = showTools.value,
                    clusterTools = true,
                    belowProse = belowProse.value,
                )
            }
        }
        fun tasksTop() = compose.onNodeWithText("Tasks · 0 of 1 verified").getBoundsInRoot().top.value
        val flush = tasksTop()
        compose.runOnIdle { belowProse.value = true }
        assertEquals(flush + ToolClusterProseGap.value, tasksTop(), 0.5f)
        compose.runOnIdle { showTools.value = true }
        val chipBottom = compose.onNodeWithTag("tool-cluster-m").getBoundsInRoot().bottom.value
        assertEquals(chipBottom + 8f + flush, tasksTop(), 0.5f)
    }

    @Test fun toolOnlyTurnsUseCompactBubblePadding() {
        val quiet = MultibotMessage(id = "m", role = "assistant", text = "", blocks = listOf(tool))
        assertTrue(MultibotRowContent.isToolOnly(quiet, "", null))
        assertTrue(!MultibotRowContent.isToolOnly(quiet, "A reply", null))
        assertTrue(!MultibotRowContent.isToolOnly(null, "", null))
        assertTrue(!MultibotRowContent.isToolOnly(quiet, "", "ARCHIVE_ANDROID_216"))
    }
}
