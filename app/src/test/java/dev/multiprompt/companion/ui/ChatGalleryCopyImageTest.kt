package dev.multiprompt.companion.ui

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.core.content.FileProvider
import dev.multiprompt.companion.reader.ChatGalleryItem
import dev.multiprompt.companion.reader.UploadedRemoteFile
import java.io.File
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatGalleryCopyImageTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val temp = TemporaryFolder()

    private data class CopyCall(val fileName: String, val mimeType: String, val localFile: File?, val remoteUrl: String?)

    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val photoItem = ChatGalleryItem.Image(key = "photo", localPath = "/tmp/photo.png")
    private val calls = CopyOnWriteArrayList<CopyCall>()
    private val recordCopy: suspend (Context, String, String, File?, String?) -> Result<Unit> = { _, name, mime, file, url ->
        calls += CopyCall(name, mime, file, url)
        Result.success(Unit)
    }

    @Before
    fun forgetProviderRootsFromEarlierTests() {
        val field = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
        (field.get(null) as MutableMap<*, *>).clear()
    }

    private fun pngBytes(): ByteArray = Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8/5+hHgAHggJ/PchI7wAAAABJRU5ErkJggg==",
    )

    private fun photoFile(): File = temp.newFile("photo.png").apply { writeBytes(pngBytes()) }

    private fun showGallery(
        item: ChatGalleryItem,
        imageLoader: (suspend (String) -> File?)? = null,
        fileLoader: (suspend (UploadedRemoteFile) -> File?)? = null,
        copier: suspend (Context, String, String, File?, String?) -> Result<Unit> = recordCopy,
    ) {
        compose.setContent {
            MultipromptTheme(readerStyle = true) {
                ChatGalleryDialog(
                    items = listOf(item),
                    initialIndex = 0,
                    remoteImageLoader = imageLoader,
                    uploadedFileLoader = fileLoader,
                    onDismiss = {},
                    onCopyImage = copier,
                )
            }
        }
    }

    private fun waitForTag(tag: String) {
        compose.waitUntil(5_000) { compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun assertMissing(tag: String) {
        compose.onAllNodesWithTag(tag, useUnmergedTree = true).assertCountEquals(0)
    }

    private fun pressCtrlC() {
        compose.waitForIdle()
        compose.onNodeWithTag("chat-gallery").performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.C) } }
        compose.waitForIdle()
    }

    @Test
    fun galleryButtonCopiesLoadedImage() {
        val photo = photoFile()
        showGallery(photoItem, imageLoader = { photo })
        waitForTag("gallery-copy-image")
        compose.onNodeWithTag("gallery-close").assertIsDisplayed()
        compose.onNodeWithTag("gallery-copy-image").assertIsDisplayed().performClick()
        compose.waitUntil(5_000) { calls.isNotEmpty() }
        assertEquals(listOf(CopyCall("image.png", "image/png", photo, null)), calls.toList())
    }

    @Test
    fun galleryButtonIgnoresSecondTapWhileCopying() {
        val photo = photoFile()
        val gate = CompletableDeferred<Unit>()
        showGallery(
            photoItem,
            imageLoader = { photo },
            copier = { ctx, name, mime, file, url ->
                recordCopy(ctx, name, mime, file, url).also { gate.await() }
            },
        )
        waitForTag("gallery-copy-image")
        compose.onNodeWithTag("gallery-copy-image").performClick()
        compose.waitUntil(5_000) { calls.isNotEmpty() }
        compose.onNodeWithTag("gallery-copy-image").performClick()
        compose.waitForIdle()
        assertEquals(1, calls.size)
        gate.complete(Unit)
        compose.waitForIdle()
        compose.onNodeWithTag("gallery-copy-image").performClick()
        compose.waitUntil(5_000) { calls.size == 2 }
    }

    @Test
    fun galleryButtonHiddenWhileLoadingAndAfterFailure() {
        val gate = CompletableDeferred<File?>()
        showGallery(photoItem, imageLoader = { gate.await() })
        waitForTag("gallery-loading")
        assertMissing("gallery-copy-image")
        compose.runOnIdle { gate.complete(null) }
        waitForTag("gallery-error")
        assertMissing("gallery-copy-image")
        pressCtrlC()
        assertTrue(calls.isEmpty())
    }

    @Test
    fun uploadedFileOffersNoImageCopy() {
        val notes = temp.newFile("notes.txt").apply { writeText("hello") }
        val remote = UploadedRemoteFile("/home/user/.multibot/uploads/sess1/notes.txt", "sess1", "notes.txt", false)
        showGallery(ChatGalleryItem.UploadedFile(key = "notes", file = remote), fileLoader = { notes })
        waitForTag("gallery-download")
        assertMissing("gallery-copy-image")
        pressCtrlC()
        assertTrue(calls.isEmpty())
    }

    @Test
    fun ctrlCCopiesLoadedImage() {
        val photo = photoFile()
        showGallery(photoItem, imageLoader = { photo })
        waitForTag("gallery-copy-image")
        pressCtrlC()
        compose.waitUntil(5_000) { calls.isNotEmpty() }
        assertEquals(photo, calls.single().localFile)
    }

    @Test
    fun longPressInGalleryOpensMenuThatCopies() {
        val photo = photoFile()
        showGallery(photoItem, imageLoader = { photo })
        waitForTag("gallery-image")
        compose.onNodeWithTag("gallery-image").performTouchInput { longClick() }
        waitForTag("chat-image-copy")
        assertMissing("chat-image-open-gallery")
        compose.onNodeWithTag("chat-image-copy").performClick()
        compose.waitUntil(5_000) { calls.isNotEmpty() }
        assertEquals(photo, calls.single().localFile)
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("chat-image-copy", useUnmergedTree = true).fetchSemanticsNodes().isEmpty()
        }
    }

    @Test
    fun longPressSheetCopiesAndDismisses() {
        val photo = photoFile()
        val url = "https://cdn.example.com/my:photo.jpg?raw=1#frag"
        val open = mutableStateOf(true)
        compose.setContent {
            MultipromptTheme(readerStyle = true) {
                CompositionLocalProvider(LocalChatImageCopier provides recordCopy) {
                    if (open.value) {
                        ChatImageLongPressSheet(
                            item = ChatGalleryItem.Image(key = url, url = url),
                            localFile = photo,
                            onOpenGallery = {},
                            onDismiss = { open.value = false },
                        )
                    }
                }
            }
        }
        compose.onNodeWithTag("chat-image-copy").assertIsDisplayed().performClick()
        compose.waitUntil(5_000) { !open.value }
        compose.waitForIdle()
        assertEquals(listOf(CopyCall("my_photo.jpg", "image/jpeg", photo, url)), calls.toList())
        assertMissing("chat-image-copy")
    }

    private fun copy(name: String, mime: String, file: File?): Result<Unit> =
        runBlocking { copyGalleryImageToClipboard(context, name, mime, file, null) }

    private fun currentClip(): ClipData? =
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip

    private fun assertClipHoldsPng() {
        val clip = currentClip()!!
        val uri = clip.getItemAt(0).uri
        assertEquals("content", uri.scheme)
        assertEquals("${context.packageName}.fileprovider", uri.authority)
        assertTrue(clip.description.hasMimeType("image/png"))
    }

    private fun stagedFiles(): List<File> =
        File(context.cacheDir, "multibot-images/clipboard").listFiles().orEmpty().toList()

    private fun cachedImage(name: String): File =
        File(File(context.cacheDir, "multibot-images").apply { mkdirs() }, name).apply { writeBytes(pngBytes()) }

    @Test
    fun cachedPngIsSharedWithoutAnotherCopy() {
        copy("photo.png", "image/png", cachedImage("photo.png")).getOrThrow()
        assertClipHoldsPng()
        assertTrue(stagedFiles().isEmpty())
    }

    @Test
    fun cachedImageWithoutExtensionIsPastedAsAnImage() {
        copy("avatar", "application/octet-stream", cachedImage("0a1b2c3d")).getOrThrow()
        assertClipHoldsPng()
        val staged = stagedFiles().single()
        assertEquals("avatar.png", staged.name)
        assertArrayEquals(pngBytes(), staged.readBytes())
    }

    @Test
    fun imageOutsideSharedFoldersIsStagedFirst() {
        copy("photo.png", "image/png", photoFile()).getOrThrow()
        assertClipHoldsPng()
        assertArrayEquals(pngBytes(), stagedFiles().single().readBytes())
    }

    @Test
    fun missingImageFailsAndLeavesClipboardAlone() {
        assertTrue(copy("photo.png", "image/png", null).isFailure)
        assertNull(currentClip())
        assertTrue(stagedFiles().isEmpty())
    }
}
