package dev.multiprompt.companion.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ContentResolver
import android.net.Uri
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.platform.PlatformTextInputSession
import androidx.core.view.ContentInfoCompat
import androidx.core.view.OnReceiveContentListener
import androidx.core.view.ViewCompat
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputConnectionCompat

internal const val CLIPBOARD_IMAGE_MISSING = "There is no image on the clipboard"
private const val PASTED_IMAGE_FAILED = "Could not attach the pasted image"
private const val IMAGE_MIME_TYPE = "image/*"
private const val UNKNOWN_MIME_TYPE = "application/octet-stream"
private val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "heic", "heif")

internal class ReceivedImages(val uris: List<Uri>, val remaining: ContentInfoCompat?)

internal fun isImagePasteShortcut(event: KeyEvent): Boolean =
    event.type == KeyEventType.KeyDown && event.key == Key.V &&
        (event.isCtrlPressed || event.isMetaPressed) && !event.isShiftPressed && !event.isAltPressed

internal fun extractClipboardImageUris(clip: ClipData?, resolveMimeType: (Uri) -> String?): List<Uri> {
    if (clip == null || clip.itemCount == 0) return emptyList()
    val items = List(clip.itemCount) { index -> clip.getItemAt(index) }
    if (items.any { item -> item.text?.toString()?.isNotBlank() == true }) return emptyList()
    return items.mapNotNull { item -> item.uri }
        .distinct()
        .filter { uri -> isClipboardImage(uri, clip.description, resolveMimeType) }
}

private fun isClipboardImage(uri: Uri, description: ClipDescription?, resolveMimeType: (Uri) -> String?): Boolean {
    if (uri.scheme != ContentResolver.SCHEME_CONTENT) return false
    val mimeType = runCatching { resolveMimeType(uri) }.getOrNull()?.substringBefore(';')?.trim().orEmpty()
    if (mimeType.startsWith("image/", ignoreCase = true)) return true
    if (mimeType.isNotEmpty() && !mimeType.equals(UNKNOWN_MIME_TYPE, ignoreCase = true)) return false
    return description?.hasMimeType(IMAGE_MIME_TYPE) == true ||
        uri.lastPathSegment.orEmpty().substringAfterLast('.', "").lowercase() in IMAGE_EXTENSIONS
}

internal fun clipboardHasImage(clip: ClipData?, resolveMimeType: (Uri) -> String?): Boolean =
    extractClipboardImageUris(clip, resolveMimeType).isNotEmpty()

internal fun clipboardOffersImage(description: ClipDescription?): Boolean =
    description != null && description.hasMimeType(IMAGE_MIME_TYPE) &&
        !description.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN)

internal fun splitReceivedImages(payload: ContentInfoCompat, resolveMimeType: (Uri) -> String?): ReceivedImages {
    val uris = extractClipboardImageUris(payload.clip, resolveMimeType)
    if (uris.isEmpty()) return ReceivedImages(emptyList(), payload)
    val parts = payload.partition { item -> item.uri != null && item.uri in uris }
    return ReceivedImages(uris, parts.second)
}

internal fun pastedImageFailure(error: Throwable): String = when {
    error is SecurityException -> "$PASTED_IMAGE_FAILED: access to it has expired. Copy it again and paste."
    error.message.isNullOrBlank() -> PASTED_IMAGE_FAILED
    else -> "$PASTED_IMAGE_FAILED: ${error.message}"
}

@Composable
internal fun ImageContentReceiver(enabled: Boolean, onImages: (List<Uri>, ContentInfoCompat) -> Unit) {
    val view = LocalView.current
    val resolver = LocalContext.current.contentResolver
    val currentOnImages by rememberUpdatedState(onImages)
    DisposableEffect(view, enabled) {
        if (enabled) {
            val listener = OnReceiveContentListener { _, payload ->
                val received = splitReceivedImages(payload) { uri -> resolver.getType(uri) }
                if (received.uris.isNotEmpty()) currentOnImages(received.uris, payload)
                received.remaining
            }
            ViewCompat.setOnReceiveContentListener(view, arrayOf(IMAGE_MIME_TYPE), listener)
        }
        onDispose {
            if (enabled) ViewCompat.setOnReceiveContentListener(view, null, null)
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun ImageKeyboardInput(enabled: Boolean, content: @Composable () -> Unit) {
    val interceptor = remember(enabled) { ImageKeyboardInterceptor(enabled) }
    InterceptPlatformTextInput(interceptor, content)
}

@OptIn(ExperimentalComposeUiApi::class)
private class ImageKeyboardInterceptor(private val enabled: Boolean) : PlatformTextInputInterceptor {
    override suspend fun interceptStartInputMethod(
        request: PlatformTextInputMethodRequest,
        nextHandler: PlatformTextInputSession,
    ): Nothing {
        if (!enabled) nextHandler.startInputMethod(request)
        nextHandler.startInputMethod(
            object : PlatformTextInputMethodRequest {
                override fun createInputConnection(outAttributes: EditorInfo): InputConnection {
                    val connection = request.createInputConnection(outAttributes)
                    EditorInfoCompat.setContentMimeTypes(outAttributes, arrayOf(IMAGE_MIME_TYPE))
                    return InputConnectionCompat.createWrapper(nextHandler.view, connection, outAttributes)
                }
            },
        )
    }
}
