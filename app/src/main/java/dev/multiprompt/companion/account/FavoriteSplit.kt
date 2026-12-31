package dev.multiprompt.companion.account

import dev.multiprompt.companion.AppUiState
import dev.multiprompt.companion.data.SessionReadStore
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.TmuxSession

const val FAVORITES_SPLIT_ID = "\u0000favorites"

fun isFavoriteSession(
    session: TmuxSession,
    layout: AccountLayout?,
    mapping: Map<Int, HostProfile>,
    syncedFavorites: Set<String> = emptySet(),
    syncedUnfavorited: Set<String> = emptySet(),
): Boolean {
    val key = SessionReadStore.key(session.hostId, session.name)
    return when {
        key in syncedFavorites -> true
        key in syncedUnfavorited -> false
        else -> layout?.let { AccountHostMap.tabFor(session, it, mapping) }?.favorite == true
    }
}

fun isFavoriteSession(session: TmuxSession, state: AppUiState): Boolean = isFavoriteSession(
    session,
    state.accountLayout,
    state.accountHosts,
    state.syncedFavoriteSessionKeys,
    state.syncedUnfavoritedSessionKeys,
)

fun inboxSplitIds(
    workspaceSplitIds: List<String?>,
    allOnRight: Boolean,
    frequent: Boolean = true,
    favorites: Boolean = true,
    all: Boolean = true,
    frequentFirst: Boolean = false,
    proactive: Boolean = true,
): List<String?> = buildList {
    if (frequent && frequentFirst) add(FREQUENT_SPLIT_ID)
    (if (allOnRight) workspaceSplitIds.asReversed() else workspaceSplitIds).forEach {
        if (it == null) {
            val builtIns = buildList {
                if (all) add(null)
                if (favorites) add(FAVORITES_SPLIT_ID)
                if (frequent && !frequentFirst) add(FREQUENT_SPLIT_ID)
                if (proactive) add(PROACTIVE_WORKSPACE_ID)
            }
            addAll(if (allOnRight) builtIns.asReversed() else builtIns)
        } else add(it)
    }
    if (isEmpty()) add(null)
}
