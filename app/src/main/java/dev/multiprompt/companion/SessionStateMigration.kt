package dev.multiprompt.companion

import dev.multiprompt.companion.data.SessionReadStore
import dev.multiprompt.companion.model.TmuxSession

internal fun AppUiState.migrateSession(previous: TmuxSession, updated: TmuxSession): AppUiState {
    if (previous.hostId != updated.hostId) return this
    val from = SessionReadStore.key(previous.hostId, previous.name)
    val to = SessionReadStore.key(updated.hostId, updated.name)
    val sameKey = from == to
    val hasPrevious = sessions.any { it.hostId == previous.hostId && it.name == previous.name }
    return copy(
        sessions = (sessions.filterNot {
            !sameKey && hasPrevious && it.hostId == updated.hostId && it.name == updated.name
        }.map { item ->
            if (item.hostId == previous.hostId && (item.name == previous.name || item.name == updated.name)) updated else item
        } + updated).distinctBy { SessionReadStore.key(it.hostId, it.name) },
        readerSession = readerSession?.takeIf {
            it.hostId == previous.hostId && it.name == previous.name
        }?.let { updated } ?: readerSession,
        userSelectedSessionKey = if (sameKey) userSelectedSessionKey else renameSessionKey(userSelectedSessionKey, from, to),
        pinnedSmartSection = pinnedSmartSection?.let { (key, section) -> Pair(if (key == from) to else key, section) },
        unreadSessionKeys = unreadSessionKeys.map { if (it == from) to else it }.toSet(),
        unreadCounts = renameSessionKeys(unreadCounts, from, to),
        repliedSessionKeys = repliedSessionKeys.map { if (it == from) to else it }.toSet(),
        archivedSessionKeys = archivedSessionKeys.map { if (it == from) to else it }.toSet(),
        syncedHibernatedSessionKeys = syncedHibernatedSessionKeys.map { if (it == from) to else it }.toSet(),
        pinnedSessionKeys = pinnedSessionKeys.map { if (it == from) to else it }.distinct(),
        allPinnedSessionKeys = allPinnedSessionKeys.map { if (it == from) to else it }.distinct(),
        sessionWorkspaceIds = renameSessionKeys(sessionWorkspaceIds, from, to),
        syncedSessionWorkspaces = renameSessionKeys(syncedSessionWorkspaces, from, to),
        exportedSessionWorkspaces = renameSessionKeys(exportedSessionWorkspaces, from, to),
        sessionInteractionEpochSeconds = renameSessionKeys(sessionInteractionEpochSeconds, from, to),
        waitingIdleObservations = renameSessionKeys(waitingIdleObservations, from, to),
        readerSwipeOrder = readerSwipeOrder.map { if (it == from) to else it }.distinct(),
    )
}

private fun renameSessionKey(key: String?, from: String, to: String): String? =
    key?.takeIf { it.isNotEmpty() }?.let { if (it == from) to else it }

private fun <T> renameSessionKeys(map: Map<String, T>, from: String, to: String): Map<String, T> =
    map.entries.associate { (key, value) -> if (key == from) to to value else key to value }
