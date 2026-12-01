package dev.multiprompt.companion.data

import dev.multiprompt.companion.SessionBucket
import dev.multiprompt.companion.model.TmuxSession

object SessionBucketFilter {
    fun inBucket(session: TmuxSession, bucket: SessionBucket, archivedKeys: Set<String>): Boolean {
        val waiting = SessionReadStore.key(session.hostId, session.name) in archivedKeys
        return when (bucket) {
            SessionBucket.OPEN -> !session.multibotArchived && !waiting
            SessionBucket.WAITING -> !session.multibotArchived && waiting
            SessionBucket.ARCHIVE -> session.multibotArchived
            SessionBucket.DISSOLVED -> false
        }
    }

    fun visible(
        sessions: List<TmuxSession>,
        bucket: SessionBucket,
        archivedKeys: Set<String>,
        unreadKeys: Set<String>,
        unreadOnly: Boolean,
        searching: Boolean = false,
    ): List<TmuxSession> = UnreadOnlyFilter.visible(sessions, unreadKeys, unreadOnly, searching)
        .filter { inBucket(it, bucket, archivedKeys) }
}
