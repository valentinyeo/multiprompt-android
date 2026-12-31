package dev.multiprompt.companion.data

import android.app.Application
import dev.multiprompt.companion.model.TmuxSession
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PinnedChatStoreTest {
    private val context = RuntimeEnvironment.getApplication()
    private val alpha = TmuxSession("host-1", "alpha", 1, 0, 100)
    private val beta = TmuxSession("host-1", "beta", 1, 0, 200)
    private val gamma = TmuxSession("host-2", "gamma", 1, 0, 300)

    @Test
    fun pinsSurviveStoreRecreationInPinOrder() {
        val store = PinnedChatStore(context)
        store.pin(gamma)
        store.pin(alpha)

        val reopened = PinnedChatStore(context)
        val loaded = reopened.load()
        assertEquals(listOf(PinnedChats.key(gamma), PinnedChats.key(alpha)), loaded)
        assertEquals(
            listOf("gamma", "alpha", "beta"),
            PinnedChats.order(listOf(alpha, beta, gamma), loaded).map { it.name },
        )
    }

    @Test
    fun unpinAndRemoveHostPersistAcrossRecreation() {
        val store = PinnedChatStore(context)
        store.pin(alpha)
        store.pin(beta)
        store.pin(gamma)

        store.unpin(alpha)
        assertEquals(listOf(PinnedChats.key(beta), PinnedChats.key(gamma)), PinnedChatStore(context).load())

        store.removeHost("host-1")
        assertEquals(listOf(PinnedChats.key(gamma)), PinnedChatStore(context).load())
    }

    @Test
    fun pruneDropsPinsForSessionsMissingFromTheHostRefresh() {
        val store = PinnedChatStore(context)
        store.pin(alpha)
        store.pin(beta)
        store.pin(gamma)

        val pruned = store.prune(mapOf("host-1" to listOf("beta"), "host-2" to listOf("gamma")))

        assertEquals(listOf(PinnedChats.key(beta), PinnedChats.key(gamma)), pruned)
        assertEquals(pruned, PinnedChatStore(context).load())
    }

    @Test
    fun allPinsAppendInOrderAndNeverTouchWorkspacePins() {
        val store = PinnedChatStore(context)
        store.pin(beta)
        store.pinInAll(gamma)
        store.pinInAll(alpha)
        store.pinInAll(gamma)

        val reopened = PinnedChatStore(context)
        assertEquals(listOf(PinnedChats.key(gamma), PinnedChats.key(alpha)), reopened.loadAll())
        assertEquals(listOf(PinnedChats.key(beta)), reopened.load())

        reopened.applySynced(mapOf(PinnedChats.key(beta) to false, PinnedChats.key(gamma) to false))
        assertEquals(emptyList<String>(), reopened.load())
        assertEquals(listOf(PinnedChats.key(gamma), PinnedChats.key(alpha)), reopened.loadAll())

        reopened.pin(alpha)
        assertEquals(listOf(PinnedChats.key(gamma)), reopened.unpinInAll(alpha))
        assertEquals(listOf(PinnedChats.key(alpha)), PinnedChatStore(context).load())
    }

    @Test
    fun allPinsFollowRenamesPrunesAndRemovedHosts() {
        val store = PinnedChatStore(context)
        val renamed = alpha.copy(name = "renamed")
        listOf(alpha, beta, gamma).forEach { store.pinInAll(it) }

        assertEquals(emptyList<String>(), store.migrateSession(alpha, renamed))
        assertEquals(listOf(renamed, beta, gamma).map { PinnedChats.key(it) }, PinnedChatStore(context).loadAll())

        assertEquals(emptyList<String>(), store.prune(mapOf("host-1" to listOf("renamed"))))
        assertEquals(listOf(renamed, gamma).map { PinnedChats.key(it) }, PinnedChatStore(context).loadAll())

        assertEquals(emptyList<String>(), store.removeHost("host-1"))
        assertEquals(listOf(PinnedChats.key(gamma)), PinnedChatStore(context).loadAll())
    }
}
