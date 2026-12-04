package dev.multiprompt.companion.ui

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import dev.multiprompt.companion.AppUiState
import dev.multiprompt.companion.account.AccountLayout
import dev.multiprompt.companion.account.AccountTab
import dev.multiprompt.companion.account.FAVORITES_SPLIT_ID
import dev.multiprompt.companion.account.FREQUENT_SPLIT_ID
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.TmuxSession
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w390dp-h844dp-mdpi")
class InboxSearchSplitsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val layout = AccountLayout(
        1,
        listOf("Other"),
        listOf(
            AccountTab("starred_chat", "starred_chat", 0, "Other", favorite = true),
            AccountTab("quiet_bot", "quiet_bot", 0, "Other"),
        ),
    )
    private val host = HostProfile("v", "Hetzner", "vps", username = "valentin", keySecretId = "key")
    private val multibot = TmuxSession("v", "multibot-7", 1, 0, 0, title = "Multibot release chat", multibotSessionId = "mb-7")
    private val state = mutableStateOf(
        AppUiState(
            hosts = listOf(host),
            sessions = listOf(
                TmuxSession("v", "starred_chat", 1, 0, 30),
                TmuxSession("v", "quiet_bot", 1, 0, 20),
                multibot,
            ),
            signedIn = true,
            accountLayout = layout,
            accountHosts = mapOf(0 to host),
            selectedWorkspaceId = FAVORITES_SPLIT_ID,
            newestSessionsAtBottom = true,
        ),
    )

    private fun render() {
        compose.setContent {
            MaterialTheme {
                SessionsScreen(
                    state = state.value, signedIn = true, onSignIn = {}, onSignOut = {},
                    onOpen = {}, onOpenTerminal = {}, onArchive = {}, onArchiveUntil = { _, _ -> },
                    onRestore = {}, onDissolve = {}, onEnd = {}, onRestoreDissolved = {}, onForgetDissolved = {},
                    onMarkUnread = {}, onToggleArchived = {}, onSelectSessionBucket = {},
                    onSelectWorkspace = { state.value = state.value.copy(selectedWorkspaceId = it) },
                    onSwitchWorkspace = {}, onMoveWorkspaceSplit = { _, _ -> }, onResetWorkspaceSplitOrder = {},
                    onCreateWorkspace = { null }, onMoveSession = { _, _ -> }, onRenameSession = { _, _ -> null },
                    onSetFavorite = { _, _, _ -> }, onRefresh = {}, onSelectSection = {}, onForgetSession = {},
                    onStartNewSession = {}, onSetNewestSessionsAtBottom = {}, onSetAllSplitOnRight = {},
                    appTheme = AppTheme.SYSTEM, onSetAppTheme = {}, onClearSessionActionError = {},
                    readerDefaultFontScale = 1f, onSetReaderDefaultFontScale = {}, crashReport = null,
                    onClearCrashReport = {}, onMapAccountHost = { _, _ -> }, nowMillis = { 1_800_000_000_000 },
                )
            }
        }
    }

    private fun search(query: String) {
        compose.onNodeWithContentDescription("Search sessions").performClick()
        compose.onNode(hasSetTextAction()).performTextInput(query)
        compose.waitForIdle()
    }

    @Test
    fun searchingFromFavoritesFindsAMultibotChatOutsideTheStarredList() {
        render()
        compose.onNodeWithText("starred_chat").assertIsDisplayed()
        compose.onNodeWithText("quiet_bot").assertDoesNotExist()
        search("Multibot")
        compose.onNodeWithText("Multibot release chat").assertIsDisplayed()
    }

    @Test
    fun searchingFromFrequentSearchesEveryChat() {
        state.value = state.value.copy(selectedWorkspaceId = FREQUENT_SPLIT_ID)
        render()
        search("quiet")
        compose.onNodeWithText("quiet_bot").assertIsDisplayed()
    }

    @Test
    fun selectBotsShowsItsActionBarAndCancelLeavesSelection() {
        render()
        compose.onNodeWithText("starred_chat").performTouchInput { longClick() }
        compose.onNodeWithText("Select bots").performClick()
        compose.onNodeWithText("1 selected").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("1 selected").assertDoesNotExist()
    }

    @Test
    fun systemBackLeavesBotSelection() {
        render()
        compose.onNodeWithText("starred_chat").performTouchInput { longClick() }
        compose.onNodeWithText("Select bots").performClick()
        compose.onNodeWithText("1 selected").assertIsDisplayed()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.onNodeWithText("1 selected").assertDoesNotExist()
    }
}
