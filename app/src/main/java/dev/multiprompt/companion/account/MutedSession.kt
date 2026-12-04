package dev.multiprompt.companion.account

import dev.multiprompt.companion.AppUiState
import dev.multiprompt.companion.data.SessionReadStore
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.TmuxSession

fun isMutedSession(
    session: TmuxSession,
    layout: AccountLayout?,
    mapping: Map<Int, HostProfile>,
    syncedMuted: Set<String> = emptySet(),
    syncedUnmuted: Set<String> = emptySet(),
): Boolean {
    val key = SessionReadStore.key(session.hostId, session.name)
    return when {
        key in syncedMuted -> true
        key in syncedUnmuted -> false
        else -> layout?.let { AccountHostMap.tabFor(session, it, mapping) }?.muted == true
    }
}

fun isMutedSession(session: TmuxSession, state: AppUiState): Boolean = isMutedSession(
    session,
    state.accountLayout,
    state.accountHosts,
    state.syncedMutedSessionKeys,
    state.syncedUnmutedSessionKeys,
)

fun isHiddenAsMuted(session: TmuxSession, state: AppUiState): Boolean =
    isHiddenAsMuted(session, state.accountLayout, state.accountHosts, state.selectedWorkspaceId, false,
        state.syncedMutedSessionKeys, state.syncedUnmutedSessionKeys)

fun isHiddenAsMuted(
    session: TmuxSession,
    layout: AccountLayout?,
    mapping: Map<Int, HostProfile>,
    selectedWorkspaceId: String?,
    searching: Boolean = false,
    syncedMuted: Set<String> = emptySet(),
    syncedUnmuted: Set<String> = emptySet(),
): Boolean = !searching && selectedWorkspaceId != FAVORITES_SPLIT_ID &&
    isMutedSession(session, layout, mapping, syncedMuted, syncedUnmuted)
