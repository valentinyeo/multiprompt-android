package dev.multiprompt.companion.data

import android.app.Application
import androidx.lifecycle.viewModelScope
import dev.multiprompt.companion.SessionBucket
import dev.multiprompt.companion.model.TmuxSession
import dev.multiprompt.companion.ui.SessionActivityFixture
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlinx.coroutines.cancel
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * MBRU-407, through the view model. Each menu action lands in its own bucket and writes
 * the lifecycle record the Desktop sync reads.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w390dp-h844dp-mdpi")
class SessionLifecycleActionsTest {
    private lateinit var f: SessionActivityFixture
    private lateinit var session: TmuxSession

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        for (store in listOf("hosts", "session_read_state", "session_cache")) {
            context.getSharedPreferences(store, android.content.Context.MODE_PRIVATE).edit().clear().commit()
        }
        f = SessionActivityFixture()
        session = f.state.value.sessions.first { it.name == f.session.name }
    }

    @After
    fun tearDown() {
        f.close()
    }

    private val key get() = SessionReadStore.key(session.hostId, session.name)

    private fun bucket(): SessionBucket {
        val current = f.state.value
        return SessionBucketFilter.bucketOf(
            session = current.sessions.single { it.name == session.name },
            archivedKeys = current.archivedSessionKeys,
            hibernatedKeys = current.syncedHibernatedSessionKeys,
            dissolvedKeys = current.sessionLifecycles.filterValues { it.dissolved }.keys,
            lifecycle = current.sessionLifecycles[key],
        )
    }

    @Test
    fun hibernatingIndefinitelyLandsInHibernatedAndNeverInDone() {
        f.model.hibernateSession(session, indefinitely = true, remindAtMs = null, note = "waiting on review", wakeOnReply = true)
        val record = f.state.value.sessionLifecycles.getValue(key)
        assertTrue(record.hibernatedIndefinitely)
        assertEquals("waiting on review", record.reminderNote)
        assertTrue(record.hibernateWakeOnReply)
        assertFalse(record.dissolved)
        assertEquals(SessionBucket.ARCHIVE, bucket())
        assertEquals(record.toJson(), f.app.sessionReadStore.lifecycleRecord(key))
    }

    @Test
    fun hibernatingUntilATimeLandsInHibernatedAndNeverInDone() {
        f.model.archiveSessionUntil(session, System.currentTimeMillis() / 1000 + 3_600)
        val record = f.state.value.sessionLifecycles.getValue(key)
        assertFalse(record.hibernatedIndefinitely)
        assertTrue(record.isHibernating(System.currentTimeMillis()))
        assertEquals(SessionBucket.ARCHIVE, bucket())
    }

    @Test
    fun untilIWakeItLandsInHibernated() {
        f.model.hibernateSessionIndefinitely(session, wakeOnReply = false, note = null)
        assertTrue(f.state.value.sessionLifecycles.getValue(key).hibernatedIndefinitely)
        assertEquals(SessionBucket.ARCHIVE, bucket())
    }

    @Test
    fun dissolvingWritesTheDissolvedRecordAndNeverAHibernation() {
        f.model.dissolveMultibotSession(session)
        val record = f.state.value.sessionLifecycles.getValue(key)
        assertTrue(record.dissolved)
        assertFalse(record.hibernatedIndefinitely)
        assertEquals(record.toJson(), f.app.sessionReadStore.lifecycleRecord(key))
        assertEquals(SessionBucket.DISSOLVED, bucket())
        assertFalse(SessionBucketFilter.inBucket(f.state.value.sessions.first { it.name == session.name }, SessionBucket.ARCHIVE, emptySet(), lifecycle = record))
    }

    @Test
    fun wakingAHibernatedChatReturnsItToTheInbox() {
        f.model.hibernateSession(session, indefinitely = true, remindAtMs = null, note = "why", wakeOnReply = true)
        assertEquals(SessionBucket.ARCHIVE, bucket())

        f.model.wakeSession(session)
        val record = f.state.value.sessionLifecycles.getValue(key)
        assertFalse(record.hibernatedIndefinitely)
        assertFalse(record.hibernateWakeOnReply)
        assertNull(record.reminderNote)
        assertTrue((record.wokeAtMs ?: 0L) > 0L)
        assertEquals(SessionBucket.OPEN, bucket())
    }

    @Test
    fun restoreClearsADissolvedRecordAndReturnsTheChatToTheInbox() {
        val dissolved = SessionLifecycle(dissolvedAtMs = System.currentTimeMillis())
        f.app.sessionReadStore.saveLifecycle(key, dissolved.toJson())
        f.state.value = f.state.value.copy(sessionLifecycles = f.state.value.sessionLifecycles + (key to dissolved))
        assertEquals(SessionBucket.DISSOLVED, bucket())

        f.model.restoreSession(f.state.value.sessions.single { it.name == session.name })
        assertNull(f.state.value.sessionLifecycles[key]?.dissolvedAtMs)
        assertEquals(SessionBucket.OPEN, bucket())
        assertNull(f.app.sessionReadStore.lifecycleRecord(key))
    }

    @Test
    fun theLifecycleRecordSurvivesARestart() {
        f.model.hibernateSession(session, indefinitely = true, remindAtMs = null, note = "still here", wakeOnReply = true)
        val restarted = dev.multiprompt.companion.MainViewModel(f.app)
        try {
            val record = restarted.state.value.sessionLifecycles.getValue(key)
            assertTrue(record.hibernatedIndefinitely)
            assertEquals("still here", record.reminderNote)
            assertTrue(record.hibernateWakeOnReply)
        } finally {
            restarted.closeReader()
            restarted.viewModelScope.cancel()
        }
    }
}
