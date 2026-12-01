package dev.multiprompt.companion.data

import android.app.Application
import android.content.Context
import dev.multiprompt.companion.model.TmuxSession
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class DeepWorkWakeTest {
    private lateinit var store: SessionReadStore
    private val done = TmuxSession(
        "host", "chat", 1, 0, 100, multibotSessionId = "chat", multibotAgent = "claude",
        multibotLastAssistantId = "reply-1", multibotLastAssistantMs = 100_000, replyAtEpochSeconds = 100,
    )

    @Before
    fun reset() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("session_read_state", Context.MODE_PRIVATE).edit().clear().commit()
        store = SessionReadStore(context)
    }

    @Test
    fun doneSnapshotsReplyAndActivityAndStampsReadBoundary() {
        store.markUnreadFrom(done, "old-message")
        store.archive(done)
        val boundary = store.readAt(done)
        assertEquals(store.archivedAt(done), boundary)
        assertNull(store.unreadMessageKey(done))
        assertFalse(store.isUnread(done))
        assertTrue(store.isArchived(done, needsAttention = true))
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("session_read_state", Context.MODE_PRIVATE)
        assertEquals(100L, prefs.getLong("archive_activity::host::chat", 0L))
        assertEquals("reply-1", prefs.getString("archive_assistant_id::host::chat", null))
        assertEquals(100_000L, prefs.getLong("archive_assistant_ms::host::chat", 0L))
        val reply = done.copy(multibotLastAssistantId = "reply-2")
        assertFalse(store.isArchived(reply, needsAttention = false))
        store.markUnread(reply, preserveReadBoundary = true)
        assertTrue(store.isUnread(reply))
        assertEquals(boundary, store.readAt(reply))
        store.markRead(reply)
        assertFalse(store.isUnread(reply))
    }

    @Test
    fun permissionAlwaysWakesEvenReadWorkingShellAndTimedSessions() {
        for (agent in listOf("claude", "shell")) {
            val session = done.copy(multibotAgent = agent, multibotWorking = true)
            store.archiveUntil(session, Long.MAX_VALUE)
            assertFalse(store.isUnread(session))
            assertFalse(store.isArchived(session.copy(multibotWaitingForPermission = true), needsAttention = false))
        }
    }

    @Test
    fun notifyAndBlockedWakeAndStayUnreadRegardlessOfReadBoundaryOrReminder() {
        for (origin in listOf("human", "background", "system", "cross_session")) {
            for (agent in listOf("claude", "shell")) {
                for (working in listOf(false, true)) {
                    for (alert in listOf(done.copy(multibotEscalation = "notify"), done.copy(multibotBlockedReason = "Sign in again"))) {
                        val session = alert.copy(multibotLastTurnOrigin = origin, multibotAgent = agent, multibotWorking = working)
                        store.archiveUntil(done, Long.MAX_VALUE)
                        val boundary = store.readAt(session)
                        assertFalse(store.isArchived(session, needsAttention = false))
                        assertTrue(SessionReadStore.waitingForReply(session))
                        assertTrue(store.isUnread(session))
                        assertEquals(boundary, store.readAt(session))
                        store.markRead(session)
                        assertTrue(store.isUnread(session))
                    }
                }
            }
        }
    }

    @Test
    fun silentSuppressesEvenBlockedAttentionNewRepliesAndAnExpiredReminderUnlessPermissionIsWaiting() {
        for (origin in listOf("human", "background", "system", "cross_session")) {
            store.archiveUntil(done, 1)
            val session = done.copy(
                multibotLastTurnOrigin = origin, multibotEscalation = "silent", multibotBlockedReason = "Quota reached",
                multibotNeedsAttention = true, multibotLastAssistantId = "new", replyAtEpochSeconds = Long.MAX_VALUE / 1000,
            )
            store.markUnread(session, preserveReadBoundary = true)
            assertTrue(store.isArchived(session, needsAttention = true))
            assertFalse(SessionReadStore.waitingForReply(session))
            assertFalse(store.isUnread(session))
            val permission = session.copy(multibotWaitingForPermission = true, multibotWorking = true)
            assertFalse(store.isArchived(permission, needsAttention = false))
            store.markRead(permission)
            assertTrue(SessionReadStore.waitingForReply(permission))
            assertTrue(store.isUnread(permission))
        }
    }

    @Test
    fun routineBackgroundSystemAndCrossSessionTurnsStayReadEvenWithANewReplyOrUnreadLatch() {
        for (origin in listOf("background", "system", "cross_session")) {
            for (reason in listOf(null, "", "   ")) {
                store.archive(done)
                val session = done.copy(
                    multibotLastTurnOrigin = origin, multibotBlockedReason = reason,
                    multibotLastAssistantId = "new", multibotLastAssistantMs = System.currentTimeMillis() + 10_000,
                    replyAtEpochSeconds = System.currentTimeMillis() / 1000 + 10, replyWaiting = true,
                )
                store.markUnread(session, preserveReadBoundary = true)
                assertTrue(store.isArchived(session, needsAttention = false))
                assertFalse(SessionReadStore.waitingForReply(session))
                assertFalse(store.isUnread(session))
                val attention = session.copy(multibotNeedsAttention = true)
                assertFalse(store.isArchived(attention, needsAttention = false))
                assertTrue(SessionReadStore.waitingForReply(attention))
                assertTrue(store.isUnread(attention))
            }
        }
    }

    @Test
    fun newCompletedReplyIdOrTimestampWakesWithoutAttention() {
        store.archive(done)
        assertFalse(store.isArchived(done.copy(multibotLastAssistantId = "reply-2"), needsAttention = false))
        store.archive(done)
        assertFalse(store.isArchived(done.copy(multibotLastAssistantMs = System.currentTimeMillis() + 1_000), needsAttention = false))
    }

    @Test
    fun attentionEscalationsWakeHumanSystemAndCrossSessionTurns() {
        for (origin in listOf("human", "cross_session", "system", "background")) {
            store.archive(done)
            assertFalse(store.isArchived(done.copy(multibotLastTurnOrigin = origin, multibotNeedsAttention = true), needsAttention = false))
        }
    }

    @Test
    fun shellMidTurnAndRoutineCrossSessionStayQuiet() {
        val changed = done.copy(multibotLastAssistantId = "reply-2", multibotLastAssistantMs = System.currentTimeMillis() + 1_000)
        for (session in listOf(
            changed.copy(multibotAgent = "shell", multibotNeedsAttention = true),
            changed.copy(multibotWorking = true, multibotNeedsAttention = true),
            changed.copy(multibotLastTurnOrigin = "cross_session"),
        )) {
            store.archive(done)
            assertTrue(store.isArchived(session, needsAttention = true))
        }
    }

    @Test
    fun reminderDefersRepliesAndAttentionUntilDeadline() {
        store.archiveUntil(done, Long.MAX_VALUE)
        assertTrue(store.isArchived(done.copy(multibotLastAssistantId = "reply-2", multibotNeedsAttention = true), needsAttention = true))
        assertTrue(SessionReadStore.shouldRemainArchived(100, 100, 500, 499, needsAttention = true, lastAssistantId = "new"))
        assertFalse(SessionReadStore.shouldRemainArchived(100, 100, 500, 500, needsAttention = false, working = true, agent = "shell"))
        assertFalse(SessionReadStore.shouldRemainArchived(100, 100, 500, 499, needsAttention = false, waitingForPermission = true))
    }

    @Test
    fun oldArchivePreferencesAndRepeatedReplyTimestampsStayCompatible() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("session_read_state", Context.MODE_PRIVATE).edit()
            .putLong("archive::host::chat", 100).commit()
        assertTrue(store.isArchived(done.copy(multibotLastAssistantId = null), needsAttention = false))
        assertFalse(store.isArchived(done.copy(multibotLastAssistantId = null, multibotLastAssistantMs = 100_001), needsAttention = false))
        assertTrue(SessionReadStore.shouldRemainArchived(
            200, 100, null, 201, needsAttention = false, lastAssistantId = "same", archivedAssistantId = "same",
            lastAssistantMs = 200_000, archivedAssistantMs = 200_000,
        ))
    }
}
