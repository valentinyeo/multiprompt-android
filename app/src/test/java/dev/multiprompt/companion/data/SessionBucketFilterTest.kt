package dev.multiprompt.companion.data

import dev.multiprompt.companion.SessionBucket
import dev.multiprompt.companion.model.TmuxSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionBucketFilterTest {
    private fun session(name: String, multibot: Boolean = false, archived: Boolean = false) = TmuxSession(
        hostId = "host",
        name = name,
        windows = 1,
        attachedClients = 0,
        lastActivityEpochSeconds = 10,
        multibotSessionId = if (multibot) name else "",
        multibotArchived = archived,
    )

    private fun key(session: TmuxSession) = SessionReadStore.key(session.hostId, session.name)

    @Test
    fun multibotArchivedSessionNeverSitsInOpenOrWaiting() {
        val hibernated = session("hibernated", multibot = true, archived = true)
        assertFalse(SessionBucketFilter.inBucket(hibernated, SessionBucket.OPEN, emptySet()))
        assertFalse(SessionBucketFilter.inBucket(hibernated, SessionBucket.WAITING, setOf(key(hibernated))))
        assertTrue(SessionBucketFilter.inBucket(hibernated, SessionBucket.ARCHIVE, setOf(key(hibernated))))
    }

    @Test
    fun archivedSessionKeysSplitOpenFromWaiting() {
        val open = session("open")
        val done = session("done")
        val archivedKeys = setOf(key(done))
        assertTrue(SessionBucketFilter.inBucket(open, SessionBucket.OPEN, archivedKeys))
        assertFalse(SessionBucketFilter.inBucket(open, SessionBucket.WAITING, archivedKeys))
        assertTrue(SessionBucketFilter.inBucket(done, SessionBucket.WAITING, archivedKeys))
        assertFalse(SessionBucketFilter.inBucket(done, SessionBucket.OPEN, archivedKeys))
    }

    @Test
    fun chatHibernatedOnDesktopSitsOnlyInHibernated() {
        val desktop = session("desktop", multibot = true)
        val hibernatedKeys = setOf(key(desktop))
        assertFalse(SessionBucketFilter.inBucket(desktop, SessionBucket.OPEN, emptySet(), hibernatedKeys))
        assertFalse(SessionBucketFilter.inBucket(desktop, SessionBucket.WAITING, setOf(key(desktop)), hibernatedKeys))
        assertTrue(SessionBucketFilter.inBucket(desktop, SessionBucket.ARCHIVE, emptySet(), hibernatedKeys))
        assertEquals(SessionBucket.ARCHIVE, SessionBucketFilter.bucketOf(desktop, setOf(key(desktop)), hibernatedKeys))
        assertEquals(SessionBucket.WAITING, SessionBucketFilter.bucketOf(desktop, setOf(key(desktop))))
        assertTrue(SessionBucketFilter.inBucket(desktop, SessionBucket.OPEN, emptySet()))
    }

    @Test
    fun hibernatedKeysMoveAChatFromTheInboxListToTheHibernatedList() {
        val open = session("open")
        val desktop = session("desktop", multibot = true)
        val all = listOf(open, desktop)
        val hibernatedKeys = setOf(key(desktop))
        assertEquals(
            listOf(open),
            SessionBucketFilter.visible(all, SessionBucket.OPEN, emptySet(), emptySet(), false, hibernatedKeys = hibernatedKeys),
        )
        assertEquals(
            listOf(desktop),
            SessionBucketFilter.visible(all, SessionBucket.ARCHIVE, emptySet(), emptySet(), false, hibernatedKeys = hibernatedKeys),
        )
    }

    @Test
    fun dissolvedBucketHoldsNoLiveSession() {
        val open = session("open")
        assertFalse(SessionBucketFilter.inBucket(open, SessionBucket.DISSOLVED, emptySet()))
    }

    @Test
    fun unreadOnlyKeepsOnlyUnreadSessionsInTheRequestedBucket() {
        val unread = session("unread")
        val read = session("read")
        val hibernated = session("hibernated", multibot = true, archived = true)
        val all = listOf(unread, read, hibernated)
        val unreadKeys = setOf(key(unread), key(hibernated))
        assertEquals(listOf(unread), SessionBucketFilter.visible(all, SessionBucket.OPEN, emptySet(), unreadKeys, true))
        assertEquals(listOf(unread, read), SessionBucketFilter.visible(all, SessionBucket.OPEN, emptySet(), unreadKeys, false))
        assertEquals(
            listOf(hibernated),
            SessionBucketFilter.visible(all, SessionBucket.ARCHIVE, emptySet(), unreadKeys, true),
        )
    }

    @Test
    fun searchingIgnoresTheUnreadOnlyFilter() {
        val read = session("read")
        assertEquals(
            listOf(read),
            SessionBucketFilter.visible(listOf(read), SessionBucket.OPEN, emptySet(), emptySet(), true, searching = true),
        )
    }
}
