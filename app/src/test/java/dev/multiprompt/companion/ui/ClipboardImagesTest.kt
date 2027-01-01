package dev.multiprompt.companion.ui

import android.app.Application
import android.content.ClipData
import android.content.ClipDescription
import android.net.Uri
import android.view.KeyEvent as AndroidKeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.core.view.ContentInfoCompat
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputConnectionCompat
import androidx.core.view.inputmethod.InputContentInfoCompat
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w390dp-h844dp-mdpi")
class ClipboardImagesTest {
    @get:Rule val compose = createComposeRule()

    private val png = Uri.parse("content://photos/images/1")
    private val jpeg = Uri.parse("content://photos/images/2")
    private val pdf = Uri.parse("content://files/3")
    private val types = mapOf(png to "image/png", jpeg to "IMAGE/JPEG", pdf to "application/pdf")
    private val resolve: (Uri) -> String? = { uri -> types[uri] }

    private fun clip(vararg items: ClipData.Item, mimeTypes: Array<String> = arrayOf("image/png")): ClipData {
        val clip = ClipData(ClipDescription("copied", mimeTypes), items.first())
        items.drop(1).forEach(clip::addItem)
        return clip
    }

    private fun uris(vararg uris: Uri, mimeTypes: Array<String> = arrayOf("image/png")): ClipData =
        clip(*uris.map { uri -> ClipData.Item(uri) }.toTypedArray(), mimeTypes = mimeTypes)

    private fun key(
        code: Int = AndroidKeyEvent.KEYCODE_V,
        meta: Int = 0,
        action: Int = AndroidKeyEvent.ACTION_DOWN,
    ) = KeyEvent(AndroidKeyEvent(0L, 0L, action, code, 0, meta))

    @Test fun controlOrMetaVPastesAnImage() {
        assertTrue(isImagePasteShortcut(key(meta = AndroidKeyEvent.META_CTRL_ON)))
        assertTrue(isImagePasteShortcut(key(meta = AndroidKeyEvent.META_META_ON)))
    }

    @Test fun otherKeysNeverPasteAnImage() {
        val ctrl = AndroidKeyEvent.META_CTRL_ON
        val secretPaste = key(meta = ctrl or AndroidKeyEvent.META_SHIFT_ON)
        assertFalse(isImagePasteShortcut(secretPaste))
        assertTrue(isPlainPasteShortcut(secretPaste))
        assertFalse(isImagePasteShortcut(key(meta = ctrl or AndroidKeyEvent.META_ALT_ON)))
        assertFalse(isImagePasteShortcut(key(meta = ctrl, action = AndroidKeyEvent.ACTION_UP)))
        assertFalse(isImagePasteShortcut(key(code = AndroidKeyEvent.KEYCODE_C, meta = ctrl)))
        assertFalse(isImagePasteShortcut(key()))
    }

    @Test fun copiedImagesAreFoundOnceEach() {
        assertEquals(listOf(png), extractClipboardImageUris(uris(png), resolve))
        assertEquals(listOf(png, jpeg), extractClipboardImageUris(uris(png, jpeg, png), resolve))
        assertTrue(clipboardHasImage(uris(png), resolve))
    }

    @Test fun copiedTextWinsOverItsPreviewPicture() {
        val cells = clip(ClipData.Item("A1\tB1"), ClipData.Item(png), mimeTypes = arrayOf("text/plain", "image/png"))
        assertEquals(emptyList<Uri>(), extractClipboardImageUris(cells, resolve))
        assertFalse(clipboardHasImage(cells, resolve))
        assertFalse(clipboardOffersImage(cells.description))
    }

    @Test fun blankTextDoesNotHideAnImage() {
        assertEquals(listOf(png), extractClipboardImageUris(clip(ClipData.Item("  "), ClipData.Item(png)), resolve))
    }

    @Test fun otherFilesAndEmptyClipboardsHaveNoImage() {
        val text = Uri.parse("content://files/notes")
        assertEquals(emptyList<Uri>(), extractClipboardImageUris(uris(pdf, mimeTypes = arrayOf("application/pdf")), resolve))
        assertEquals(emptyList<Uri>(), extractClipboardImageUris(uris(text, mimeTypes = arrayOf("text/plain"))) { "text/plain" })
        assertEquals(emptyList<Uri>(), extractClipboardImageUris(null, resolve))
        assertFalse(clipboardHasImage(null, resolve))
        assertFalse(clipboardOffersImage(null))
    }

    @Test fun anUnknownTypeFallsBackToTheClipDescriptionThenTheExtension() {
        val named = Uri.parse("content://files/Photo.HEIC")
        val unnamed = Uri.parse("content://files/9")
        val generic = arrayOf("application/octet-stream")
        assertEquals(listOf(unnamed), extractClipboardImageUris(uris(unnamed)) { null })
        assertEquals(listOf(named), extractClipboardImageUris(uris(named, mimeTypes = generic)) { "application/octet-stream" })
        assertEquals(emptyList<Uri>(), extractClipboardImageUris(uris(unnamed, mimeTypes = generic)) { null })
        assertEquals(listOf(named), extractClipboardImageUris(uris(named, mimeTypes = generic)) { throw SecurityException() })
    }

    @Test fun filePathsFromOtherAppsAreIgnored() {
        assertEquals(emptyList<Uri>(), extractClipboardImageUris(uris(Uri.parse("file:///data/private.png"))) { null })
    }

    @Test fun receivedImagesLeaveOtherItemsBehind() {
        val payload = ContentInfoCompat.Builder(
            uris(png, pdf, jpeg, mimeTypes = arrayOf("image/png", "application/pdf")),
            ContentInfoCompat.SOURCE_DRAG_AND_DROP,
        ).build()
        val received = splitReceivedImages(payload, resolve)
        assertEquals(listOf(png, jpeg), received.uris)
        val remaining = checkNotNull(received.remaining).clip
        assertEquals(1, remaining.itemCount)
        assertEquals(pdf, remaining.getItemAt(0).uri)
    }

    @Test fun receivedContentIsFullyConsumedOrLeftAlone() {
        val images = ContentInfoCompat.Builder(uris(png), ContentInfoCompat.SOURCE_INPUT_METHOD).build()
        assertNull(splitReceivedImages(images, resolve).remaining)
        val text = ContentInfoCompat.Builder(ClipData.newPlainText("", "hello"), ContentInfoCompat.SOURCE_CLIPBOARD).build()
        val untouched = splitReceivedImages(text, resolve)
        assertEquals(emptyList<Uri>(), untouched.uris)
        assertSame(text, untouched.remaining)
    }

    @Test fun aFailedPasteSaysWhy() {
        assertEquals("Could not attach the pasted image: The image is empty", pastedImageFailure(IllegalStateException("The image is empty")))
        assertEquals("Could not attach the pasted image", pastedImageFailure(IllegalStateException()))
        assertTrue(pastedImageFailure(SecurityException("Permission Denial")).endsWith("Copy it again and paste."))
    }

    private fun focusedKeyboard(enabled: Boolean, onImages: (List<Uri>) -> Unit): Pair<InputConnection, EditorInfo> {
        lateinit var view: View
        compose.setContent {
            view = LocalView.current
            ImageContentReceiver(enabled) { uris, _ -> onImages(uris) }
            ImageKeyboardInput(enabled) {
                BasicTextField(TextFieldValue(""), onValueChange = {}, modifier = Modifier.size(200.dp, 48.dp).testTag("composer"))
            }
        }
        compose.onNodeWithTag("composer").performClick()
        compose.waitForIdle()
        val info = EditorInfo()
        val connection = compose.runOnIdle { view.onCreateInputConnection(info) }
        assertNotNull(connection)
        return connection to info
    }

    private fun commit(connection: InputConnection, info: EditorInfo): Boolean = compose.runOnIdle {
        val content = InputContentInfoCompat(png, ClipDescription("image", arrayOf("image/png")), null)
        InputConnectionCompat.commitContent(connection, info, content, 0, null)
    }

    @Test fun anImageFromTheKeyboardReachesTheComposer() {
        val received = mutableListOf<Uri>()
        val (connection, info) = focusedKeyboard(enabled = true) { received += it }
        assertArrayEquals(arrayOf("image/*"), EditorInfoCompat.getContentMimeTypes(info))
        assertTrue(commit(connection, info))
        assertEquals(listOf(png), received)
    }

    @Test fun aShellComposerDoesNotOfferKeyboardImages() {
        val received = mutableListOf<Uri>()
        val (connection, info) = focusedKeyboard(enabled = false) { received += it }
        assertEquals(0, EditorInfoCompat.getContentMimeTypes(info).size)
        assertFalse(commit(connection, info))
        assertEquals(emptyList<Uri>(), received)
    }
}
