package dev.multiprompt.companion.ui

import android.app.Application
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import dev.multiprompt.companion.reader.ChatHistoryMessage
import dev.multiprompt.companion.reader.UploadedRemoteFile
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatGalleryUiTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val temp = TemporaryFolder()

    private val notesPath = "/home/valentin/.multibot/uploads/sess1/notes.txt"
    private val reportPath = "/home/valentin/.multibot/uploads/sess1/report.pdf"

    private fun render(messages: List<ChatHistoryMessage>) {
        val notes = temp.newFile("notes.txt").apply { writeText("first line of notes\nsecond line of notes\n") }
        val report = temp.newFile("report.pdf").apply { writeBytes(byteArrayOf(0x25, 0x50, 0x44, 0x46, 0x00, 0x01, 0x02)) }
        val files = mapOf("notes.txt" to notes, "report.pdf" to report)
        val loader: suspend (UploadedRemoteFile) -> File? = { files[it.fileName] }
        compose.setContent {
            MultipromptTheme(readerStyle = true) {
                ChatHistoryList(messages = messages, uploadedFileLoader = loader)
            }
        }
    }

    private fun waitForTag(tag: String) {
        compose.waitUntil(5_000) { compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun assertInside(text: String, tag: String) {
        compose.onAllNodes(hasText(text) and hasAnyAncestor(hasTestTag(tag)), useUnmergedTree = true).onFirst().assertExists()
    }

    @Test
    fun uploadedPathRendersAsCardInsteadOfRawText() {
        render(listOf(ChatHistoryMessage("a1", "assistant", "Check this file $notesPath", "", 0, 1)))
        compose.onAllNodesWithText("Check this file", substring = true).onFirst().assertIsDisplayed()
        compose.onAllNodesWithText(notesPath, substring = true).assertCountEquals(0)
        compose.onNodeWithTag("uploaded-file-card-notes.txt")
            .assertIsDisplayed()
            .assertTextContains("TXT")
            .assertTextContains("notes.txt")
    }

    @Test
    fun tappingTextCardOpensGalleryWithInlinePreview() {
        render(listOf(ChatHistoryMessage("a1", "assistant", "Check this file $notesPath", "", 0, 1)))
        compose.onNodeWithTag("uploaded-file-card-notes.txt").performClick()
        waitForTag("gallery-text-preview")
        compose.onNodeWithTag("gallery-text-preview", useUnmergedTree = true)
            .assertTextContains("first line of notes", substring = true)
        compose.onNodeWithTag("gallery-text-preview", useUnmergedTree = true)
            .assertTextContains("second line of notes", substring = true)
        compose.onAllNodesWithTag("gallery-counter").assertCountEquals(0)
    }

    @Test
    fun galleryNavigatesAcrossEveryUploadInTheChat() {
        render(
            listOf(
                ChatHistoryMessage("a1", "assistant", "Check this file $notesPath", "", 0, 1),
                ChatHistoryMessage("a2", "assistant", "And the report $reportPath", "", 1, 2),
            ),
        )
        compose.onNodeWithTag("uploaded-file-card-notes.txt").performClick()
        waitForTag("gallery-counter")
        compose.onNodeWithTag("gallery-counter", useUnmergedTree = true).assertTextEquals("1 / 2")
        waitForTag("gallery-text-preview")

        compose.onNodeWithTag("gallery-next").performClick()
        compose.onNodeWithTag("gallery-counter", useUnmergedTree = true).assertTextEquals("2 / 2")
        compose.onNodeWithTag("gallery-title", useUnmergedTree = true).assertTextEquals("report.pdf")
        waitForTag("gallery-file-summary")
        assertInside("PDF", "gallery-file-summary")
        assertInside("Open file", "gallery-file-summary")

        compose.onNodeWithTag("gallery-prev").performClick()
        compose.onNodeWithTag("gallery-counter", useUnmergedTree = true).assertTextEquals("1 / 2")

        compose.onNodeWithTag("gallery-close").performClick()
        compose.waitForIdle()
        compose.onAllNodesWithTag("gallery-counter", useUnmergedTree = true).assertCountEquals(0)
        compose.onAllNodesWithTag("chat-gallery", useUnmergedTree = true).assertCountEquals(0)
    }
}
