package dev.multiprompt.companion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal const val STEER_TAG = "composer-steer-button"
internal const val STEER_HINT_TAG = "composer-steer-hint"

internal fun steerOffered(multibot: Boolean, multibotAgent: String, working: Boolean, draft: String): Boolean =
    multibot && multibotAgent.isNotBlank() && multibotAgent != "shell" && working && draft.isNotBlank()

@Composable
internal fun ComposerSteer(
    visible: State<Boolean>,
    label: String,
    hint: String,
    enabled: Boolean,
    onSteer: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ComposerSteer(visible.value, label, hint, enabled, onSteer, modifier)
}

@Composable
internal fun ComposerSteer(
    visible: Boolean,
    label: String,
    hint: String,
    enabled: Boolean,
    onSteer: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!visible) return
    Row(
        modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            hint,
            modifier = Modifier.weight(1f).testTag(STEER_HINT_TAG),
            style = Kit.Hint,
            color = Kit.TextMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        KitSecondaryButton(
            text = label,
            onClick = onSteer,
            modifier = Modifier.testTag(STEER_TAG),
            enabled = enabled,
        )
    }
}
