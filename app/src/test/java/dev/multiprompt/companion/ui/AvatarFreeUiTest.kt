package dev.multiprompt.companion.ui

import android.app.Application
import dev.multiprompt.companion.BuildConfig
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.multiprompt.companion.model.TmuxSession
import dev.multiprompt.companion.reader.MentionChat
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AvatarFreeUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun mentionNameAndTargetStillPickWithoutAFace() {
        val chat = MentionChat("Friendly name", "raw-session", "host", 4)
        var picked: MentionChat? = null
        compose.setContent {
            MultipromptTheme(sunlight = false, material3 = false) {
                ChatMentionPicker(listOf(chat)) { picked = it }
            }
        }
        compose.onNodeWithContentDescription("Robot raw-session", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("Friendly name").assertIsDisplayed()
        compose.onNodeWithText("Bot").performClick()
        compose.runOnIdle { assertEquals(chat, picked) }
    }

    @Test fun roomNameAndMembersStillOpenWithoutFaces() {
        val room = RoomSummary("room", "Planning", listOf(RoomMember("one", "one", "Member One", 3)))
        var opened = false
        compose.setContent {
            MultipromptTheme(sunlight = false, material3 = false) {
                RoomRow(room) { opened = true }
            }
        }
        compose.onNodeWithContentDescription("Robot Member One", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("Member One").assertIsDisplayed()
        compose.onNodeWithText("Planning").performClick()
        compose.runOnIdle { assertEquals(true, opened) }
    }

    @Test fun roomRowShowsThePreviewAndItsAgeWhenItHasOne() {
        val room = RoomSummary(
            "room",
            "Planning",
            listOf(RoomMember("one", "one", "Member One", 3)),
            updatedAtMs = System.currentTimeMillis() - 2 * 60 * 60 * 1000L,
            lastPreview = "Mock is ready",
        )
        compose.setContent {
            MultipromptTheme(sunlight = false, material3 = false) {
                RoomRow(room) { }
            }
        }
        compose.onNodeWithText("Planning").assertIsDisplayed()
        compose.onNodeWithText("Mock is ready").assertIsDisplayed()
        compose.onNodeWithText("2h").assertIsDisplayed()
        compose.onNodeWithText("Member One").assertDoesNotExist()
    }

    @Test fun floatingReaderKeepsNavigationWithoutAFace() = reader(true)

    @Test fun alternateReaderKeepsNavigationAndModelWithoutAFace() = reader(false)

    private fun reader(floating: Boolean) {
        val session = TmuxSession("host", "raw-session", 1, 0, 0, accountName = "Friendly name")
        var menus = 0
        var versions = 0
        var backs = 0
        compose.setContent {
            MultipromptTheme(sunlight = false, material3 = true, readerStyle = floating) {
                ReaderTopBar(session, "Model", onModelCommand = {}, onOpenTerminal = {},
                    onReleaseNotes = { versions++ }, onMenuClick = { menus++ }, menuContent = {}, onBack = { backs++ })
            }
        }
        compose.onNodeWithContentDescription("Robot raw-session", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("Friendly name").assertIsDisplayed()
        compose.onNodeWithContentDescription("Session actions").performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.runOnIdle { assertEquals(1, menus); assertEquals(1, backs); assertEquals(0, versions) }
        compose.onNodeWithContentDescription(versionReleaseNotesDescription(BuildConfig.VERSION_NAME)).assertDoesNotExist()
        if (!floating) compose.onNodeWithText("Model").assertIsDisplayed()
    }
}
