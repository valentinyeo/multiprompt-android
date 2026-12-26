package dev.multiprompt.companion.ui

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import dev.multiprompt.companion.reader.ChatHistoryMessage
import dev.multiprompt.companion.reader.MultibotMessage
import dev.multiprompt.companion.reader.MultibotMessageBlock
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatLoadOlderTest {
    @get:Rule val compose = createComposeRule()
    private var taps = 0

    private fun render(hasOlder: Boolean, loadingOlder: Boolean = false, olderError: String? = null) {
        compose.setContent {
            MaterialTheme {
                Box(Modifier.height(520.dp)) {
                    ChatHistoryList(
                        messages = listOf(
                            ChatHistoryMessage("m1", "user", "First visible", "", 0, 10),
                            ChatHistoryMessage("m2", "assistant", "Newest reply", "", 10, 20),
                        ),
                        hasOlder = hasOlder,
                        loadingOlder = loadingOlder,
                        olderError = olderError,
                        onLoadOlder = { taps++ },
                    )
                }
            }
        }
    }

    @Test
    fun loadingShowsAtTheTopInsteadOfTheButton() {
        render(hasOlder = true, loadingOlder = true)
        compose.onNodeWithTag("chat-loading-older").assertIsDisplayed()
        compose.onNodeWithText("Loading earlier messages…").assertIsDisplayed()
        compose.onNodeWithTag("chat-load-older").assertDoesNotExist()
        val loading = compose.onNodeWithTag("chat-loading-older").fetchSemanticsNode().boundsInRoot
        val first = compose.onNodeWithText("First visible").fetchSemanticsNode().boundsInRoot
        assertEquals(true, loading.bottom <= first.top)
    }

    @Test
    fun theButtonLoadsEarlierMessages() {
        render(hasOlder = true)
        compose.onNodeWithTag("chat-loading-older").assertDoesNotExist()
        compose.onNodeWithText("Load earlier messages").assertIsDisplayed()
        compose.onNodeWithTag("chat-load-older").performClick()
        compose.runOnIdle { assertEquals(1, taps) }
    }

    @Test
    fun aFailureShowsTheReasonAndARetry() {
        render(hasOlder = true, olderError = "Disk busy")
        compose.onNodeWithText("Disk busy").assertIsDisplayed()
        compose.onNodeWithText("Retry loading earlier").assertIsDisplayed()
        compose.onNodeWithTag("chat-load-older").performClick()
        compose.runOnIdle { assertEquals(1, taps) }
    }

    @Test
    fun theControlIsHiddenAtTheStartOfTheChat() {
        render(hasOlder = false, loadingOlder = true, olderError = "Disk busy")
        compose.onNodeWithTag("chat-loading-older").assertDoesNotExist()
        compose.onNodeWithTag("chat-load-older").assertDoesNotExist()
        compose.onNodeWithText("Disk busy").assertDoesNotExist()
    }

    @Test
    fun aToolOnlyChatStaysAtTheNewestMessageWhenEarlierOnesArrive() {
        val tool = ChatHistoryMessage(
            "tool", "assistant", "", "", 1_000, 1_010,
            multibot = MultibotMessage(
                "tool", "assistant", "",
                blocks = listOf(MultibotMessageBlock.ToolUse("c1", "Read", "", "", "completed", null, null)),
            ),
        )
        val messages = mutableStateOf(listOf(tool))
        compose.setContent {
            MaterialTheme {
                Box(Modifier.height(520.dp)) {
                    ChatHistoryList(messages = messages.value, hasOlder = true, onLoadOlder = { taps++ })
                }
            }
        }
        compose.onNodeWithTag("chat-load-older").assertIsDisplayed()
        compose.runOnIdle {
            messages.value = (0 until 40).map {
                ChatHistoryMessage("m$it", if (it % 2 == 0) "user" else "assistant", "Earlier message $it", "", it * 10L, it * 10L + 10)
            } + tool
        }
        compose.onNodeWithText("Earlier message 39").assertIsDisplayed()
        compose.onNodeWithTag("chat-load-older").assertDoesNotExist()
    }
}
