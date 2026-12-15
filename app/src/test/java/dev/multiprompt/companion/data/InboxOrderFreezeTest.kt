package dev.multiprompt.companion.data

import dev.multiprompt.companion.model.TmuxSession
import org.junit.Assert.*
import org.junit.Test

class InboxOrderFreezeTest {
    private fun session(name: String, activity: Long = 100, host: String = "host") =
        TmuxSession(host, name, 1, 0, activity)

    private val a = session("a")
    private val b = session("b")
    private val c = session("c")

    @Test
    fun emptyInitialFreezeAdoptsFirstLoadThenFreezesSubsequentUpdates() {
        val empty = InboxOrderFreeze.snapshot(emptyList())
        assertSame(empty, empty.includeNew(emptyList()))
        assertEquals(0, empty.display(emptyList()).pendingUpdatesCount)
        val initial = listOf(a, b, c)
        assertEquals(InboxOrderFreeze.Display(initial, 0), empty.display(initial))
        val frozen = empty.includeNew(initial)
        assertEquals(InboxOrderFreeze.Display(initial, 0), frozen.display(initial))

        val updated = c.copy(lastActivityEpochSeconds = 200, preview = "New reply")
        val latest = listOf(updated, a, b)
        val tracked = frozen.includeNew(latest)
        assertSame(frozen, tracked)
        assertEquals(InboxOrderFreeze.Display(listOf(a, b, updated), 1), tracked.display(latest))
        assertEquals(InboxOrderFreeze.Display(latest, 0), tracked.refresh(latest).display(latest))
    }

    @Test
    fun incomingReorderKeepsRowsStableAndCountsTheUpdatedSessionOnly() {
        val frozen = InboxOrderFreeze.snapshot(listOf(a, b, c))
        val updated = c.copy(lastActivityEpochSeconds = 200, preview = "New reply")
        val display = frozen.display(listOf(updated, a, b))
        assertEquals(listOf(a, b, updated), display.sessions)
        assertEquals(1, display.pendingUpdatesCount)
        assertEquals(1, frozen.display(listOf(updated, a, b)).pendingUpdatesCount)
    }

    @Test
    fun countsDistinctActivityAndOrderChangesWithoutCountingRemovals() {
        val frozen = InboxOrderFreeze.snapshot(listOf(a, b, c))
        assertEquals(0, frozen.display(listOf(a, c)).pendingUpdatesCount)
        assertEquals(2, frozen.display(listOf(b, a, c)).pendingUpdatesCount)
        assertEquals(2, frozen.display(listOf(a.copy(lastActivityEpochSeconds = 101), b.copy(lastActivityEpochSeconds = 102), c)).pendingUpdatesCount)
        assertEquals(0, frozen.display(listOf(a.copy(preview = "Same activity"), b, c)).pendingUpdatesCount)
    }

    @Test
    fun refreshAppliesLatestOrderAndClearsPendingUpdates() {
        val frozen = InboxOrderFreeze.snapshot(listOf(a, b, c))
        val latest = listOf(c.copy(lastActivityEpochSeconds = 200), a, b)
        assertEquals(listOf(a, b, latest.first()), frozen.display(latest).sessions)
        val refreshed = frozen.refresh(latest)
        assertEquals(latest, refreshed.display(latest).sessions)
        assertEquals(0, refreshed.display(latest).pendingUpdatesCount)
    }

    @Test
    fun newAndRemovedSessionsDoNotShuffleUntouchedRows() {
        val frozen = InboxOrderFreeze.snapshot(listOf(a, b, c))
        val d = session("d", 200)
        val latest = listOf(d, c, a)
        val tracked = frozen.includeNew(latest)
        assertEquals(listOf(a, c, d), tracked.display(latest).sessions)
        assertEquals(3, tracked.display(latest).pendingUpdatesCount)
        val newer = d.copy(lastActivityEpochSeconds = 300)
        assertEquals(listOf(a, c, newer), tracked.display(listOf(newer, a, c)).sessions)
        assertEquals(1, tracked.display(listOf(newer, a, c)).pendingUpdatesCount)
        assertSame(tracked, tracked.includeNew(listOf(newer, a, c)))
    }

    @Test
    fun millisecondUpdatesAndSameSessionNamesOnDifferentHostsStayDistinct() {
        val otherHost = session("a", host = "other")
        val frozen = InboxOrderFreeze.snapshot(listOf(a, otherHost))
        val updated = otherHost.copy(multibotUpdatedAtMs = 100_001)
        val display = frozen.display(listOf(updated, a))
        assertEquals(listOf(a, updated), display.sessions)
        assertEquals(1, display.pendingUpdatesCount)
    }

    @Test
    fun prependNewPutsArrivalsAtTheNewestEndInsteadOfTheTop() {
        val frozen = InboxOrderFreeze.snapshot(listOf(a, b, c))
        val d = session("d", 200)
        val latest = listOf(d, c, a)
        val tracked = frozen.includeNew(latest, prependNew = true)
        assertEquals(listOf(d, a, c), tracked.display(latest, prependNew = true).sessions)
        assertEquals(listOf(a, c, d), frozen.display(latest).sessions)
    }

    @Test
    fun multibotHumanInputCountsAsAnActivityChange() {
        val frozen = InboxOrderFreeze.snapshot(listOf(a, b))
        val updated = b.copy(multibotLastHumanInputMs = 200_000L)
        val display = frozen.display(listOf(a, updated))
        assertEquals(listOf(a, updated), display.sessions)
        assertEquals(1, display.pendingUpdatesCount)
    }
}
