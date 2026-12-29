package dev.multiprompt.companion.ui

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.multiprompt.companion.data.SessionReadStore
import dev.multiprompt.companion.reader.ChatHistoryMessage
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class FoldedUpdateRowTest {
    @get:Rule val compose = createComposeRule()

    private val ping = "[Message from CLI]: [Worker done] MBRU-1 rc=0"
    private val messages = listOf(
        ChatHistoryMessage("ping-1", "user", ping, "", 0, 1),
        ChatHistoryMessage("update", "assistant", "**Merged.** Next one started.\nSecond line.", "", 1, 2),
        ChatHistoryMessage("ping-2", "user", ping, "", 2, 3),
        ChatHistoryMessage("newer", "assistant", "All three pull requests are merged.", "", 3, 4),
    )

    private fun folded() = compose.onNodeWithTag("folded-bg-update-update")

    @Test fun aFoldedUpdateOpensCollapsesAndFollowsTheSetting() {
        val fold = mutableStateOf(true)
        compose.setContent { MaterialTheme { ChatHistoryList(messages, foldOldBackgroundUpdates = fold.value) } }
        folded().assertIsDisplayed()
        compose.onNodeWithText("Background update · Merged. Next one started.").assertIsDisplayed()
        compose.onNodeWithTag("folded-bg-update-newer").assertDoesNotExist()
        folded().performClick()
        folded().assertDoesNotExist()
        compose.onNodeWithTag("chat-message-update").assertIsDisplayed()
        compose.onNodeWithTag("collapse-bg-update-update").performClick()
        folded().assertIsDisplayed()
        compose.runOnIdle { fold.value = false }
        folded().assertDoesNotExist()
        compose.onNodeWithTag("collapse-bg-update-update").assertDoesNotExist()
        compose.onNodeWithTag("chat-message-update").assertIsDisplayed()
    }

    @Test fun aSearchHitOpensAFoldedUpdateUntilTheSearchCloses() {
        val query = mutableStateOf("")
        compose.setContent { MaterialTheme { ChatHistoryList(messages, foldOldBackgroundUpdates = true, findQuery = query.value) } }
        folded().assertIsDisplayed()
        compose.runOnIdle { query.value = "second line" }
        folded().assertDoesNotExist()
        compose.runOnIdle { query.value = "" }
        folded().assertIsDisplayed()
    }

    @Test fun theChoiceDefaultsOnAndSurvivesANewStoreInstance() {
        val context = RuntimeEnvironment.getApplication()
        assertTrue(SessionReadStore(context).foldOldBackgroundUpdates())
        SessionReadStore(context).setFoldOldBackgroundUpdates(false)
        assertFalse(SessionReadStore(context).foldOldBackgroundUpdates())
        SessionReadStore(context).setFoldOldBackgroundUpdates(true)
        assertTrue(SessionReadStore(context).foldOldBackgroundUpdates())
    }
}
