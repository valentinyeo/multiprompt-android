package dev.multiprompt.companion.ui

import android.content.Context
import android.widget.Toast
import dev.multiprompt.companion.AppUiState

internal const val SIDEBAR_GROUPS_LABEL = "Show sidebar groups"
internal const val SIDEBAR_GROUPS_DETAIL =
    "Turn off to show every workspace as a single flat list without group headers. Saved groups return if you turn this back on."
internal const val SIDEBAR_GROUPS_OFF = "Sidebar groups are turned off in Settings."
internal const val ALL_SPLIT_OFF = "The All split is turned off in Settings."

internal fun announceSidebarGroups(context: Context, shown: Boolean) {
    Toast.makeText(context, "$SIDEBAR_GROUPS_LABEL is ${if (shown) "on" else "off"}.", Toast.LENGTH_SHORT).show()
}

internal fun announceSidebarGroupsOff(context: Context) {
    Toast.makeText(context, SIDEBAR_GROUPS_OFF, Toast.LENGTH_SHORT).show()
}

internal fun switchToAllWorkspace(context: Context, state: AppUiState, select: (String?) -> Unit) {
    if (null in state.visibleWorkspaceSplitIds) select(null)
    else Toast.makeText(context, ALL_SPLIT_OFF, Toast.LENGTH_SHORT).show()
}
