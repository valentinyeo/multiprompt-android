package dev.multiprompt.companion.ui

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.multiprompt.companion.reader.ChatHistoryMessage
import dev.multiprompt.companion.reader.MultibotMessage
import dev.multiprompt.companion.reader.MultibotMessageBlock
import dev.multiprompt.companion.reader.MultibotPromptOption
import dev.multiprompt.companion.reader.MultibotPromptQuestion
import dev.multiprompt.companion.reader.MultibotTodoItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class MultibotToolVisibilityTest {
    @get:Rule val compose = createComposeRule()

    private fun tool(id: String, name: String = "Edit", detail: String = "config.json", status: String = "completed") =
        MultibotMessageBlock.ToolUse(id, name, "", detail, status, null, "OUTPUT_$id")

    private fun message(key: String, role: String = "assistant", text: String = "", blocks: List<MultibotMessageBlock> = emptyList(), todos: List<MultibotTodoItem> = emptyList()) =
        ChatHistoryMessage(key, role, text, "", 0, 1, multibot = MultibotMessage(key, role, text, blocks = blocks, todos = todos))

    private fun toolOnly(key: String, vararg tools: MultibotMessageBlock.ToolUse) =
        message(key, blocks = listOf(MultibotMessageBlock.Text(" ")) + tools)

    private val user = ChatHistoryMessage("u", "user", "Fix it", "", 0, 1)
    private val prose = message("prose", text = "Done", blocks = listOf(tool("p")))
    private val image = message("image", blocks = listOf(tool("i"), MultibotMessageBlock.Image("https://example.test/a.png", null, "Shot")))
    private val prompt = message("prompt", blocks = listOf(MultibotMessageBlock.QuestionPrompt("q", "claude",
        listOf(MultibotPromptQuestion("Continue?", "Review", false, listOf(MultibotPromptOption("Yes", "")))))))
    private val todos = message("todos", blocks = listOf(tool("t")), todos = listOf(MultibotTodoItem("Ship", "pending")))

    @Test fun hiddenToolCallsDropOnlyToolOnlyMessages() {
        val messages = listOf(user, toolOnly("a", tool("a")), prose, image, prompt, todos, toolOnly("b", tool("b")))
        val visible = MultibotToolVisibility.project(messages, showToolCalls = false)
        assertEquals(listOf("u", "prose", "image", "prompt", "todos"), visible.map { it.key })
        val plain = listOf(user, prose)
        assertSame(plain, MultibotToolVisibility.project(plain, showToolCalls = false))
        assertTrue(!MultibotToolVisibility.isToolOnly(user))
        assertTrue(!MultibotToolVisibility.isToolOnly(toolOnly("x", tool("x")).copy(delivery = "Failed")))
    }

    @Test fun shownToolCallsMergeEachBurstIntoOneMessage() {
        val messages = listOf(user, toolOnly("a", tool("a")), toolOnly("b", tool("b"), tool("c")), toolOnly("d", tool("d")), prose, toolOnly("e", tool("e")))
        val visible = MultibotToolVisibility.project(messages, showToolCalls = true)
        assertEquals(listOf("u", "a", "prose", "e"), visible.map { it.key })
        val burst = visible[1]
        assertEquals("a", burst.multibot?.id)
        assertEquals(listOf("a", "b", "c", "d"), burst.multibot?.blocks?.map { (it as MultibotMessageBlock.ToolUse).callId })
        assertSame(messages.last(), visible.last())
    }

    @Test fun anUnreadAnchorOnAHiddenMessageMovesToTheNextVisibleOne() {
        val messages = listOf(user, toolOnly("a", tool("a")), prose)
        val visible = MultibotToolVisibility.project(messages, showToolCalls = false)
        assertEquals("prose", MultibotToolVisibility.visibleKey(messages, visible, "a"))
        assertEquals("u", MultibotToolVisibility.visibleKey(messages, visible, "u"))
        assertEquals(null, MultibotToolVisibility.visibleKey(messages, visible, null))
    }

    @Test fun liveTurnToolsReadOnlyTheTurnAfterTheLastPrompt() {
        val messages = listOf(toolOnly("old", tool("old")), user, toolOnly("a", tool("a")), prose)
        assertEquals(listOf("a", "p"), liveTurnTools(messages).map { it.callId })
        assertTrue(liveTurnTools(listOf(prose, user)).isEmpty())
        val queued = ChatHistoryMessage("q", "user", "Next", "", 0, 1, pending = true)
        assertEquals(listOf("a"), liveTurnTools(listOf(user, toolOnly("a", tool("a")), queued)).map { it.callId })
    }

    @Test fun liveActivityLabelNamesTheLatestRunningRealTool() {
        val read = tool("r", "Read", "/src/foo.kt")
        val edit = tool("e", "Edit", "bar.kt", status = "running")
        val bash = tool("b", "Bash", "ls -la")
        assertEquals("Editing bar.kt", liveActivityLabel(listOf(read, edit, bash)))
        assertEquals("Running command", liveActivityLabel(listOf(read, bash)))
        assertEquals("Reading foo.kt", liveActivityLabel(listOf(read, tool("s", "system", status = "running"), tool("c", "checkpoint"))))
        assertEquals("Searching codebase", liveActivityLabel(listOf(tool("g", "Grep", "needle"))))
        assertEquals("Thinking", liveActivityLabel(listOf(tool("t", "Thinking", "a long thought"))))
        val long = liveActivityLabel(listOf(tool("l", "Read", "a".repeat(80))))
        assertTrue(long.length <= 48)
        assertTrue(long.endsWith("…"))
    }

    @Test fun aClusterChipStartsCollapsedAndRevealsItsToolRows() {
        val blocks = MultibotMessage("m", "assistant", "", blocks = listOf(tool("a"), tool("b", "Bash", "ls"), tool("c", "Read", "x.kt")))
        compose.setContent { MaterialTheme { MultibotMessageBlocks(blocks, clusterTools = true) } }
        compose.onNodeWithText("3 tool calls").assertIsDisplayed()
        compose.onNodeWithTag("tool-cluster-m").assertHasClickAction()
        compose.onNodeWithText("Edited").assertDoesNotExist()
        compose.onNodeWithText("3 tool calls").performClick()
        compose.onNodeWithText("Edited").assertIsDisplayed()
        compose.onNodeWithText("Ran").assertIsDisplayed()
        compose.onNodeWithText("Read").assertIsDisplayed()
        compose.onNodeWithText("3 tool calls").performClick()
        compose.onNodeWithText("Edited").assertDoesNotExist()
    }

    @Test fun aSingleToolClusterSaysOneToolCall() {
        compose.setContent { MaterialTheme { MultibotMessageBlocks(MultibotMessage("m", "assistant", "", blocks = listOf(tool("a"))), clusterTools = true) } }
        compose.onNodeWithText("1 tool call").assertIsDisplayed()
        compose.onNodeWithText("Edited").assertDoesNotExist()
    }

    @Test fun hiddenToolCallsStillShowTodos() {
        val withTodos = MultibotMessage("m", "assistant", "", blocks = listOf(tool("a")), todos = listOf(MultibotTodoItem("Ship", "pending")))
        compose.setContent { MaterialTheme { MultibotMessageBlocks(withTodos, showToolCalls = false, clusterTools = true) } }
        compose.onNodeWithText("Edited").assertDoesNotExist()
        compose.onNodeWithText("1 tool call").assertDoesNotExist()
        compose.onNodeWithText("Tasks · 0 of 1 verified").assertIsDisplayed()
    }

    @Test fun theChatListHidesToolCallsByDefaultAndClustersThemWhenShown() {
        val messages = listOf(user, toolOnly("a", tool("a")), toolOnly("b", tool("b", "Read", "x.kt")), message("reply", text = "All done"))
        compose.setContent { MaterialTheme { ChatHistoryList(messages) } }
        compose.onNodeWithText("All done").assertIsDisplayed()
        compose.onNodeWithText("Edited").assertDoesNotExist()
        compose.onNodeWithText("2 tool calls").assertDoesNotExist()
    }

    @Test fun theChatListShowsOneClusterForAToolBurst() {
        val messages = listOf(user, toolOnly("a", tool("a")), toolOnly("b", tool("b", "Read", "x.kt")), message("reply", text = "All done"))
        compose.setContent { MaterialTheme { ChatHistoryList(messages, showToolCalls = true) } }
        compose.onNodeWithText("2 tool calls").assertIsDisplayed()
        compose.onNodeWithText("1 tool call").assertDoesNotExist()
        compose.onNodeWithText("2 tool calls").performClick()
        compose.onNodeWithText("Edited").assertIsDisplayed()
        compose.onNodeWithText("Read").assertIsDisplayed()
    }

    @Test fun theLiveActivityRowStartsCollapsedAndRevealsTheTurnTools() {
        val tools = listOf(tool("r", "Read", "/src/foo.kt", status = "running"))
        compose.setContent { MaterialTheme { MultibotLiveActivity(tools, sunlight = false) } }
        compose.onNodeWithTag("chat-live-activity").assertHasClickAction()
        compose.onNodeWithText("Reading foo.kt").assertIsDisplayed()
        compose.onNodeWithText("Read").assertDoesNotExist()
        compose.onNodeWithText("Reading foo.kt").performClick()
        compose.onNodeWithText("Read").assertIsDisplayed()
    }
}
