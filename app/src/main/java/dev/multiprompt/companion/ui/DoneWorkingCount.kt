package dev.multiprompt.companion.ui

import dev.multiprompt.companion.data.SessionBucket
import dev.multiprompt.companion.data.SessionBucketFilter
import dev.multiprompt.companion.model.TmuxSession

internal fun isWorkingOrHasSubworkers(session: TmuxSession): Boolean =
    session.multibotWorking || session.multibotSubworkers.isNotEmpty()

internal fun doneWorkingTitle(count: Int): String =
    if (count > 0) "Done · $count working" else "Done"

internal object DoneWorkingCount {
    fun count(
        sessions: List<TmuxSession>,
        inDoneBucket: (TmuxSession) -> Boolean,
    ): Int = sessions.count { isWorkingOrHasSubworkers(it) && inDoneBucket(it) }

    fun inDoneBucket(
        archivedKeys: Set<String>,
        hibernatedKeys: Set<String> = emptySet(),
        dissolvedKeys: Set<String> = emptySet(),
    ): (TmuxSession) -> Boolean = { session ->
        SessionBucketFilter.inBucket(session, SessionBucket.WAITING, archivedKeys, hibernatedKeys, dissolvedKeys)
    }
}
