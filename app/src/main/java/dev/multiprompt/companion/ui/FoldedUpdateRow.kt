package dev.multiprompt.companion.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal const val FOLD_UPDATES_LABEL = "Fold old background updates"
internal const val FOLD_UPDATES_DETAIL =
    "Short replies to workers, loops and other chats shrink to one line once a newer reply arrives. Tap a line to open it."

internal fun announceFoldUpdates(context: Context, enabled: Boolean) {
    Toast.makeText(context, "$FOLD_UPDATES_LABEL is ${if (enabled) "on" else "off"}.", Toast.LENGTH_SHORT).show()
}

@Composable
internal fun FoldedUpdateRow(text: String, key: String, sunlight: Boolean, onOpen: () -> Unit) {
    val preview = remember(text) { foldedUpdatePreview(text) }
    Row(
        Modifier.fillMaxWidth()
            .testTag("folded-bg-update-$key")
            .incomingInset(sunlight)
            .clickable(onClickLabel = "Open background update", role = Role.Button, onClick = onOpen)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(16.dp), tint = Kit.TextMuted)
        Text(
            "Background update · $preview",
            style = Kit.Hint,
            color = Kit.TextMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
internal fun CollapseUpdateControl(key: String, onCollapse: () -> Unit) {
    Row(
        Modifier.testTag("collapse-bg-update-$key")
            .clip(ReaderInsetRowShape)
            .clickable(onClickLabel = "Collapse background update", role = Role.Button, onClick = onCollapse)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(Icons.Default.KeyboardArrowDown, null, Modifier.size(16.dp), tint = Kit.TextMuted)
        Text("Collapse update", style = Kit.Hint, color = Kit.TextMuted, maxLines = 1)
    }
}
