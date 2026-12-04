package dev.multiprompt.companion.data

import dev.multiprompt.companion.SessionBucket
import dev.multiprompt.companion.model.TmuxSession

object SessionBucketFilter {
    fun inBucket(
        session: TmuxSession,
        bucket: SessionBucket,
        archivedKeys: Set<String>,
        hibernatedKeys: Set<String> = emptySet(),
        dissolvedKeys: Set<String> = emptySet(),
        nowMs: Long = System.currentTimeMillis(),
        lifecycle: SessionLifecycle? = null,
    ): Boolean = bucketOf(session, archivedKeys, hibernatedKeys, dissolvedKeys, nowMs, lifecycle) == bucket

    fun bucketOf(
        session: TmuxSession,
        archivedKeys: Set<String>,
        hibernatedKeys: Set<String> = emptySet(),
        dissolvedKeys: Set<String> = emptySet(),
        nowMs: Long = System.currentTimeMillis(),
        lifecycle: SessionLifecycle? = null,
    ): SessionBucket {
        val key = SessionReadStore.key(session.hostId, session.name)
        val record = lifecycle ?: SessionLifecycle.NONE
        return when {
            key in dissolvedKeys || record.dissolved ||
                (session.multibotArchived && session.multibotArchiveKillProcess) -> SessionBucket.DISSOLVED
            record.isHibernating(nowMs) || key in hibernatedKeys || session.multibotArchived -> SessionBucket.ARCHIVE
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
        dissolvedKeys: Set<String> = emptySet(),
        nowMs: Long = System.currentTimeMillis(),
        lifecycle: (TmuxSession) -> SessionLifecycle? = { null },
    ): List<TmuxSession> = UnreadOnlyFilter.visible(sessions, unreadKeys, unreadOnly, searching)
        .filter { inBucket(it, bucket, archivedKeys, hibernatedKeys, dissolvedKeys, nowMs, lifecycle(it)) }
}
