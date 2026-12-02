package dev.multiprompt.companion.data

import android.app.Application
import dev.multiprompt.companion.model.TmuxSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SessionReadSyncStoreTest {

    private val session = TmuxSession(
        hostId = "sync-host",
        name = "work",
        windows = 1,
        attachedClients = 0,
        lastActivityEpochSeconds = 1_000,
    )

    private fun store() = SessionReadStore(RuntimeEnvironment.getApplication())

    @Test
    fun manualUnreadIsRememberedUntilTheChatIsRead() {
        val store = store()
        assertEquals(StoredReadState(), store.storedReadState(session))
        store.markUnread(session)
        assertTrue(store.storedReadState(session).manualUnread)
        store.markRead(session)
        assertFalse(store.storedReadState(session).manualUnread)
        store.markUnread(session, preserveReadBoundary = true)
        assertFalse(store.storedReadState(session).manualUnread)
    }

    @Test
    fun syncedPlanWritesReadAndWaitingStateThatTheInboxReads() {
        val store = store()
        store.applyReadStatePlan(
            session,
            ReadStatePlan(readAtSeconds = 2_000, manualUnread = true, archive = StoredWaiting(2_000_500L, 999L, "m1")),
        )
        val stored = store.storedReadState(session)
        assertEquals(2_000L, stored.readAtSeconds)
        assertTrue(stored.manualUnread)
        assertEquals(StoredWaiting(2_000_500L, 999L, "m1"), stored.waiting)
        assertEquals(2_000L, store.archivedAt(session))
        assertTrue(store.isUnread(session))

        store.applyReadStatePlan(session, ReadStatePlan(manualUnread = false, restore = true))
        val cleared = store.storedReadState(session)
        assertFalse(cleared.manualUnread)
        assertNull(cleared.waiting)
        assertNull(store.archivedAt(session))
        assertFalse(store.isUnread(session))
    }

    @Test
    fun restoringAWaitingChatRecordsWhenItLeftWaiting() {
        val store = store()
        store.restore(session)
        assertNull(store.storedReadState(session).waitingLeftAtMs)
        store.archive(session)
        assertEquals(false, store.storedReadState(session).waiting?.snoozed)
        val before = System.currentTimeMillis()
        store.restore(session)
        val stored = store.storedReadState(session)
        assertNull(stored.waiting)
        assertTrue(stored.waitingLeftAtMs!! >= before)
    }
}
