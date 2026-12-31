package dev.multiprompt.companion.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

internal const val SMART_SECTIONS_LABEL = "Smart sections in All"
internal const val SMART_SECTIONS_DETAIL =
    "Split the All list into Unread, Active, Proactive, and Idle. Idle chats, untouched for 24 hours, start collapsed."

internal class PaletteSmartSections(
    val config: SmartSectionsConfig,
    val toggleAll: () -> Unit,
    val toggleSection: (SmartSection) -> Unit,
)

internal fun paletteSmartSections(
    context: Context,
    config: SmartSectionsConfig,
    onSetEnabled: (Boolean) -> Unit,
    onSetSectionShown: (SmartSection, Boolean) -> Unit,
) = PaletteSmartSections(
    config = config,
    toggleAll = {
        onSetEnabled(!config.enabled)
        announce(context, "$SMART_SECTIONS_LABEL is ${onOff(!config.enabled)}.")
    },
    toggleSection = { section ->
        val shown = !config.shows(section)
        onSetSectionShown(section, shown)
        announce(context, "Smart section ${section.label} is ${onOff(shown)}.")
    },
)

private fun onOff(on: Boolean): String = if (on) "on" else "off"

private fun announce(context: Context, message: String) {
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}

@Composable
internal fun SmartSectionsSetting(
    config: SmartSectionsConfig,
    onSetEnabled: (Boolean) -> Unit,
    onSetSectionShown: (SmartSection, Boolean) -> Unit,
) {
    SmartSectionToggle(SMART_SECTIONS_LABEL, config.enabled, onSetEnabled, detail = SMART_SECTIONS_DETAIL)
    SmartSectionToggle("Unread section", config.shows(SmartSection.UNREAD), { onSetSectionShown(SmartSection.UNREAD, it) }, Modifier.padding(start = Kit.ScreenEdge))
    SmartSectionToggle("Proactive section", config.shows(SmartSection.PROACTIVE), { onSetSectionShown(SmartSection.PROACTIVE, it) }, Modifier.padding(start = Kit.ScreenEdge))
    SmartSectionToggle("Idle (24h+) section", config.shows(SmartSection.IDLE), { onSetSectionShown(SmartSection.IDLE, it) }, Modifier.padding(start = Kit.ScreenEdge))
}

@Composable
private fun SmartSectionToggle(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    detail: String? = null,
) {
    Row(
        modifier.fillMaxWidth().heightIn(min = Kit.RowHeight).padding(horizontal = Kit.SideChange, vertical = Kit.ControlGap),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Kit.ScreenEdge),
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = Kit.Body, color = Kit.Text)
            if (detail != null) Text(detail, style = Kit.Hint, color = Kit.TextMuted)
        }
        KitToggle(checked, onCheckedChange, Modifier.semantics { contentDescription = label })
    }
}
