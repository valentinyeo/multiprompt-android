package dev.multiprompt.companion.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.material3.minimumInteractiveComponentSize

@Composable
internal fun InboxOverflowMenu(actions: PaletteActions) {
    var open by remember { mutableStateOf(false) }
    val store = rememberCommandPaletteStore()
    Box {
        KitRoundButton(
            onClick = { open = true },
            icon = Icons.Default.MoreVert,
            description = "Session list actions",
            modifier = Modifier.minimumInteractiveComponentSize(),
        )
        if (open) {
            CommandPaletteSheet(
                commands = actions.withVoiceCall(LocalVoiceCallPalette.current).let { merged -> remember(merged) { globalPaletteCommands(merged) } },
                context = PaletteContext.INBOX,
                store = store,
                onDismiss = { open = false },
            )
        }
    }
}
