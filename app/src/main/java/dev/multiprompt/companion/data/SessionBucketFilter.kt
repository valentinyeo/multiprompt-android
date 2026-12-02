package dev.multiprompt.companion.data

import dev.multiprompt.companion.SessionBucket
import dev.multiprompt.companion.model.TmuxSession

object SessionBucketFilter {
    fun inBucket(
        session: TmuxSession,
        bucket: SessionBucket,
        archivedKeys: Set<String>,
        hibernatedKeys: Set<String> = emptySet(),
    ): Boolean {
        val key = SessionReadStore.key(session.hostId, session.name)
        val hibernated = session.multibotArchived || key in hibernatedKeys
        val waiting = key in archivedKeys
        return when (bucket) {
            SessionBucket.OPEN -> !hibernated && !waiting
            SessionBucket.WAITING -> !hibernated && waiting
            SessionBucket.ARCHIVE -> hibernated
            SessionBucket.DISSOLVED -> false
        }
    }

    fun bucketOf(session: TmuxSession, archivedKeys: Set<String>, hibernatedKeys: Set<String> = emptySet()): SessionBucket {
        val key = SessionReadStore.key(session.hostId, session.name)
        return when {
            session.multibotArchived || key in hibernatedKeys -> SessionBucket.ARCHIVE
            key in archivedKeys -> SessionBucket.WAITING
            else -> SessionBucket.OPEN
        }
    }

    fun visible(
        sessions: List<TmuxSession>,
        bucket: SessionBucket,
        archivedKeys: Set<String>,
        unreadKeys: Set<String>,
        unreadOnly: Boolean,
        searching: Boolean = false,
        hibernatedKeys: Set<String> = emptySet(),
    ): List<TmuxSession> = UnreadOnlyFilter.visible(sessions, unreadKeys, unreadOnly, searching)
        .filter { inBucket(it, bucket, archivedKeys, hibernatedKeys) }
}
