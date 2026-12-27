package dev.multiprompt.companion.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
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
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val LocalChatGalleryOpener = staticCompositionLocalOf<((ChatGalleryItem) -> Unit)?> { null }

internal val LocalChatImageDownloader = staticCompositionLocalOf<suspend (Context, String, String, File?, String?) -> Result<String>> { ::saveGalleryItemToDownloads }

internal val LocalChatImageCopier = staticCompositionLocalOf<suspend (Context, String, String, File?, String?) -> Result<Unit>> { ::copyGalleryImageToClipboard }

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

private fun isCopyImageShortcut(event: KeyEvent): Boolean =
    event.type == KeyEventType.KeyDown && event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed && event.key == Key.C

private suspend fun copyImageWithToast(
    context: Context,
    item: ChatGalleryItem.Image,
    localFile: File?,
    copier: suspend (Context, String, String, File?, String?) -> Result<Unit>,
) {
    val suggested = ChatUploadedFiles.suggestedDownloadFilename(item)
    val copied = copier(context, suggested, uploadedFileMimeForName(suggested), localFile, item.url).isSuccess
    Toast.makeText(context, if (copied) "Copied image" else "Could not copy image", Toast.LENGTH_SHORT).show()
}

@Composable
internal fun ChatGalleryDialog(
    items: List<ChatGalleryItem>,
    initialIndex: Int,
    remoteImageLoader: (suspend (String) -> File?)?,
    uploadedFileLoader: (suspend (UploadedRemoteFile) -> File?)?,
    onDismiss: () -> Unit,
    onCurrentChange: (ChatGalleryItem) -> Unit = {},
    onSaveToDownloads: (suspend (Context, String, String, File?, String?) -> Result<String>)? = null,
    onCopyImage: (suspend (Context, String, String, File?, String?) -> Result<Unit>)? = null,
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
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var saving by remember(item.key) { mutableStateOf(false) }
    val readyFile = (load as? GalleryLoad.Ready)?.file
    val remoteUrl = (item as? ChatGalleryItem.Image)?.url
    val canDownload = load is GalleryLoad.Ready && (readyFile != null || remoteUrl != null)
    val downloadCurrent: () -> Unit = {
        if (!saving && canDownload) {
            val suggested = ChatUploadedFiles.suggestedDownloadFilename(item)
            val mime = uploadedFileMimeForName(suggested)
            val save: suspend (Context, String, String, File?, String?) -> Result<String> =
                onSaveToDownloads ?: { ctx, name, mimeType, file, url ->
                    saveGalleryItemToDownloads(ctx, name, mimeType, file, url)
                }
            saving = true
            scope.launch {
                try {
                    val savedName = save(context, suggested, mime, readyFile, remoteUrl).getOrNull()
                    if (savedName != null) {
                        Toast.makeText(context, "Saved $savedName to Downloads", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(context, "Could not save file", Toast.LENGTH_SHORT).show()
                    }
                } finally {
                    saving = false
                }
            }
        }
    }
    var copying by remember(item.key) { mutableStateOf(false) }
    val copier = onCopyImage ?: LocalChatImageCopier.current
    val downloader = onSaveToDownloads ?: LocalChatImageDownloader.current
    val canCopyImage = item is ChatGalleryItem.Image && load is GalleryLoad.Ready && (readyFile != null || remoteUrl != null)
    val copyCurrent: () -> Unit = {
        if (!copying && canCopyImage && item is ChatGalleryItem.Image) {
            copying = true
            scope.launch {
                try {
                    copyImageWithToast(context, item, readyFile, copier)
                } finally {
                    copying = false
                }
            }
        }
    }
    val retry = { attempt += 1 }
    val go: (Int) -> Unit = { target ->
        val bounded = target.coerceIn(0, items.lastIndex)
        currentIndex = bounded
        onCurrentChange(items[bounded])
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val focusRequester = remember { FocusRequester() }
        LaunchedEffect(Unit) { focusRequester.requestFocus() }
        CompositionLocalProvider(
            LocalChatImageCopier provides copier,
            LocalChatImageDownloader provides downloader,
        ) {
            Column(
                Modifier.fillMaxSize().background(Kit.Page).testTag("chat-gallery")
                    .onPreviewKeyEvent { event ->
                        val handled = canCopyImage && isCopyImageShortcut(event)
                        if (handled) copyCurrent()
                        handled
                    }
                    .focusRequester(focusRequester)
                    .focusable(),
            ) {
                GalleryTopBar(
                    title = item.title,
                    index = index,
                    count = items.size,
                    localFile = readyFile,
                    canDownload = canDownload,
                    saving = saving,
                    onDownload = downloadCurrent,
                    canCopyImage = canCopyImage,
                    copying = copying,
                    onCopyImage = copyCurrent,
                    onPrevious = { go(index - 1) },
                    onNext = { go(index + 1) },
                    onClose = onDismiss,
                )
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    when (item) {
                        is ChatGalleryItem.Image -> GalleryImage(item, load, retry)
                        is ChatGalleryItem.UploadedFile -> GalleryUploadedFile(item, load, retry, downloadCurrent, saving)
                    }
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
    canDownload: Boolean,
    saving: Boolean,
    onDownload: () -> Unit,
    canCopyImage: Boolean,
    copying: Boolean,
    onCopyImage: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    Column(
        Modifier.fillMaxWidth().background(Kit.Sheet).statusBarsPadding()
            .padding(horizontal = Kit.ScreenEdge, vertical = Kit.ControlGap),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Kit.ControlGap),
        ) {
            Text(
                title,
                style = Kit.BodyStrong,
                color = Kit.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).testTag("gallery-title"),
            )
            if (canCopyImage) {
                KitRoundButton(onCopyImage, Icons.Default.ContentCopy, "Copy image", Modifier.testTag("gallery-copy-image"), enabled = !copying)
            }
            if (canDownload) {
                KitRoundButton(onDownload, Icons.Default.Download, "Download file", Modifier.testTag("gallery-download"), enabled = !saving)
            }
            if (localFile != null) {
                KitRoundButton({ openUploadedFile(context, localFile) }, Icons.Default.Share, "Open or share file", Modifier.testTag("gallery-open-file"))
            }
            KitRoundButton(onClose, Icons.Default.Close, "Close gallery", Modifier.testTag("gallery-close"))
        }
        if (count > 1) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Kit.ControlGap, Alignment.CenterHorizontally),
            ) {
                KitRoundButton(onPrevious, Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous item", Modifier.testTag("gallery-prev"), enabled = index > 0)
                Text(
                    "${index + 1} / $count",
                    style = Kit.Hint,
                    color = Kit.TextMuted,
                    maxLines = 1,
                    modifier = Modifier.kitSurface(Kit.PillShape).padding(horizontal = 10.dp, vertical = 2.dp).testTag("gallery-counter"),
                )
                KitRoundButton(onNext, Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next item", Modifier.testTag("gallery-next"), enabled = index < count - 1)
            }
        }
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
                var menuOpen by remember(item.key) { mutableStateOf(false) }
                val haptics = LocalHapticFeedback.current
                AsyncImage(
                    model = model,
                    contentDescription = item.title,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().testTag("gallery-image").graphicsLayer {
                        scaleX = zoom
                        scaleY = zoom
                        translationX = pan.x
                        translationY = pan.y
                    }.semantics {
                        onLongClick("Image options") {
                            menuOpen = true
                            true
                        }
                    }.pointerInput(item.key) {
                        detectTapGestures(onLongPress = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            menuOpen = true
                        })
                    }.transformable(transform),
                )
                if (menuOpen) {
                    ChatImageLongPressSheet(
                        item = item,
                        localFile = load.file,
                        onOpenGallery = {},
                        onDismiss = { menuOpen = false },
                        showOpenGallery = false,
                    )
                }
            }
        }
    }
}

@Composable
private fun GalleryUploadedFile(
    item: ChatGalleryItem.UploadedFile,
    load: GalleryLoad,
    onRetry: () -> Unit,
    onDownload: () -> Unit,
    saving: Boolean,
) {
    when (load) {
        GalleryLoad.Loading -> GalleryLoading()
        GalleryLoad.Failed -> GalleryError("Could not download ${item.file.fileName}.", onRetry)
        is GalleryLoad.Ready -> {
            val file = load.file
            if (file == null) GalleryError("Could not download ${item.file.fileName}.", onRetry) else GalleryFileContent(item.file, file, onDownload, saving)
        }
    }
}

@Composable
private fun GalleryFileContent(
    remote: UploadedRemoteFile,
    file: File,
    onDownload: () -> Unit,
    saving: Boolean,
) {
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
            if (text != null) GalleryTextPreview(text) else GalleryFileSummary(remote, file, state.size, onDownload, saving)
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
private fun GalleryFileSummary(
    remote: UploadedRemoteFile,
    file: File,
    size: Long,
    onDownload: () -> Unit,
    saving: Boolean,
) {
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
        KitPrimaryButton("Open file", { openUploadedFile(context, file) }, Modifier.fillMaxWidth())
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Kit.ControlGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KitSecondaryButton(if (saving) "Saving…" else "Download", onDownload, Modifier.weight(1f), enabled = !saving)
            KitSecondaryButton("Share", { shareUploadedFile(context, file) }, Modifier.weight(1f))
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

internal suspend fun saveGalleryItemToDownloads(
    context: Context,
    fileName: String,
    mimeType: String,
    localFile: File?,
    remoteUrl: String?,
): Result<String> = withContext(Dispatchers.IO) {
    runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Could not create download")
            try {
                val stream = resolver.openOutputStream(uri) ?: throw IllegalStateException("Could not open download")
                stream.use { output -> writeGallerySource(localFile, remoteUrl, output) }
                val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
            } catch (error: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                throw error
            }
            fileName
        } else {
            val directory = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.cacheDir
            directory.mkdirs()
            File(directory, fileName).outputStream().use { output -> writeGallerySource(localFile, remoteUrl, output) }
            fileName
        }
    }
}

private fun writeGallerySource(localFile: File?, remoteUrl: String?, output: OutputStream) {
    when {
        localFile != null && localFile.isFile -> localFile.inputStream().use { input -> input.copyTo(output) }
        remoteUrl != null && (remoteUrl.startsWith("https://") || remoteUrl.startsWith("http://")) -> downloadRemoteToOutput(remoteUrl, output)
        else -> throw IllegalStateException("File not available")
    }
}

private fun downloadRemoteToOutput(remoteUrl: String, output: OutputStream) {
    val connection = (URL(remoteUrl).openConnection() as? HttpURLConnection)
        ?: throw IllegalStateException("File not available")
    try {
        connection.connectTimeout = 15_000
        connection.readTimeout = 15_000
        connection.instanceFollowRedirects = true
        connection.requestMethod = "GET"
        val code = connection.responseCode
        if (code !in 200..299) throw IllegalStateException("Download failed")
        val limit = ChatUploadedFiles.MAX_DOWNLOAD_BYTES
        if (connection.contentLengthLong > limit.toLong()) throw IllegalStateException("File too large")
        connection.inputStream.use { input -> copyBounded(input, output, limit) }
    } finally {
        connection.disconnect()
    }
}

private fun copyBounded(input: InputStream, output: OutputStream, maxBytes: Int) {
    val buffer = ByteArray(16 * 1024)
    var total = 0L
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        total += count
        if (total > maxBytes) throw IllegalStateException("File too large")
        output.write(buffer, 0, count)
    }
}

internal suspend fun copyGalleryImageToClipboard(
    context: Context,
    suggestedName: String,
    mimeType: String,
    localFile: File?,
    remoteUrl: String?,
): Result<Unit> = withContext(Dispatchers.IO) {
    runCatching {
        val shareable = localFile?.takeIf { isShareableImage(context, it) }
            ?: stageClipboardImage(context, suggestedName, mimeType, localFile, remoteUrl)
        val clip = ClipData.newUri(context.contentResolver, suggestedName, uploadedFileUri(context, shareable))
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(clip)
    }
}

private fun isShareableImage(context: Context, file: File): Boolean =
    file.isFile && uploadedFileMime(file).startsWith("image/") && runCatching { uploadedFileUri(context, file) }.isSuccess

private fun stageClipboardImage(
    context: Context,
    suggestedName: String,
    mimeType: String,
    localFile: File?,
    remoteUrl: String?,
): File {
    val directory = File(context.cacheDir, "multibot-images/clipboard").apply { mkdirs() }
    val temporary = File.createTempFile("copy-", ".tmp", directory)
    try {
        temporary.outputStream().use { output -> writeGallerySource(localFile, remoteUrl, output) }
        val safeName = ChatUploadedFiles.sanitizeDownloadFilename(suggestedName, "image")
        val staged = File(directory, clipboardImageName(safeName, mimeType, temporary))
        check(temporary.renameTo(staged)) { "Could not prepare image" }
        return staged
    } finally {
        temporary.delete()
    }
}

private fun clipboardImageName(safeName: String, mimeType: String, file: File): String {
    if (mimeType.startsWith("image/")) return safeName
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    val detected = bounds.outMimeType?.takeIf { it.startsWith("image/") }
        ?: throw IllegalStateException("Not an image")
    val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(detected) ?: detected.substringAfter('/')
    return "$safeName.$extension"
}

internal fun uploadedFileMimeForName(fileName: String): String {
    val dot = fileName.lastIndexOf('.')
    if (dot < 0) return "application/octet-stream"
    val extension = fileName.substring(dot + 1).lowercase(Locale.US)
    return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "application/octet-stream"
}

private fun uploadedFileUri(context: Context, file: File) =
    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

private fun uploadedFileMime(file: File): String = uploadedFileMimeForName(file.name)

internal fun openUploadedFile(context: Context, file: File) {
    val opened = runCatching {
        val view = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uploadedFileUri(context, file), uploadedFileMime(file))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(view)
    }.isSuccess
    if (!opened) shareUploadedFile(context, file)
}

@Composable
internal fun ChatImageLongPressSheet(
    item: ChatGalleryItem.Image,
    localFile: File?,
    onOpenGallery: () -> Unit,
    onDismiss: () -> Unit,
    showOpenGallery: Boolean = true,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val downloader = LocalChatImageDownloader.current
    var saving by remember(item.key) { mutableStateOf(false) }
    val download = {
        if (!saving) {
            val suggested = ChatUploadedFiles.suggestedDownloadFilename(item)
            val mime = uploadedFileMimeForName(suggested)
            saving = true
            scope.launch {
                val saved = try {
                    downloader(context, suggested, mime, localFile, item.url).getOrNull()
                } finally {
                    saving = false
                }
                if (saved != null) {
                    Toast.makeText(context, "Saved $saved to Downloads", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "Could not save image", Toast.LENGTH_SHORT).show()
                }
                onDismiss()
            }
        }
    }
    val copier = LocalChatImageCopier.current
    var copying by remember(item.key) { mutableStateOf(false) }
    val copy: () -> Unit = {
        if (!copying) {
            copying = true
            scope.launch {
                try {
                    copyImageWithToast(context, item, localFile, copier)
                } finally {
                    copying = false
                }
                onDismiss()
            }
        }
    }
    KitSheet(onDismiss = onDismiss) {
        Text(item.title, style = Kit.Heading, color = Kit.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        KitListGroup {
            KitMenuRow(
                label = "Copy image",
                onClick = copy,
                modifier = Modifier.testTag("chat-image-copy"),
                enabled = !copying,
                icon = Icons.Default.ContentCopy,
            )
            KitMenuRow(
                label = "Download image",
                onClick = download,
                modifier = Modifier.testTag("chat-image-download"),
                enabled = !saving,
                icon = Icons.Default.Download,
            )
            if (showOpenGallery) {
                KitMenuRow(
                    label = "Open in gallery",
                    onClick = {
                        onDismiss()
                        onOpenGallery()
                    },
                    modifier = Modifier.testTag("chat-image-open-gallery"),
                    icon = Icons.Default.Image,
                )
            }
            if (localFile != null) {
                KitMenuRow(
                    label = "Share image",
                    onClick = {
                        onDismiss()
                        shareUploadedFile(context, localFile)
                    },
                    modifier = Modifier.testTag("chat-image-share"),
                    icon = Icons.Default.Share,
                )
            }
        }
    }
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
