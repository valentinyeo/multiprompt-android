package dev.multiprompt.companion.account

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MultibotSyncMergeTest {

    private fun entity(id: String, clock: Long, value: JSONObject? = JSONObject().put("name", id), deleted: Long? = null) =
        SyncEntity(id, clock, deleted, value)

    @Test
    fun greaterClockWinsInBothDirections() {
        val left = SyncSnapshot(hosts = mapOf("a" to entity("a", 10)))
        val right = SyncSnapshot(hosts = mapOf("a" to entity("a", 20, JSONObject().put("name", "right"))))
        assertEquals(20L, MultibotSyncMerge.merge(left, right).hosts.getValue("a").updatedAtMs)
        assertEquals(20L, MultibotSyncMerge.merge(right, left).hosts.getValue("a").updatedAtMs)
        assertEquals("right", MultibotSyncMerge.merge(right, left).hosts.getValue("a").liveObject()!!.getString("name"))
    }

    @Test
    fun tombstoneWinsAtEqualClock() {
        val live = SyncSnapshot(groups = mapOf("g" to entity("g", 10)))
        val dead = SyncSnapshot(groups = mapOf("g" to entity("g", 10, null, deleted = 10)))
        assertTrue(MultibotSyncMerge.merge(live, dead).groups.getValue("g").deleted)
        assertTrue(MultibotSyncMerge.merge(dead, live).groups.getValue("g").deleted)
        assertEquals(10L, MultibotSyncMerge.merge(dead, live).groups.getValue("g").effectiveClock)
    }

    @Test
    fun greaterTieBreakBytesWinAtEqualClock() {
        val low = SyncSnapshot(sessionMeta = mapOf("s" to entity("s", 5, JSONObject().put("muted", false))))
        val high = SyncSnapshot(sessionMeta = mapOf("s" to entity("s", 5, JSONObject().put("muted", true))))
        assertEquals(true, MultibotSyncMerge.merge(high, low).sessionMeta.getValue("s").liveObject()!!.getBoolean("muted"))
        assertEquals(true, MultibotSyncMerge.merge(low, high).sessionMeta.getValue("s").liveObject()!!.getBoolean("muted"))
    }

    @Test
    fun missingKeysAreNotDeletions() {
        val left = SyncSnapshot(hosts = mapOf("a" to entity("a", 1), "b" to entity("b", 1)))
        val right = SyncSnapshot(hosts = mapOf("a" to entity("a", 2, JSONObject().put("name", "x"))))
        val merged = MultibotSyncMerge.merge(left, right)
        assertEquals(setOf("a", "b"), merged.hosts.keys)
        assertEquals(1L, merged.hosts.getValue("b").updatedAtMs)
    }

    @Test
    fun tombstonesSurviveAndAreNeverDropped() {
        val local = SyncSnapshot(favorites = mapOf("s" to entity("s", 4, null, deleted = 4)))
        val remote = SyncSnapshot(favorites = mapOf("t" to entity("t", 3, null, deleted = 3)))
        val merged = MultibotSyncMerge.merge(local, remote)
        assertEquals(setOf("s", "t"), merged.favorites.keys)
        assertTrue(merged.favorites.values.all { it.deleted })
    }

    @Test
    fun faviconManifestKeepsLexicalMaximum() {
        val a = "a".repeat(64)
        val b = "b".repeat(64)
        val left = SyncSnapshot(faviconHashes = mapOf("icon.png" to a))
        val right = SyncSnapshot(faviconHashes = mapOf("icon.png" to b, "other.png" to a))
        val merged = MultibotSyncMerge.merge(left, right)
        assertEquals(b, merged.faviconHashes.getValue("icon.png"))
        assertEquals(a, merged.faviconHashes.getValue("other.png"))
    }

    @Test
    fun inboxSplitsMergeAsSingletonEntity() {
        val left = SyncSnapshot(inboxSplits = SyncEntity("inbox_splits", 1, null, JSONObject().put("frequent", true)))
        val right = SyncSnapshot(inboxSplits = SyncEntity("inbox_splits", 2, null, JSONObject().put("frequent", false)))
        assertEquals(false, MultibotSyncMerge.merge(left, right).inboxSplits!!.liveObject()!!.getBoolean("frequent"))
        assertEquals(false, MultibotSyncMerge.merge(right, left).inboxSplits!!.liveObject()!!.getBoolean("frequent"))
    }

    @Test
    fun differsDetectsLocalEditsOnly() {
        val remote = SyncSnapshot(hosts = mapOf("a" to entity("a", 10)))
        assertFalse(MultibotSyncMerge.differs(remote, remote))
        val edited = SyncSnapshot(hosts = mapOf("a" to entity("a", 11, JSONObject().put("name", "renamed"))))
        assertTrue(MultibotSyncMerge.differs(edited, remote))
    }

    @Test
    fun bothSidesMergeUnknownEntities() {
        val merged = MultibotSyncMerge.merge(
            SyncSnapshot(workspaces = mapOf("a" to entity("a", 1))),
            SyncSnapshot(workspaces = mapOf("b" to entity("b", 1))),
        )
        assertEquals(setOf("a", "b"), merged.workspaces.keys)
    }
}
