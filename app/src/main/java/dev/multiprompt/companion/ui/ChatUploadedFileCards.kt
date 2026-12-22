package dev.multiprompt.companion.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.SubcomposeAsyncImage
import coil3.compose.SubcomposeAsyncImageContent
import dev.multiprompt.companion.reader.ChatGalleryItem
import dev.multiprompt.companion.reader.ChatUploadedFiles
import dev.multiprompt.companion.reader.UploadedRemoteFile
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

private val UploadedCardShape = RoundedCornerShape(10.dp)
private val UploadedBadgeShape = RoundedCornerShape(6.dp)
private val UploadedThumbnailShape = RoundedCornerShape(8.dp)

internal suspend fun <T> loadQuietly(block: suspend () -> T?): T? = try {
    block()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}

@Composable
internal fun ChatUploadedFileCards(
    files: List<UploadedRemoteFile>,
    uploadedFileLoader: (suspend (UploadedRemoteFile) -> File?)?,
    sunlight: Boolean,
    onOpenItem: (ChatGalleryItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        files.forEach { file ->
            key(file.rawPath) {
                if (file.isImage) {
                    UploadedImageCard(file, uploadedFileLoader, sunlight, onOpenItem)
                } else {
                    UploadedFileCard(file, sunlight) { onOpenItem(ChatGalleryItem.UploadedFile(key = file.rawPath, file = file)) }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun UploadedImageCard(
    file: UploadedRemoteFile,
    uploadedFileLoader: (suspend (UploadedRemoteFile) -> File?)?,
    sunlight: Boolean,
    onOpenItem: (ChatGalleryItem) -> Unit,
) {
    val thumbnail by produceState<File?>(null, file.rawPath, uploadedFileLoader) {
        value = uploadedFileLoader?.let { load -> loadQuietly { load(file) } }
    }
    var menuOpen by remember(file.rawPath) { mutableStateOf(false) }
    val galleryItem = remember(file) { ChatGalleryItem.Image(key = file.rawPath, remoteFile = file, alt = file.fileName) }
    val open = { onOpenItem(galleryItem) }
    val loaded = thumbnail
    if (loaded == null) {
        UploadedFileCard(file, sunlight, open, onLongClick = { menuOpen = true })
    } else {
        SubcomposeAsyncImage(
            model = loaded,
            contentDescription = file.fileName,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp).testTag("uploaded-image-${file.fileName}"),
            loading = { UploadedFileCard(file, sunlight, open, onLongClick = { menuOpen = true }) },
            error = { UploadedFileCard(file, sunlight, open, onLongClick = { menuOpen = true }) },
            success = {
                SubcomposeAsyncImageContent(
                    modifier = Modifier.clip(UploadedThumbnailShape).combinedClickable(
                        role = Role.Image,
                        onClickLabel = "Open image",
                        onLongClickLabel = "Image options",
                        onClick = open,
                        onLongClick = { menuOpen = true },
                    ),
                )
            },
        )
        if (menuOpen && loaded != null) {
            ChatImageLongPressSheet(
                item = galleryItem,
                localFile = loaded,
                onOpenGallery = open,
                onDismiss = { menuOpen = false },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun UploadedFileCard(
    file: UploadedRemoteFile,
    sunlight: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    Row(
        Modifier
            .testTag("uploaded-file-card-${file.fileName}")
            .widthIn(max = 360.dp)
            .heightIn(min = 48.dp)
            .kitSurface(UploadedCardShape)
            .then(
                if (onLongClick != null) {
                    Modifier.combinedClickable(
                        role = Role.Button,
                        onClickLabel = "Preview file",
                        onLongClickLabel = "Image options",
                        onClick = onClick,
                        onLongClick = onLongClick,
                    )
                } else {
                    Modifier.clickable(role = Role.Button, onClickLabel = "Preview file", onClick = onClick)
                },
            )
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        UploadedFileBadge(file.fileName)
        Column(Modifier.weight(1f, fill = false)) {
            Text(
                file.fileName,
                style = Kit.BodyStrong,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                color = chatTextColor(sunlight),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text("Tap to preview", style = Kit.Hint, fontSize = 12.sp, lineHeight = 16.sp, color = chatHintColor(sunlight), maxLines = 1)
        }
    }
}

@Composable
internal fun UploadedFileBadge(fileName: String, modifier: Modifier = Modifier, large: Boolean = false) {
    Box(
        modifier
            .size(if (large) 64.dp else 36.dp)
            .clip(UploadedBadgeShape)
            .background(Kit.SurfaceRaised, UploadedBadgeShape)
            .border(Kit.OutlineWidth, Kit.Outline, UploadedBadgeShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            ChatUploadedFiles.fileExtensionBadge(fileName),
            style = Kit.Label,
            fontSize = if (large) 14.sp else 10.sp,
            letterSpacing = 0.5.sp,
            color = Kit.Text,
            maxLines = 1,
        )
    }
}
