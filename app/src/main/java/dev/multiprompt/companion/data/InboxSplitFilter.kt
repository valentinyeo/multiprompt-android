package dev.multiprompt.companion.data

import dev.multiprompt.companion.SessionBucket
import dev.multiprompt.companion.account.FAVORITES_SPLIT_ID
import dev.multiprompt.companion.account.FREQUENT_SPLIT_ID
import dev.multiprompt.companion.account.PROACTIVE_WORKSPACE_ID
import dev.multiprompt.companion.model.TmuxSession
import dev.multiprompt.companion.model.activeProactive

object InboxSplitFilter {
    fun accepts(
        selectedWorkspaceId: String?,
        workspaceId: String?,
        searching: Boolean,
        favorite: Boolean,
        proactive: Boolean = false,
    ): Boolean = when (selectedWorkspaceId) {
        FAVORITES_SPLIT_ID -> searching || favorite
        FREQUENT_SPLIT_ID -> true
        PROACTIVE_WORKSPACE_ID -> searching || proactive
        else -> searching || selectedWorkspaceId == null || workspaceId == selectedWorkspaceId
    }

    fun activeSessionCount(
        sessions: List<TmuxSession>,
        splitId: String?,
        archivedKeys: Set<String>,
        sessionWorkspaceIds: Map<String, String>,
        isMuted: (TmuxSession) -> Boolean,
        hibernatedKeys: Set<String> = emptySet(),
        dissolvedKeys: Set<String> = emptySet(),
        lifecycle: (TmuxSession) -> SessionLifecycle? = { null },
        isExcluded: (TmuxSession) -> Boolean = { false },
    ): Int = sessions.count { session ->
        SessionBucketFilter.inBucket(
            session, SessionBucket.OPEN, archivedKeys, hibernatedKeys, dissolvedKeys,
            lifecycle = lifecycle(session),
        ) &&
            !isMuted(session) &&
            !isExcluded(session) &&
            accepts(
                selectedWorkspaceId = splitId,
                workspaceId = sessionWorkspaceIds[SessionReadStore.key(session.hostId, session.name)],
                searching = false,
                favorite = false,
                proactive = session.activeProactive() != null,
            )
    }
}
