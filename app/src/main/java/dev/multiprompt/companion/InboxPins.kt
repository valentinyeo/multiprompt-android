package dev.multiprompt.companion

import dev.multiprompt.companion.data.PinnedChats
import dev.multiprompt.companion.model.TmuxSession

internal fun AppUiState.pinsInAll(session: TmuxSession): Boolean = selectedWorkspaceId == null && session.isMultibot

internal fun AppUiState.isPinnedInSplit(session: TmuxSession): Boolean =
    PinnedChats.isPinned(if (pinsInAll(session)) allPinnedSessionKeys else pinnedSessionKeys, session)

internal fun AppUiState.splitPinnedKeys(): List<String> =
    if (selectedWorkspaceId == null) inboxPinnedKeys() else pinnedSessionKeys

internal fun AppUiState.inboxPinnedKeys(): List<String> {
    val multibotKeys = inboxSessions.filter { it.isMultibot }.mapTo(mutableSetOf()) { PinnedChats.key(it) }
    val tmuxPins = pinnedSessionKeys.filterNot { it in multibotKeys }
    return if (selectedWorkspaceId == null) (allPinnedSessionKeys + tmuxPins).distinct() else tmuxPins
}
