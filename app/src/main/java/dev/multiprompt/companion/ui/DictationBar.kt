package dev.multiprompt.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.multiprompt.companion.dictation.AudioLevel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

private const val LevelBars = 9

@Composable
internal fun DictationPill(
    level: StateFlow<Float>,
    enabled: Boolean,
    onCancel: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.height(Kit.ControlInnerSize).kitSurface(Kit.PillShape, Kit.SurfaceRaised)
            .padding(start = 4.dp, end = 8.dp)
            .testTag("dictation-pill"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            Modifier.size(28.dp).clip(CircleShape).background(Kit.Text)
                .clickable(enabled = enabled, role = Role.Button, onClick = onStop)
                .semantics { contentDescription = "Stop dictation" }
                .testTag("dictation-stop"),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Default.Stop, null, Modifier.size(14.dp), tint = Kit.Page) }
        LevelMark(level, Kit.Text)
        DictationClock(Kit.TextSecondary)
        Box(
            Modifier.size(24.dp).clip(CircleShape).background(Kit.Outline)
                .clickable(enabled = enabled, role = Role.Button, onClick = onCancel)
                .semantics { contentDescription = "Cancel dictation" }
                .testTag("dictation-cancel"),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Default.Close, null, Modifier.size(14.dp), tint = Kit.TextSecondary) }
    }
}

@Composable
private fun DictationClock(color: Color) {
    var elapsed by remember { mutableStateOf(0L) }
    LaunchedEffect(Unit) {
        val started = System.currentTimeMillis()
        while (true) {
            elapsed = System.currentTimeMillis() - started
            delay(250)
        }
    }
    Text(
        AudioLevel.timer(elapsed),
        color = color,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        modifier = Modifier.testTag("dictation-timer"),
    )
}

@Composable
private fun LevelMark(level: StateFlow<Float>, color: Color) {
    val history = remember { mutableStateListOf<Float>() }
    LaunchedEffect(level) {
        while (true) {
            history.add(level.value)
            while (history.size > LevelBars) history.removeAt(0)
            delay(80)
        }
    }
    val lit = AudioLevel.litDots(history, LevelBars)
    Row(
        Modifier.width(32.dp).testTag("dictation-meter"),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        lit.forEach { on ->
            Box(
                Modifier
                    .size(width = 2.dp, height = if (on) 14.dp else 4.dp)
                    .background(if (on) color else color.copy(alpha = 0.4f), CircleShape),
            )
        }
    }
}
