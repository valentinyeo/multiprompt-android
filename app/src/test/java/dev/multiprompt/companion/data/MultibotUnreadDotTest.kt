package dev.multiprompt.companion.data

import android.app.Application
import android.content.Context
import dev.multiprompt.companion.model.TmuxSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class MultibotUnreadDotTest {
    private lateinit var store: SessionReadStore
    private val now = System.currentTimeMillis()

    @Before
    fun reset() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("session_read_state", Context.MODE_PRIVATE).edit().clear().commit()
        store = SessionReadStore(context)
    }

    private fun chat(
        name: String = "product-lead",
        assistantId: String = "a1",
        assistantMs: Long = now - 120_000,
        humanInputMs: Long? = null,
        updatedAtMs: Long = assistantMs,
        origin: String = "human",
        working: Boolean = false,
        needsAttention: Boolean = false,
    ) = TmuxSession(
        hostId = "host",
        name = name,
        windows = 1,
        attachedClients = 0,
        lastActivityEpochSeconds = updatedAtMs / 1000,
        outputActivityEpochSeconds = assistantMs / 1000,
        replyAtEpochSeconds = assistantMs / 1000,
        multibotSessionId = name,
        multibotAgent = "claude",
        multibotWorking = working,
        multibotNeedsAttention = needsAttention,
        multibotUpdatedAtMs = updatedAtMs,
        multibotLastAssistantId = assistantId,
        multibotLastAssistantMs = assistantMs,
        multibotLastHumanInputMs = humanInputMs,
        multibotLastTurnOrigin = origin,
    )

    @Test
    fun humanReplyFollowedByBackgroundTurnStaysUnreadAndClearsAfterRead() {
        val base = chat(humanInputMs = now - 240_000, assistantMs = now - 180_000)
        store.markRead(base)
        val afterReply = chat(
            assistantId = "a2",
            assistantMs = now + 120_000,
            humanInputMs = now + 60_000,
            updatedAtMs = now + 180_000,
            origin = "background",
            working = true,
        )
        assertTrue(store.isUnread(afterReply))

        store.markRead(afterReply)
        assertFalse(store.isUnread(afterReply))

        val laterBackground = afterReply.copy(
            multibotLastAssistantId = "a3",
            multibotLastAssistantMs = now + 240_000,
            multibotUpdatedAtMs = now + 300_000,
            multibotLastTurnOrigin = "background",
        )
        assertFalse(store.isUnread(laterBackground))
    }

    @Test
    fun lastAssistantIdChangeLightsTheDotEvenWithAnOlderTimestamp() {
        val base = chat(assistantId = "a1", assistantMs = now - 180_000)
        store.markRead(base)
        val newerId = chat(assistantId = "a2", assistantMs = now - 500_000, updatedAtMs = now - 500_000)
        assertTrue(store.isUnread(newerId))
        store.markRead(newerId)
        assertFalse(store.isUnread(newerId))
    }

    @Test
    fun manualUnreadStaysUnreadOnQuietBackgroundTurnsUntilCleared() {
        val base = chat(assistantId = "a1", assistantMs = now - 180_000)
        store.markRead(base)
        val manual = base.copy(multibotLastTurnOrigin = "background", multibotWorking = true)
        store.markUnread(manual)
        assertTrue(store.isUnread(manual))

        val stored = store.storedReadState(manual)
        store.applyReadStatePlan(
            manual,
            ReadStatePlan(
                manualUnread = false,
                readAtSeconds = stored.readAtSeconds,
                readAtMs = stored.readAtMs,
                lastReadAssistantId = stored.lastReadAssistantId,
            ),
        )
        assertFalse(store.isUnread(manual))
    }

    @Test
    fun freshBackgroundSessionStaysReadAndShellNeedsManualUnread() {
        val fresh = chat(origin = "background", working = false)
        assertFalse(store.isUnread(fresh))
        assertFalse(store.isUnread(fresh.copy(multibotLastTurnOrigin = "human")))

        val shell = fresh.copy(multibotAgent = "shell", multibotLastTurnOrigin = "human", multibotNeedsAttention = true)
        assertFalse(store.isUnread(shell))
        store.markUnread(shell)
        assertTrue(store.isUnread(shell))
    }

    @Test
    fun firstHostListSeedsOnlyFinishedChatsAndNeverSeedsAgainAfterRestart() {
        val old = chat(name = "old", needsAttention = true)
        val working = chat(name = "working", working = true, needsAttention = true)
        val blocked = chat(name = "blocked", needsAttention = true).copy(multibotBlockedReason = "Sign in again")
        val permission = chat(name = "permission", needsAttention = true).copy(multibotWaitingForPermission = true)
        val visited = chat(name = "visited", needsAttention = true)
        store.markRead(visited)
        val replied = visited.copy(multibotLastAssistantId = "a2")

        store.seedHostHistoryRead("host", emptyList())
        assertTrue(store.isUnread(old))
        store.seedHostHistoryRead("host", listOf(old, working, blocked, permission, replied))

        assertFalse(store.isUnread(old))
        val seeded = store.storedReadState(old)
        assertTrue(seeded.seededOnly)
        assertFalse(seeded.manualUnread)
        assertEquals("a1", seeded.lastReadAssistantId)
        assertEquals(now - 120_000, seeded.readAtMs)
        for (skipped in listOf(working, blocked, permission)) {
            assertTrue(store.isUnread(skipped))
            assertEquals(StoredReadState(), store.storedReadState(skipped))
        }
        assertTrue(store.isUnread(replied))
        assertTrue(store.isUnread(old.copy(multibotLastAssistantId = "a2")))

        val later = chat(name = "later", needsAttention = true)
        store.seedHostHistoryRead("host", listOf(old, later))
        assertTrue(store.isUnread(later))
        val relaunched = SessionReadStore(RuntimeEnvironment.getApplication())
        relaunched.seedHostHistoryRead("host", listOf(old, later))
        assertFalse(relaunched.isUnread(old))
        assertTrue(relaunched.isUnread(later))

        relaunched.removeHost("host")
        relaunched.seedHostHistoryRead("host", listOf(later))
        assertFalse(relaunched.isUnread(later))
    }

    @Test
    fun realReadStateReplacesTheSeed() {
        val old = chat(name = "old", needsAttention = true)
        val writes = listOf<() -> Unit>(
            { store.markRead(old) },
            { store.markUnread(old) },
            { store.archiveUntil(old, null) },
            { store.applyReadStatePlan(old, ReadStatePlan(readAtSeconds = 1_000, lastReadAssistantId = "a0")) },
        )
        for (write in writes) {
            reset()
            store.seedHostHistoryRead("host", listOf(old))
            assertTrue(store.storedReadState(old).seededOnly)
            write()
            assertFalse(store.storedReadState(old).seededOnly)
        }
        assertTrue(store.isUnread(old))
    }
}
