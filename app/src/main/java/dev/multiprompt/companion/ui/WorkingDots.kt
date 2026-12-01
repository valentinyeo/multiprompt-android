package dev.multiprompt.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.multiprompt.companion.reader.ChatHistoryMessage
import dev.multiprompt.companion.reader.ReaderState
import kotlinx.coroutines.delay

internal fun ReaderState.isWorking(): Boolean = sending || (hookState?.active ?: working)

internal fun awaitingReply(messages: List<ChatHistoryMessage>, openQuestions: Int): Boolean =
    openQuestions == 0 && messages.lastOrNull()?.role == "user"

internal fun workingDotAlpha(dot: Int, phase: Int): Float =
    if (dot == phase.mod(3)) 0.85f else 0.3f

internal const val WORKING_DOT_STEP_MS = 300L

@Composable
internal fun WorkingDots() {
    var phase by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(WORKING_DOT_STEP_MS)
            phase = (phase + 1).mod(3)
        }
    }
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 12.dp).semantics { contentDescription = "Working" },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            repeat(3) { dot ->
                val alpha = workingDotAlpha(dot, phase)
                Box(Modifier.size(5.dp).background(MaterialTheme.colorScheme.onSurface.copy(alpha = alpha), CircleShape))
            }
        }
        Text("Thinking", style = Kit.Hint, color = Kit.TextMuted)
    }
}
