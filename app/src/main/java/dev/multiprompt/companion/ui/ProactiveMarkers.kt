package dev.multiprompt.companion.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.multiprompt.companion.model.MultibotProactiveConfig
import dev.multiprompt.companion.model.proactiveDescription

@Composable
internal fun SessionProactiveMarker(proactive: MultibotProactiveConfig) {
    Icon(
        Icons.Default.Schedule,
        contentDescription = proactiveDescription(proactive),
        modifier = Modifier.size(14.dp).testTag("session-proactive-marker"),
        tint = Kit.TextMuted,
    )
}

@Composable
internal fun HeaderProactiveChip(
    proactive: MultibotProactiveConfig,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val description = proactiveDescription(proactive)
    Row(
        modifier.testTag("header-proactive-chip")
            .kitSurface(Kit.PillShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }
            .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Default.Schedule, null, Modifier.size(12.dp), tint = Kit.TextMuted)
        Text(
            proactive.cadenceLabel(),
            style = Kit.Hint.copy(fontSize = 12.sp, lineHeight = 16.sp),
            color = Kit.TextSecondary,
            maxLines = 1,
            softWrap = false,
        )
    }
}
