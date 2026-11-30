package dev.multiprompt.companion.ui

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.multiprompt.companion.reader.MultibotDiffBlock
import dev.multiprompt.companion.reader.MultibotMessage
import dev.multiprompt.companion.reader.MultibotMessageBlock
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

    private fun render() {
        compose.setContent {
            MaterialTheme {
                MultibotMessageBlocks(MultibotMessage(id = "m", role = "assistant", text = "", blocks = listOf(tool)))
            }
        }
    }

    @Test fun headerTogglesDetailsAndExpandedOutputKeepsNoClickAction() {
        render()
        compose.onNodeWithText("Edit").assertIsDisplayed().assertHasClickAction()
        compose.onNodeWithText("Edit").performClick()
        compose.onNodeWithText("TOOL_OUTPUT_218").assertIsDisplayed().assertHasNoClickAction()
        compose.onNodeWithText("+added").assertIsDisplayed().assertHasNoClickAction()
        compose.onNodeWithText("-removed").assertIsDisplayed()
        compose.onNodeWithText("Edit").performClick()
        compose.onNodeWithText("TOOL_OUTPUT_218").assertDoesNotExist()
    }
}
