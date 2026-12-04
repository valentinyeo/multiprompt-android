package dev.multiprompt.companion.ui

import android.app.Application
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import dev.multiprompt.companion.model.AgentKind
import dev.multiprompt.companion.reader.ChatHistoryMessage
import dev.multiprompt.companion.reader.ChatReactions
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w411dp-h891dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatReactionToggleTest {
    @get:Rule val compose = createComposeRule()

    private val reply = ChatHistoryMessage(
        "reply",
        "assistant",
        "A reply that can take a thumbs up",
        "",
        0,
        1,
        "msg_reply",
    )

    private fun show(
        agent: AgentKind,
        rows: List<ChatHistoryMessage>,
        onReaction: (ChatHistoryMessage, ChatReactions.Emoji) -> Unit,
    ) {
        compose.setContent {
            MultipromptTheme(readerStyle = true) {
                Surface(Modifier.fillMaxSize()) {
                    ChatHistoryList(rows, agent = agent, onReaction = onReaction)
                }
            }
        }
        compose.waitForIdle()
    }

    private fun reactedRows(): List<ChatHistoryMessage> {
        val line = ChatReactions.format(ChatReactions.Emoji.LIKE, reply.requestId, reply.text)!!
        return listOf(reply, ChatHistoryMessage("reaction", "user", line, "", 1, 2))
    }

    @Test
    fun everyAgentRendersTheBadgeDesktopDoes() {
        val agent = mutableStateOf(AgentKind.CLAUDE)
        val rows = mutableStateOf(reactedRows())
        compose.setContent {
            MultipromptTheme(readerStyle = true) {
                Surface(Modifier.fillMaxSize()) {
                    ChatHistoryList(rows.value, agent = agent.value)
                }
            }
        }
        compose.waitForIdle()
        for (next in listOf(AgentKind.CLAUDE, AgentKind.CODEX, AgentKind.ANTIGRAVITY, AgentKind.PI, AgentKind.CURSOR)) {
            agent.value = next
            compose.waitForIdle()
            compose.onNodeWithTag("reaction-badge:like:msg_reply", useUnmergedTree = true).assertIsDisplayed()
        }
    }

    @Test
    fun tappingABadgeRemovesItAtOnceAndTheSheetAddsItBack() {
        val sent = mutableListOf<ChatReactions.Emoji>()
        show(AgentKind.CODEX, reactedRows()) { _, emoji -> sent.add(emoji) }
        val badge = compose.onNodeWithTag("reaction-badge:like:msg_reply", useUnmergedTree = true)
        badge.assertIsDisplayed().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("reaction-badge:like:msg_reply", useUnmergedTree = true).assertDoesNotExist()
        assertEquals(listOf(ChatReactions.Emoji.LIKE), sent)
        compose.onNodeWithTag("chat-message-reply").performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onNodeWithTag("reaction-like").assertIsDisplayed().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("reaction-badge:like:msg_reply", useUnmergedTree = true).assertIsDisplayed()
        assertEquals(listOf(ChatReactions.Emoji.LIKE, ChatReactions.Emoji.LIKE), sent)
    }

    @Test
    fun aUserMessageOnANonClaudeAgentCanTakeAReaction() {
        val mine = ChatHistoryMessage("mine", "user", "My own question", "", 0, 1, "msg_mine")
        val sent = mutableListOf<Pair<String, ChatReactions.Emoji>>()
        show(AgentKind.ANTIGRAVITY, listOf(mine)) { message, emoji -> sent.add(message.key to emoji) }
        compose.onNodeWithText("My own question").performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onNodeWithTag("reaction-like").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(listOf("mine" to ChatReactions.Emoji.LIKE), sent)
        compose.onNodeWithTag("reaction-badge:like:msg_mine", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun theSheetOffersEveryEmojiForAssistantMessage() {
        show(AgentKind.PI, listOf(reply)) { _, _ -> }
        compose.onNodeWithTag("chat-message-reply").performTouchInput { longClick() }
        compose.waitForIdle()
        ChatReactions.Emoji.entries.forEach {
            compose.onNodeWithTag("reaction-${it.name.lowercase()}").assertIsDisplayed()
        }
    }

    @Test
    fun theSheetOffersEveryEmojiForUserMessage() {
        val mine = ChatHistoryMessage("mine", "user", "My own question", "", 0, 1, "msg_mine")
        show(AgentKind.PI, listOf(mine)) { _, _ -> }
        compose.onNodeWithText("My own question").performTouchInput { longClick() }
        compose.waitForIdle()
        ChatReactions.Emoji.entries.forEach {
            compose.onNodeWithTag("reaction-${it.name.lowercase()}").assertIsDisplayed()
        }
    }
}
