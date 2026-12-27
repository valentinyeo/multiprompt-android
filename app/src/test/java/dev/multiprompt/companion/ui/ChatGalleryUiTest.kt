package dev.multiprompt.companion.ui

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import dev.multiprompt.companion.reader.ChatGalleryItem
import dev.multiprompt.companion.reader.ChatHistoryMessage
import dev.multiprompt.companion.reader.MultibotMessage
import dev.multiprompt.companion.reader.MultibotMessageBlock
import dev.multiprompt.companion.reader.UploadedRemoteFile
import java.io.File
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    private data class DownloadCall(
        val fileName: String,
        val mimeType: String,
        val localFile: File?,
        val remoteUrl: String?,
    )

    private fun pngBytes(): ByteArray = Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8/5+hHgAHggJ/PchI7wAAAABJRU5ErkJggg==",
    )

    private fun renderLongPressSheet(
        item: ChatGalleryItem.Image,
        localFile: File?,
        onOpenGallery: () -> Unit = {},
    ): Pair<MutableState<Boolean>, AtomicReference<DownloadCall?>> {
        val open = mutableStateOf(true)
        val calls = AtomicReference<DownloadCall?>(null)
        compose.setContent {
            MultipromptTheme(readerStyle = true) {
                CompositionLocalProvider(
                    LocalChatImageDownloader provides { _, fileName, mimeType, file, remoteUrl ->
                        calls.set(DownloadCall(fileName, mimeType, file, remoteUrl))
                        Result.success(fileName)
                    },
                ) {
                    if (open.value) {
                        ChatImageLongPressSheet(
                            item = item,
                            localFile = localFile,
                            onOpenGallery = onOpenGallery,
                            onDismiss = { open.value = false },
                        )
                    }
                }
            }
        }
        return open to calls
    }

    @Test
    fun longPressSheetDownloadsImageWithSanitizedFilename() {
        val url = "https://cdn.example.com/my:photo.jpg?raw=1#frag"
        val local = temp.newFile("local.png").apply { writeBytes(pngBytes()) }
        val (open, calls) = renderLongPressSheet(item = ChatGalleryItem.Image(key = url, url = url), localFile = local)
        compose.onNodeWithText("Download image").assertIsDisplayed()
        compose.onNodeWithText("Open in gallery").assertIsDisplayed()
        compose.onNodeWithText("Share image").assertIsDisplayed()
        compose.onNodeWithTag("chat-image-download").performClick()
        compose.waitUntil(5_000) { calls.get() != null }
        val call = calls.get()!!
        assertEquals("my_photo.jpg", call.fileName)
        assertEquals("image/jpeg", call.mimeType)
        assertEquals(local, call.localFile)
        assertEquals(url, call.remoteUrl)
        compose.waitUntil(5_000) { !open.value }
        compose.waitForIdle()
        compose.onAllNodesWithTag("chat-image-download", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun longPressSheetHidesShareWithoutLocalFileAndOpensGallery() {
        val url = "https://cdn.example.com/photo.png"
        var openedGallery = 0
        val (open, _) = renderLongPressSheet(
            item = ChatGalleryItem.Image(key = url, url = url),
            localFile = null,
            onOpenGallery = { openedGallery += 1 },
        )
        compose.onNodeWithText("Download image").assertIsDisplayed()
        compose.onNodeWithText("Open in gallery").assertIsDisplayed()
        compose.onAllNodesWithText("Share image", useUnmergedTree = true).assertCountEquals(0)
        compose.onNodeWithTag("chat-image-open-gallery").performClick()
        compose.waitUntil(5_000) { !open.value && openedGallery == 1 }
        compose.waitForIdle()
        compose.onAllNodesWithTag("chat-image-open-gallery", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun longPressOnUploadedImageOpensSheetAndDownloads() {
        val photo = temp.newFile("photo.png").apply { writeBytes(pngBytes()) }
        val remote = UploadedRemoteFile("/home/valentin/.multibot/uploads/sess1/photo.png", "sess1", "photo.png", true)
        val calls = AtomicReference<DownloadCall?>(null)
        compose.setContent {
            MultipromptTheme(readerStyle = true) {
                CompositionLocalProvider(
                    LocalChatImageDownloader provides { _, fileName, mimeType, file, remoteUrl ->
                        calls.set(DownloadCall(fileName, mimeType, file, remoteUrl))
                        Result.success(fileName)
                    },
                ) {
                    ChatUploadedFileCards(
                        files = listOf(remote),
                        uploadedFileLoader = { photo },
                        sunlight = false,
                        onOpenItem = {},
                    )
                }
            }
        }
        waitForTag("uploaded-image-photo.png")
        compose.onNodeWithTag("uploaded-image-photo.png", useUnmergedTree = true).performTouchInput { longClick() }
        waitForTag("chat-image-download")
        compose.onNodeWithTag("chat-image-download").performClick()
        compose.waitUntil(5_000) { calls.get() != null }
        val call = calls.get()!!
        assertEquals("photo.png", call.fileName)
        assertEquals("image/png", call.mimeType)
        assertEquals(photo, call.localFile)
        assertNull(call.remoteUrl)
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("chat-image-download", useUnmergedTree = true).fetchSemanticsNodes().isEmpty()
        }
    }

    private data class SaveCall(
        val fileName: String,
        val mimeType: String,
        val localFile: File?,
        val remoteUrl: String?,
    )

    private fun renderGallery(
        item: ChatGalleryItem,
        uploadedFileLoader: (suspend (UploadedRemoteFile) -> File?)? = null,
    ): AtomicReference<SaveCall?> {
        val calls = AtomicReference<SaveCall?>()
        compose.setContent {
            MultipromptTheme(readerStyle = true) {
                ChatGalleryDialog(
                    items = listOf(item),
                    initialIndex = 0,
                    remoteImageLoader = null,
                    uploadedFileLoader = uploadedFileLoader,
                    onDismiss = {},
                    onSaveToDownloads = { _, fileName, mimeType, localFile, remoteUrl ->
                        calls.set(SaveCall(fileName, mimeType, localFile, remoteUrl))
                        Result.success(fileName)
                    },
                )
            }
        }
        return calls
    }

    @Test
    fun galleryDownloadSavesLoadedUploadedFile() {
        val report = temp.newFile("report.pdf").apply { writeBytes(byteArrayOf(0x25, 0x50, 0x44, 0x46, 0x00)) }
        val remote = UploadedRemoteFile(reportPath, "sess1", "report.pdf", false)
        val calls = renderGallery(
            item = ChatGalleryItem.UploadedFile(key = reportPath, file = remote),
            uploadedFileLoader = { report },
        )
        waitForTag("gallery-download")
        compose.onNodeWithTag("gallery-download").assertIsDisplayed().performClick()
        compose.waitUntil(5_000) { calls.get() != null }
        val call = calls.get()!!
        assertEquals("report.pdf", call.fileName)
        assertEquals("application/pdf", call.mimeType)
        assertEquals(report, call.localFile)
        assertNull(call.remoteUrl)
    }

    @Test
    fun galleryDownloadSavesRemoteImageUrlWithSanitizedFilename() {
        val url = "https://cdn.example.com/my:photo.jpg?raw=1#frag"
        val calls = renderGallery(item = ChatGalleryItem.Image(key = url, url = url))
        waitForTag("gallery-download")
        compose.onNodeWithTag("gallery-download").assertIsDisplayed().performClick()
        compose.waitUntil(5_000) { calls.get() != null }
        val call = calls.get()!!
        assertEquals("my_photo.jpg", call.fileName)
        assertEquals("image/jpeg", call.mimeType)
        assertNull(call.localFile)
        assertEquals(url, call.remoteUrl)
    }

    @Test
    fun galleryDownloadHiddenWhileLoadingOrFailed() {
        val gate = CompletableDeferred<File?>()
        val remote = UploadedRemoteFile(reportPath, "sess1", "report.pdf", false)
        val calls = renderGallery(
            item = ChatGalleryItem.UploadedFile(key = reportPath, file = remote),
            uploadedFileLoader = { gate.await() },
        )
        waitForTag("gallery-loading")
        compose.onAllNodesWithTag("gallery-download", useUnmergedTree = true).assertCountEquals(0)
        compose.runOnIdle { gate.complete(null) }
        waitForTag("gallery-error")
        compose.onAllNodesWithTag("gallery-download", useUnmergedTree = true).assertCountEquals(0)
        assertNull(calls.get())
    }

    private val attachedNames = listOf("51012.jpg", "51014.jpg")
    private val homePaths = attachedNames.map { "/home/valentin/.multibot/uploads/sess1/$it" }
    private val tildePaths = attachedNames.map { "~/.multibot/uploads/sess1/$it" }

    private fun renderSentImages(textPaths: List<String>, images: List<MultibotMessageBlock.Image>): List<String> {
        val photo = temp.newFile("photo.png").apply { writeBytes(pngBytes()) }
        val text = (textPaths + "It's several questions BTW").joinToString("\n")
        val multibot = MultibotMessage(
            id = "mb1",
            role = "user",
            text = text,
            blocks = listOf(MultibotMessageBlock.Text(text)) + images,
        )
        val blockLoads = CopyOnWriteArrayList<String>()
        compose.setContent {
            MultipromptTheme(readerStyle = true) {
                ChatHistoryList(
                    messages = listOf(ChatHistoryMessage("u1", "user", text, "", 0, 1, multibot = multibot)),
                    remoteImageLoader = { path ->
                        blockLoads += path
                        photo
                    },
                    uploadedFileLoader = { photo },
                )
            }
        }
        attachedNames.forEach { waitForTag("uploaded-image-$it") }
        compose.waitForIdle()
        return blockLoads
    }

    private fun imageBlock(path: String) = MultibotMessageBlock.Image(url = null, localPath = path, alt = "Block image")

    private fun imageBlockNodes(alt: String) =
        compose.onAllNodes(hasText(alt) or hasContentDescription(alt), useUnmergedTree = true)

    private fun assertEachUploadShownOnce(blockLoads: List<String>) {
        attachedNames.forEach { compose.onAllNodesWithTag("uploaded-image-$it", useUnmergedTree = true).assertCountEquals(1) }
        imageBlockNodes("Block image").assertCountEquals(0)
        assertEquals(emptyList<String>(), blockLoads)
        compose.onAllNodesWithText("It's several questions BTW", substring = true, useUnmergedTree = true).onFirst().assertExists()
        compose.onAllNodesWithText(".multibot/uploads", substring = true, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun sentImagesInTextAndBlocksRenderOnce() {
        assertEachUploadShownOnce(renderSentImages(homePaths, homePaths.map(::imageBlock)))
    }

    @Test
    fun sentImagesWithTildeTextAndHomeBlocksRenderOnce() {
        assertEachUploadShownOnce(renderSentImages(tildePaths, homePaths.map(::imageBlock)))
    }

    @Test
    fun otherImageBlocksStillRenderBesideUploads() {
        val cachePath = "/tmp/cache.png"
        val blockLoads = renderSentImages(
            homePaths,
            homePaths.map(::imageBlock) + listOf(
                MultibotMessageBlock.Image(url = null, localPath = cachePath, alt = "Cached diagram"),
                MultibotMessageBlock.Image(url = "https://example.invalid/chart.png", localPath = null, alt = "Web chart"),
            ),
        )
        compose.waitUntil(5_000) { blockLoads.isNotEmpty() }
        assertEquals(listOf(cachePath), blockLoads.distinct())
        imageBlockNodes("Block image").assertCountEquals(0)
        imageBlockNodes("Cached diagram").onFirst().assertExists()
        imageBlockNodes("Web chart").onFirst().assertExists()
    }

    @Test
    fun repeatedUploadWithAnotherSpellingOpensTheWholeGallery() {
        render(
            listOf(
                ChatHistoryMessage("a1", "assistant", "~/.multibot/uploads/sess1/report.pdf $notesPath", "", 0, 1),
                ChatHistoryMessage("a2", "assistant", reportPath, "", 1, 2),
            ),
        )
        compose.onAllNodesWithTag("uploaded-file-card-report.pdf").onFirst().performClick()
        waitForTag("gallery-counter")
        compose.onNodeWithTag("gallery-counter", useUnmergedTree = true).assertTextEquals("1 / 2")
        compose.onNodeWithTag("gallery-close").performClick()
        compose.waitForIdle()
        compose.onAllNodesWithTag("uploaded-file-card-report.pdf")[1].performClick()
        waitForTag("gallery-counter")
        compose.onNodeWithTag("gallery-counter", useUnmergedTree = true).assertTextEquals("1 / 2")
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
