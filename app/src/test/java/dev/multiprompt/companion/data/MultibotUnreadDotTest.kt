package dev.multiprompt.companion.data

import android.app.Application
import android.content.Context
import dev.multiprompt.companion.model.TmuxSession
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
}
