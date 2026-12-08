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

    private fun actions(
        settings: () -> Unit = {},
        restartIdle: () -> Unit = {},
        release: () -> Unit = {},
        newRoom: (() -> Unit)? = null,
    ) = PaletteActions(
        newSession = {},
        newRoom = newRoom,
        newWorkspace = {},
        openSettings = settings,
        voiceSettings = {},
        setTheme = {},
        selectBucket = {},
        unreadOnly = false,
        toggleUnreadOnly = {},
        refresh = {},
        restartIdleChats = restartIdle,
        aiUsage = {},
        releaseNotes = release,
        account = PaletteAccount(true, {}, {}),
        theme = AppTheme.DARK,
    )

    @Test fun overflowOpensSettingsWithoutConfigurationLinks() {
        var settingsCalls = 0
        compose.setContent {
            MaterialTheme {
                InboxOverflowMenu(actions(settings = { settingsCalls++ }))
            }
        }
        compose.onNodeWithContentDescription("Session list actions").performClick()
        compose.onNodeWithText("Hosts").assertDoesNotExist()
        compose.onNodeWithText("Workspaces").assertDoesNotExist()
        compose.onNodeWithText("Update").assertDoesNotExist()
        compose.onNodeWithText("Open Settings").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithTag("command-palette-search").assertDoesNotExist()
        compose.runOnIdle { assertEquals(1, settingsCalls) }
    }

    @Test fun versionOpensReleaseNotesOnce() {
        var calls = 0
        compose.setContent {
            MaterialTheme {
                InboxOverflowMenu(actions(release = { calls++ }))
            }
        }
        compose.onNodeWithContentDescription("Session list actions").performClick()
        compose.onNodeWithText("Release notes").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithTag("command-palette-search").assertDoesNotExist()
        compose.runOnIdle { assertEquals(1, calls) }
    }

    @Test fun overflowRestartIdleChatsInvokesCallbackAndClosesMenu() {
        var restarts = 0
        compose.setContent {
            MaterialTheme {
                InboxOverflowMenu(actions(restartIdle = { restarts++ }))
            }
        }
        compose.onNodeWithContentDescription("Session list actions").performClick()
        compose.onNodeWithText("Restart all idle chats").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithTag("command-palette-search").assertDoesNotExist()
        compose.runOnIdle { assertEquals(1, restarts) }
    }

    @Test fun newRoomLivesInTheOverflowMenuAndNotInTheSessionList() {
        var rooms = 0
        compose.setContent {
            MaterialTheme {
                InboxOverflowMenu(actions(newRoom = { rooms++ }))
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
                InboxOverflowMenu(actions())
            }
        }
        compose.onNodeWithContentDescription("Session list actions").performClick()
        compose.onNodeWithText("New Room").assertDoesNotExist()
    }
}
