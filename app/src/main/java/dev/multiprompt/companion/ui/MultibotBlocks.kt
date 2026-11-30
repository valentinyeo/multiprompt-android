package dev.multiprompt.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import coil3.compose.SubcomposeAsyncImage
import coil3.compose.SubcomposeAsyncImageContent
import dev.multiprompt.companion.reader.MultibotDiffBlock
import dev.multiprompt.companion.reader.MultibotMessage
import dev.multiprompt.companion.reader.MultibotMessageBlock
import dev.multiprompt.companion.reader.MultibotTodoItem
import java.io.File

@Composable
internal fun MultibotMessageBlocks(
    message: MultibotMessage,
    remoteImageLoader: (suspend (String) -> File?)? = null,
    sunlight: Boolean = false,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        message.blocks.forEach { block ->
            when (block) {
                is MultibotMessageBlock.ToolUse -> MultibotToolCard(block, sunlight)
                is MultibotMessageBlock.Image -> MultibotImage(block, remoteImageLoader)
                is MultibotMessageBlock.QuestionPrompt -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    block.questions.forEach { question ->
                        Text(question.header.ifBlank { "Question" }, style = Kit.BodyStrong, color = Kit.Text)
                        Text(question.question, style = Kit.Body, color = Kit.Text)
                        question.options.forEach { option ->
                            Text(listOf(option.label, option.description).filter { it.isNotBlank() }.joinToString(" — "), style = Kit.Hint, color = Kit.TextMuted)
                        }
                    }
                }
                else -> Unit
            }
        }
        MultibotTodos(message.todos)
    }
}

@Composable
private fun MultibotToolCard(tool: MultibotMessageBlock.ToolUse, sunlight: Boolean) {
    var expanded by remember(tool.callId, tool.name) { mutableStateOf(false) }
    val status = when (tool.status) {
        "running", "in_progress", "pending" -> "Running"
        "error", "failed" -> "Error"
        else -> "Done"
    }
    Column(
        Modifier.fillMaxWidth().kitSurface(Kit.CardShape).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Column(
            Modifier.fillMaxWidth()
                .clickable(onClickLabel = if (expanded) "Hide tool details" else "Show tool details") { expanded = !expanded },
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(tool.name, style = Kit.BodyStrong, color = Kit.Text)
            if (tool.summary.isNotBlank()) Text(tool.summary, style = Kit.Hint, color = Kit.Text)
            Text(status, style = Kit.Hint, color = Kit.TextMuted)
        }
        if (expanded) {
            if (tool.detail.isNotBlank()) Text(tool.detail, style = Kit.Hint, color = Kit.Text, fontFamily = FontFamily.Monospace)
            tool.output?.takeIf { it.isNotBlank() }?.let { Text(it, style = Kit.Hint, color = Kit.Text, fontFamily = FontFamily.Monospace) }
            tool.diff?.let { MultibotDiff(it, sunlight) }
        }
    }
}

@Composable
private fun MultibotDiff(diff: MultibotDiffBlock, sunlight: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        diff.path?.let { Text(it, style = Kit.Hint, color = Kit.Text, fontFamily = FontFamily.Monospace) }
        Text("+${diff.added} -${diff.removed}", style = Kit.Hint, color = Kit.TextMuted, fontFamily = FontFamily.Monospace)
        diff.lines.forEach { line ->
            Text(
                line, style = Kit.Hint, fontFamily = FontFamily.Monospace,
                color = when {
                    line.startsWith("+") -> terminalGreen(sunlight)
                    line.startsWith("-") -> terminalRed(sunlight)
                    else -> Kit.Text
                },
            )
        }
        if (diff.truncatedLines > 0) Text("${diff.truncatedLines} more lines", style = Kit.Hint, color = Kit.TextMuted)
    }
}

@Composable
internal fun MultibotTodos(todos: List<MultibotTodoItem>) {
    if (todos.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        todos.forEach { todo ->
            val mark = when (todo.status) {
                "completed" -> "✓"
                "in_progress" -> "◐"
                else -> "☐"
            }
            Text("$mark ${todo.content}", style = Kit.Hint, color = Kit.Text)
        }
    }
}

@Composable
private fun MultibotImage(image: MultibotMessageBlock.Image, remoteImageLoader: (suspend (String) -> File?)?) {
    val url = image.url?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
    val path = image.localPath?.takeIf { it.isNotBlank() }
    val local by produceState<File?>(null, url, path, remoteImageLoader) {
        if (url == null && path != null) value = remoteImageLoader?.invoke(path)
    }
    val model: Any? = url ?: local
    val alt = image.alt.ifBlank { path?.substringAfterLast('/') ?: "Image unavailable" }
    var expanded by remember(model) { mutableStateOf(false) }
    if (model == null) {
        Text(alt, style = Kit.Hint, color = Kit.TextMuted)
    } else {
        SubcomposeAsyncImage(
            model = model, contentDescription = alt, contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp),
            loading = { Text(alt, style = Kit.Hint, color = Kit.TextMuted) },
            error = { Text(alt, style = Kit.Hint, color = Kit.TextMuted) },
            success = { SubcomposeAsyncImageContent(modifier = Modifier.clickable(onClickLabel = "Expand image") { expanded = true }) },
        )
    }
    if (expanded) {
        Dialog(onDismissRequest = { expanded = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            var zoom by remember(model) { mutableFloatStateOf(1f) }
            var pan by remember(model) { mutableStateOf(Offset.Zero) }
            val transform = rememberTransformableState { scale, offset, _ ->
                zoom = (zoom * scale).coerceAtLeast(1f)
                pan = if (zoom == 1f) Offset.Zero else pan + offset
            }
            Box(Modifier.fillMaxSize().background(Kit.Page)) {
                AsyncImage(
                    model = model, contentDescription = "Full screen image", contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().graphicsLayer {
                        scaleX = zoom
                        scaleY = zoom
                        translationX = pan.x
                        translationY = pan.y
                    }.transformable(transform),
                )
                KitRoundButton({ expanded = false }, Icons.Default.Close, "Close image", Modifier.align(Alignment.TopEnd).padding(12.dp))
            }
        }
    }
}
