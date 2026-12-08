package dev.multiprompt.companion.ui

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SignInMenuTest {
    @get:Rule
    val compose = createComposeRule()

    @Test fun overflowOpensSettingsWithoutConfigurationLinks() {
        var settingsCalls = 0
        compose.setContent {
            MaterialTheme {
                InboxOverflowMenu(
                    onSettings = { settingsCalls++ },
                    onArrangeSplits = {}, onNewWorkspace = {}, onRefresh = {},
                )
            }
        }
        compose.onNodeWithContentDescription("Session list actions").performClick()
        compose.onNodeWithText("Hosts").assertDoesNotExist()
        compose.onNodeWithText("Workspaces").assertDoesNotExist()
        compose.onNodeWithText("Update").assertDoesNotExist()
        compose.onNodeWithText("Settings").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("Settings").assertDoesNotExist()
        compose.runOnIdle { assertEquals(1, settingsCalls) }
    }

    @Test fun versionOpensReleaseNotesOnce() {
        var calls = 0
        compose.setContent {
            MaterialTheme {
                InboxOverflowMenu(
                    onSettings = {}, onArrangeSplits = {}, onNewWorkspace = {}, onRefresh = {},
                    onReleaseNotes = { calls++ },
                )
            }
        }
        compose.onNodeWithContentDescription("Session list actions").performClick()
        compose.onNodeWithTag("app-version").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithTag("app-version").assertDoesNotExist()
        compose.runOnIdle { assertEquals(1, calls) }
    }

    @Test fun overflowRestartIdleChatsInvokesCallbackAndClosesMenu() {
        var restarts = 0
        compose.setContent {
            MaterialTheme {
                InboxOverflowMenu(
                    onSettings = {}, onArrangeSplits = {}, onNewWorkspace = {}, onRefresh = {},
                    onRestartIdleChats = { restarts++ },
                )
            }
        }
        compose.onNodeWithContentDescription("Session list actions").performClick()
        compose.onNodeWithText("Restart all idle chats").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("Restart all idle chats").assertDoesNotExist()
        compose.runOnIdle { assertEquals(1, restarts) }
    }

    @Test fun newRoomLivesInTheOverflowMenuAndNotInTheSessionList() {
        var rooms = 0
        compose.setContent {
            MaterialTheme {
                InboxOverflowMenu(
                    onSettings = {}, onArrangeSplits = {}, onNewWorkspace = {}, onRefresh = {},
                    onNewRoom = { rooms++ },
                )
            }
        }
        compose.onNodeWithText("New Room").assertDoesNotExist()
        compose.onNodeWithContentDescription("Session list actions").performClick()
        compose.onNodeWithText("New Room").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("New Room").assertDoesNotExist()
        compose.runOnIdle { assertEquals(1, rooms) }
    }

    @Test fun theOverflowMenuHidesNewRoomWithoutAMultibotHost() {
        compose.setContent {
            MaterialTheme {
                InboxOverflowMenu(
                    onSettings = {}, onArrangeSplits = {}, onNewWorkspace = {}, onRefresh = {},
                )
            }
        }
        compose.onNodeWithContentDescription("Session list actions").performClick()
        compose.onNodeWithText("New Room").assertDoesNotExist()
    }
}
