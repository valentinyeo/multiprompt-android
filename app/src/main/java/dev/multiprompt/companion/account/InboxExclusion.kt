package dev.multiprompt.companion.account

import dev.multiprompt.companion.AppUiState
import dev.multiprompt.companion.data.SessionReadStore
import dev.multiprompt.companion.model.TmuxSession

fun isInboxExcludedSession(session: TmuxSession, syncedInboxExcluded: Set<String> = emptySet()): Boolean =
    SessionReadStore.key(session.hostId, session.name) in syncedInboxExcluded

fun isInboxExcludedSession(session: TmuxSession, state: AppUiState): Boolean =
    isInboxExcludedSession(session, state.syncedInboxExcludedSessionKeys)

fun isHiddenFromInbox(
    session: TmuxSession,
    syncedInboxExcluded: Set<String> = emptySet(),
    searching: Boolean = false,
): Boolean = !searching && isInboxExcludedSession(session, syncedInboxExcluded)

fun isHiddenFromInbox(session: TmuxSession, state: AppUiState): Boolean =
    isHiddenFromInbox(session, state.syncedInboxExcludedSessionKeys)
