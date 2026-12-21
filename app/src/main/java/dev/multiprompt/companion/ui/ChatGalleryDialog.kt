package dev.multiprompt.companion.ui

import android.content.Context
import android.content.Intent
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import coil3.compose.AsyncImage
import dev.multiprompt.companion.reader.ChatGalleryItem
import dev.multiprompt.companion.reader.ChatUploadedFiles
import dev.multiprompt.companion.reader.TextFilePreview
import dev.multiprompt.companion.reader.UploadedRemoteFile
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal val LocalChatGalleryOpener = staticCompositionLocalOf<((ChatGalleryItem) -> Unit)?> { null }

private sealed interface GalleryLoad {
    data object Loading : GalleryLoad
    data class Ready(val file: File?) : GalleryLoad
    data object Failed : GalleryLoad
}

private sealed interface GalleryPreview {
    data object Reading : GalleryPreview
    data class Read(val text: TextFilePreview?, val size: Long) : GalleryPreview
}

private val GalleryPanelShape = RoundedCornerShape(12.dp)

@Composable
internal fun ChatGalleryDialog(
    items: List<ChatGalleryItem>,
    initialIndex: Int,
    remoteImageLoader: (suspend (String) -> File?)?,
    uploadedFileLoader: (suspend (UploadedRemoteFile) -> File?)?,
    onDismiss: () -> Unit,
    onCurrentChange: (ChatGalleryItem) -> Unit = {},
) {
    if (items.isEmpty()) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    var currentIndex by remember(items, initialIndex) {
        mutableIntStateOf(initialIndex.coerceIn(0, items.lastIndex.coerceAtLeast(0)))
    }
    val index = currentIndex.coerceIn(0, items.lastIndex)
    val item = items[index]
    var attempt by remember(item.key) { mutableIntStateOf(0) }
    val load by produceState<GalleryLoad>(GalleryLoad.Loading, item, attempt, remoteImageLoader, uploadedFileLoader) {
        value = GalleryLoad.Loading
        value = loadGalleryItem(item, remoteImageLoader, uploadedFileLoader)
    }
    val retry = { attempt += 1 }
    val go: (Int) -> Unit = { target ->
        val bounded = target.coerceIn(0, items.lastIndex)
        currentIndex = bounded
        onCurrentChange(items[bounded])
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Kit.Page).testTag("chat-gallery")) {
            GalleryTopBar(
                title = item.title,
                index = index,
                count = items.size,
                localFile = (load as? GalleryLoad.Ready)?.file,
                onPrevious = { go(index - 1) },
                onNext = { go(index + 1) },
                onClose = onDismiss,
            )
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                when (item) {
                    is ChatGalleryItem.Image -> GalleryImage(item, load, retry)
                    is ChatGalleryItem.UploadedFile -> GalleryUploadedFile(item, load, retry)
                }
            }
        }
    }
}

private suspend fun loadGalleryItem(
    item: ChatGalleryItem,
    remoteImageLoader: (suspend (String) -> File?)?,
    uploadedFileLoader: (suspend (UploadedRemoteFile) -> File?)?,
): GalleryLoad {
    val file: File? = when (item) {
        is ChatGalleryItem.Image -> {
            val remote = item.remoteFile
            val path = item.localPath
            when {
                remote != null -> uploadedFileLoader?.let { load -> loadQuietly { load(remote) } }
                item.url == null && path != null -> remoteImageLoader?.let { load -> loadQuietly { load(path) } }
                item.url != null -> return GalleryLoad.Ready(null)
                else -> null
            }
        }
        is ChatGalleryItem.UploadedFile -> uploadedFileLoader?.let { load -> loadQuietly { load(item.file) } }
    }
    return if (file == null) GalleryLoad.Failed else GalleryLoad.Ready(file)
}

@Composable
private fun GalleryTopBar(
    title: String,
    index: Int,
    count: Int,
    localFile: File?,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    Row(
        Modifier.fillMaxWidth().background(Kit.Sheet).statusBarsPadding()
            .padding(horizontal = Kit.ScreenEdge, vertical = Kit.ControlGap),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Kit.ControlGap),
    ) {
        Row(
            Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Kit.ControlGap),
        ) {
            Text(
                title,
                style = Kit.BodyStrong,
                color = Kit.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false).testTag("gallery-title"),
            )
            if (count > 1) {
                Text(
                    "${index + 1} / $count",
                    style = Kit.Hint,
                    color = Kit.TextMuted,
                    maxLines = 1,
                    modifier = Modifier.kitSurface(Kit.PillShape).padding(horizontal = 10.dp, vertical = 2.dp).testTag("gallery-counter"),
                )
            }
        }
        if (count > 1) {
            KitRoundButton(onPrevious, Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous item", Modifier.testTag("gallery-prev"), enabled = index > 0)
            KitRoundButton(onNext, Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next item", Modifier.testTag("gallery-next"), enabled = index < count - 1)
        }
        if (localFile != null) {
            KitRoundButton({ openUploadedFile(context, localFile) }, Icons.Default.Share, "Open or share file", Modifier.testTag("gallery-open-file"))
        }
        KitRoundButton(onClose, Icons.Default.Close, "Close gallery", Modifier.testTag("gallery-close"))
    }
}

@Composable
private fun GalleryImage(item: ChatGalleryItem.Image, load: GalleryLoad, onRetry: () -> Unit) {
    when (load) {
        GalleryLoad.Loading -> GalleryLoading()
        GalleryLoad.Failed -> GalleryError("Could not load this image.", onRetry)
        is GalleryLoad.Ready -> {
            val model: Any? = load.file ?: item.url
            if (model == null) {
                GalleryError("Could not load this image.", onRetry)
            } else {
                var zoom by remember(item.key) { mutableFloatStateOf(1f) }
                var pan by remember(item.key) { mutableStateOf(Offset.Zero) }
                val transform = rememberTransformableState { scale, offset, _ ->
                    zoom = (zoom * scale).coerceAtLeast(1f)
                    pan = if (zoom == 1f) Offset.Zero else pan + offset
                }
                AsyncImage(
                    model = model,
                    contentDescription = item.title,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().testTag("gallery-image").graphicsLayer {
                        scaleX = zoom
                        scaleY = zoom
                        translationX = pan.x
                        translationY = pan.y
                    }.transformable(transform),
                )
            }
        }
    }
}

@Composable
private fun GalleryUploadedFile(item: ChatGalleryItem.UploadedFile, load: GalleryLoad, onRetry: () -> Unit) {
    when (load) {
        GalleryLoad.Loading -> GalleryLoading()
        GalleryLoad.Failed -> GalleryError("Could not download ${item.file.fileName}.", onRetry)
        is GalleryLoad.Ready -> {
            val file = load.file
            if (file == null) GalleryError("Could not download ${item.file.fileName}.", onRetry) else GalleryFileContent(item.file, file)
        }
    }
}

@Composable
private fun GalleryFileContent(remote: UploadedRemoteFile, file: File) {
    val preview by produceState<GalleryPreview>(GalleryPreview.Reading, file) {
        value = GalleryPreview.Reading
        value = withContext(Dispatchers.IO) {
            val size = file.length()
            val text = runCatching {
                if (size > ChatUploadedFiles.MAX_TEXT_PREVIEW_BYTES) null else ChatUploadedFiles.buildTextPreview(remote.fileName, file.readBytes())
            }.getOrNull()
            GalleryPreview.Read(text, size)
        }
    }
    when (val state = preview) {
        GalleryPreview.Reading -> GalleryLoading()
        is GalleryPreview.Read -> {
            val text = state.text
            if (text != null) GalleryTextPreview(text) else GalleryFileSummary(remote, file, state.size)
        }
    }
}

@Composable
private fun GalleryTextPreview(preview: TextFilePreview) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().padding(Kit.ScreenEdge).kitSurface(GalleryPanelShape)) {
        Row(
            Modifier.fillMaxWidth().background(Kit.SurfaceRaised).padding(horizontal = Kit.ScreenEdge, vertical = Kit.ControlGap),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Kit.ControlGap),
        ) {
            Column(Modifier.weight(1f)) {
                Text(ChatUploadedFiles.formatFileSize(preview.totalBytes), style = Kit.Hint, color = Kit.TextSecondary, maxLines = 1)
                if (preview.truncated) {
                    Text("Showing first part of file", style = Kit.Hint, fontSize = 12.sp, color = Kit.TextMuted, maxLines = 1)
                }
            }
            KitSecondaryButton("Copy", {
                clipboard.setText(AnnotatedString(preview.text))
                Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
            })
        }
        KitDivider()
        Box(
            Modifier.weight(1f).fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .horizontalScroll(rememberScrollState())
                .padding(Kit.ScreenEdge),
        ) {
            Text(
                preview.text,
                fontFamily = FontFamily.Monospace,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = Kit.Text,
                softWrap = false,
                modifier = Modifier.testTag("gallery-text-preview"),
            )
        }
    }
}

@Composable
private fun GalleryFileSummary(remote: UploadedRemoteFile, file: File, size: Long) {
    val context = LocalContext.current
    Column(
        Modifier
            .padding(Kit.SideChange)
            .widthIn(max = 360.dp)
            .fillMaxWidth()
            .kitSurface(Kit.CardShape)
            .padding(24.dp)
            .testTag("gallery-file-summary"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        UploadedFileBadge(remote.fileName, large = true)
        Text(
            remote.fileName,
            style = Kit.BodyStrong,
            color = Kit.Text,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(ChatUploadedFiles.formatFileSize(size), style = Kit.Hint, color = Kit.TextMuted)
        Row(horizontalArrangement = Arrangement.spacedBy(Kit.ControlGap)) {
            KitPrimaryButton("Open file", { openUploadedFile(context, file) })
            KitSecondaryButton("Share", { shareUploadedFile(context, file) })
        }
    }
}

@Composable
private fun GalleryLoading() {
    Box(Modifier.fillMaxSize().testTag("gallery-loading"), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = Kit.TextMuted)
    }
}

@Composable
private fun GalleryError(message: String, onRetry: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(Kit.SideChange).testTag("gallery-error"),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(message, style = Kit.Body, color = Kit.Text, textAlign = TextAlign.Center)
        Text("Check the connection to your computer and try again.", style = Kit.Hint, color = Kit.TextMuted, textAlign = TextAlign.Center)
        KitSecondaryButton("Retry", onRetry)
    }
}

private fun uploadedFileUri(context: Context, file: File) =
    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

private fun uploadedFileMime(file: File): String =
    MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase(Locale.US)) ?: "application/octet-stream"

internal fun openUploadedFile(context: Context, file: File) {
    val opened = runCatching {
        val view = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uploadedFileUri(context, file), uploadedFileMime(file))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(view)
    }.isSuccess
    if (!opened) shareUploadedFile(context, file)
}

internal fun shareUploadedFile(context: Context, file: File) {
    val shared = runCatching {
        val send = Intent(Intent.ACTION_SEND)
            .setType(uploadedFileMime(file))
            .putExtra(Intent.EXTRA_STREAM, uploadedFileUri(context, file))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(send, file.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess
    if (!shared) Toast.makeText(context, "Could not open this file", Toast.LENGTH_SHORT).show()
}
