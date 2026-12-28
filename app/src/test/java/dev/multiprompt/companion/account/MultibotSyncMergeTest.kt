package dev.multiprompt.companion.account

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    private fun collapse(clock: Long, pinned: Boolean, deleted: Long? = null) = SyncEntity(
        SyncSectionCollapse.ID, clock, deleted,
        if (deleted == null) JSONObject().put("pinned", pinned).put("recents", false).put("rooms", true) else null,
    )

    @Test
    fun sectionCollapseMergesAsSingletonEntity() {
        val older = SyncSnapshot(sectionCollapse = collapse(1, pinned = true))
        val newer = SyncSnapshot(sectionCollapse = collapse(2, pinned = false))
        assertEquals(false, MultibotSyncMerge.merge(older, newer).sectionCollapse!!.liveObject()!!.getBoolean("pinned"))
        assertEquals(false, MultibotSyncMerge.merge(newer, older).sectionCollapse!!.liveObject()!!.getBoolean("pinned"))
        assertEquals(1L, MultibotSyncMerge.merge(older, SyncSnapshot.EMPTY).sectionCollapse!!.updatedAtMs)
        assertEquals(1L, MultibotSyncMerge.merge(SyncSnapshot.EMPTY, older).sectionCollapse!!.updatedAtMs)
        val dead = SyncSnapshot(sectionCollapse = collapse(1, pinned = false, deleted = 1))
        assertTrue(MultibotSyncMerge.merge(older, dead).sectionCollapse!!.deleted)
        assertTrue(MultibotSyncMerge.merge(dead, older).sectionCollapse!!.deleted)
        val low = SyncSnapshot(sectionCollapse = collapse(5, pinned = false))
        val high = SyncSnapshot(sectionCollapse = collapse(5, pinned = true))
        assertEquals(true, MultibotSyncMerge.merge(low, high).sectionCollapse!!.liveObject()!!.getBoolean("pinned"))
        assertEquals(true, MultibotSyncMerge.merge(high, low).sectionCollapse!!.liveObject()!!.getBoolean("pinned"))
    }

    private fun sidebar(field: String, entities: Map<String, SyncEntity>): SyncSnapshot = when (field) {
        "unread_boundaries" -> SyncSnapshot(unreadBoundaries = entities)
        "waiting_sessions" -> SyncSnapshot(waitingSessions = entities)
        else -> SyncSnapshot(inboxExcluded = entities)
    }

    private fun pick(field: String, snapshot: SyncSnapshot): Map<String, SyncEntity> = when (field) {
        "unread_boundaries" -> snapshot.unreadBoundaries
        "waiting_sessions" -> snapshot.waitingSessions
        else -> snapshot.inboxExcluded
    }

    private fun sidebarValue(field: String, seed: Int): Any = when (field) {
        "unread_boundaries" -> JSONObject().put("last_read_assistant_id", "m$seed").put("last_read_ms", seed.toLong())
            .put("manual_unread", JSONObject.NULL)
        "waiting_sessions" -> JSONObject().put("archived_at_ms", seed.toLong()).put("last_activity_ms", 0L)
            .put("last_assistant_id", JSONObject.NULL).put("was_unread", seed % 2 == 0)
            .put("quiet_at_archive", false).put("approval_at_archive", false)
        else -> seed % 2 == 0
    }

    @Test
    fun perSessionSidebarMapsMergeByClockTombstoneAndBytes() {
        listOf("unread_boundaries", "waiting_sessions", "inbox_excluded").forEach { field ->
            val older = sidebar(field, mapOf("s" to SyncEntity("s", 10, null, sidebarValue(field, 1)), "only-left" to SyncEntity("only-left", 3, null, sidebarValue(field, 3))))
            val newer = sidebar(field, mapOf("s" to SyncEntity("s", 20, null, sidebarValue(field, 2))))
            listOf(MultibotSyncMerge.merge(older, newer), MultibotSyncMerge.merge(newer, older)).forEach { merged ->
                assertEquals(field, 20L, pick(field, merged).getValue("s").updatedAtMs)
                assertEquals(field, setOf("s", "only-left"), pick(field, merged).keys)
            }

            val live = sidebar(field, mapOf("s" to SyncEntity("s", 30, null, sidebarValue(field, 1))))
            val dead = sidebar(field, mapOf("s" to SyncEntity("s", 30, 30, null)))
            assertTrue(field, pick(field, MultibotSyncMerge.merge(live, dead)).getValue("s").deleted)
            assertTrue(field, pick(field, MultibotSyncMerge.merge(dead, live)).getValue("s").deleted)

            val a = sidebar(field, mapOf("s" to SyncEntity("s", 40, null, sidebarValue(field, 1))))
            val b = sidebar(field, mapOf("s" to SyncEntity("s", 40, null, sidebarValue(field, 2))))
            assertTrue(field, pick(field, MultibotSyncMerge.merge(a, b)).getValue("s").sameContent(pick(field, MultibotSyncMerge.merge(b, a)).getValue("s")))
        }
    }

    private fun meta(id: String, clock: Long, deleted: Long? = null, build: JSONObject.() -> Unit = {}) =
        SyncEntity(id, clock, deleted, if (deleted == null) JSONObject().apply(build) else null)

    private fun visitsOf(entity: SyncEntity): List<Long> {
        val visits = entity.liveObject()!!.getJSONArray("frequent_visits_ms")
        return (0 until visits.length()).map { visits.getLong(it) }
    }

    @Test
    fun sessionMetaStaleClockConfigWinsWhileActivityStaysMonotonic() {
        val stale = SyncSnapshot(sessionMeta = mapOf("s" to meta("s", 30) {
            put("workspace_id", "ws-b").put("pinned", true)
            put("last_input_ms", 100L).put("last_used_ms", 50L)
            put("frequent_visits_ms", JSONArray(listOf(10L, 30L)))
        }))
        val active = SyncSnapshot(sessionMeta = mapOf("s" to meta("s", 20) {
            put("workspace_id", "ws-a")
            put("last_input_ms", 900L).put("last_used_ms", 800L)
            put("frequent_visits_ms", JSONArray(listOf(20L, 40L)))
        }))
        listOf(MultibotSyncMerge.merge(stale, active), MultibotSyncMerge.merge(active, stale)).forEach { merged ->
            val entity = merged.sessionMeta.getValue("s")
            val value = entity.liveObject()!!
            assertEquals(30L, entity.updatedAtMs)
            assertEquals("ws-b", value.getString("workspace_id"))
            assertTrue(value.getBoolean("pinned"))
            assertEquals(900L, value.getLong("last_input_ms"))
            assertEquals(800L, value.getLong("last_used_ms"))
            assertEquals(listOf(10L, 20L, 30L, 40L), visitsOf(entity))
        }
    }

    @Test
    fun sessionMetaVisitsUnionAndKeepOnlyTheNewestHundredTwentyEight() {
        val left = SyncSnapshot(sessionMeta = mapOf("s" to meta("s", 10) {
            put("frequent_visits_ms", JSONArray((1L..100L).toList()))
        }))
        val right = SyncSnapshot(sessionMeta = mapOf("s" to meta("s", 10) {
            put("frequent_visits_ms", JSONArray((101L..200L).toList()))
        }))
        val expected = (73L..200L).toList()
        assertEquals(expected, visitsOf(MultibotSyncMerge.merge(left, right).sessionMeta.getValue("s")))
        assertEquals(expected, visitsOf(MultibotSyncMerge.merge(right, left).sessionMeta.getValue("s")))
    }

    @Test
    fun sessionMetaTombstoneWinsOverNewerActivity() {
        val live = SyncSnapshot(sessionMeta = mapOf("s" to meta("s", 10) { put("last_input_ms", 900L) }))
        val dead = SyncSnapshot(sessionMeta = mapOf("s" to meta("s", 20, deleted = 20)))
        listOf(MultibotSyncMerge.merge(live, dead), MultibotSyncMerge.merge(dead, live)).forEach { merged ->
            assertTrue(merged.sessionMeta.getValue("s").deleted)
            assertNull(merged.sessionMeta.getValue("s").liveObject())
        }
        val equalClock = SyncSnapshot(sessionMeta = mapOf("s" to meta("s", 10, deleted = 10)))
        listOf(MultibotSyncMerge.merge(live, equalClock), MultibotSyncMerge.merge(equalClock, live)).forEach { merged ->
            assertTrue(merged.sessionMeta.getValue("s").deleted)
            assertEquals(10L, merged.sessionMeta.getValue("s").effectiveClock)
        }
    }

    @Test
    fun sessionMetaMergeStaysCommutativeAssociativeAndIdempotent() {
        val snapshots = listOf(
            SyncSnapshot(sessionMeta = mapOf("s" to meta("s", 10) {
                put("workspace_id", "a").put("pinned", true)
                put("last_input_ms", 100L).put("frequent_visits_ms", JSONArray(listOf(10L, 30L)))
            })),
            SyncSnapshot(sessionMeta = mapOf("s" to meta("s", 30) {
                put("workspace_id", "b").put("last_input_ms", 900L).put("last_used_ms", 800L)
                put("frequent_visits_ms", JSONArray(listOf(20L)))
            })),
            SyncSnapshot(sessionMeta = mapOf("s" to meta("s", 30) {
                put("workspace_id", "b").put("last_input_ms", 950L).put("last_used_ms", 0L)
                put("frequent_visits_ms", JSONArray(listOf(40L)))
            })),
            SyncSnapshot(sessionMeta = mapOf("s" to meta("s", 30, deleted = 30))),
            SyncSnapshot(sessionMeta = mapOf("s" to meta("s", 5) { put("last_used_ms", 5L) })),
            SyncSnapshot(sessionMeta = mapOf("s" to meta("s", 30) { put("muted", false) })),
        )
        snapshots.forEach { a ->
            assertTrue(MultibotSyncMerge.merge(a, a).sameContent(a))
            snapshots.forEach { b ->
                assertTrue(MultibotSyncMerge.merge(a, b).sameContent(MultibotSyncMerge.merge(b, a)))
                snapshots.forEach { c ->
                    val left = MultibotSyncMerge.merge(MultibotSyncMerge.merge(a, b), c)
                    val right = MultibotSyncMerge.merge(a, MultibotSyncMerge.merge(b, c))
                    assertTrue(left.sameContent(right))
                }
            }
        }
    }

    @Test
    fun legacyRemoteNeverClearsLocalSidebarState() {
        val local = SyncSnapshot(
            sectionCollapse = collapse(1, pinned = true),
            unreadBoundaries = mapOf("s" to SyncEntity("s", 1, null, sidebarValue("unread_boundaries", 1))),
            waitingSessions = mapOf("s" to SyncEntity("s", 1, null, sidebarValue("waiting_sessions", 1))),
            inboxExcluded = mapOf("s" to SyncEntity("s", 1, null, true)),
        )
        val legacy = SyncSnapshot.parse("""{"schema_version":1,"hosts":{},"workspaces":{},"groups":{},"session_meta":{},"favorites":{},"inbox_splits":null,"favicon_hashes":{}}""".toByteArray())
        assertTrue(MultibotSyncMerge.merge(local, legacy).sameContent(local))
        assertTrue(MultibotSyncMerge.differs(local, legacy))
    }

    private fun chat(clock: Long, build: JSONObject.() -> Unit) = SyncSnapshot(sessionMeta = mapOf("s" to meta("s", clock, build = build)))

    private fun mergedBothWays(a: SyncSnapshot, b: SyncSnapshot): List<SyncEntity> =
        listOf(MultibotSyncMerge.merge(a, b), MultibotSyncMerge.merge(b, a)).map { it.sessionMeta.getValue("s") }

    @Test
    fun newerActivityDoesNotOverwriteAWorkspaceMove() {
        val move = chat(20) {
            put("workspace_id", "ws-hypertask-1").put("group_id", "grp-2").put("workspace_updated_at_ms", 20L)
            put("frequent_visits_ms", JSONArray(listOf(5L)))
        }
        val olderStamp = chat(30) {
            put("workspace_id", "general").put("workspace_updated_at_ms", 10L)
            put("last_input_ms", 30L).put("frequent_visits_ms", JSONArray(listOf(5L, 30L)))
        }
        mergedBothWays(olderStamp, move).forEach { entity ->
            val value = entity.liveObject()!!
            assertEquals(30L, entity.updatedAtMs)
            assertEquals("ws-hypertask-1", value.getString("workspace_id"))
            assertEquals("grp-2", value.getString("group_id"))
            assertEquals(20L, value.getLong("workspace_updated_at_ms"))
            assertEquals(30L, value.getLong("last_input_ms"))
            assertEquals(listOf(5L, 30L), visitsOf(entity))
        }
    }

    @Test
    fun theNewestMoveWinsWhateverTheEntityClockAndCarriesItsMissingGroup() {
        val newestMove = chat(10) { put("workspace_id", "ws-a").put("workspace_updated_at_ms", 9L) }
        val newestEntity = chat(40) {
            put("workspace_id", "ws-b").put("group_id", "g-b").put("workspace_updated_at_ms", 8L).put("muted", true)
        }
        mergedBothWays(newestMove, newestEntity).forEach { entity ->
            val value = entity.liveObject()!!
            assertEquals("ws-a", value.getString("workspace_id"))
            assertFalse(value.has("group_id"))
            assertEquals(9L, value.getLong("workspace_updated_at_ms"))
            assertTrue(value.getBoolean("muted"))
        }
    }

    @Test
    fun equalMoveStampsPickOneWorkspaceWhateverTheEntityClock() {
        val older = chat(10) { put("workspace_id", "ws-b").put("workspace_updated_at_ms", 9L) }
        val newer = chat(11) { put("workspace_id", "ws-a").put("workspace_updated_at_ms", 9L) }
        mergedBothWays(older, newer).forEach { assertEquals("ws-b", it.liveObject()!!.getString("workspace_id")) }
    }

    @Test
    fun aMissingMoveStampCountsAsTheEntityClockLikeDesktop() {
        val unstamped = chat(30) { put("workspace_id", "ws-a").put("workspace_source", "folder") }
        val earlier = chat(40) { put("workspace_id", "ws-b").put("workspace_updated_at_ms", 20L) }
        val later = chat(20) { put("workspace_id", "ws-b").put("workspace_updated_at_ms", 35L) }
        mergedBothWays(unstamped, earlier).forEach {
            assertEquals("ws-a", it.liveObject()!!.getString("workspace_id"))
            assertEquals("folder", it.liveObject()!!.getString("workspace_source"))
            assertEquals(30L, it.liveObject()!!.getLong("workspace_updated_at_ms"))
        }
        mergedBothWays(unstamped, later).forEach {
            assertEquals("ws-b", it.liveObject()!!.getString("workspace_id"))
            assertFalse(it.liveObject()!!.has("workspace_source"))
            assertEquals(35L, it.liveObject()!!.getLong("workspace_updated_at_ms"))
        }
    }

    @Test
    fun stampedPlacementsMergeTheSameInEveryOrder() {
        val snapshots = listOf(10L, 20L).flatMap { clock ->
            listOf(null, 10L, 20L).flatMap { stamp ->
                listOf("ws-a", "ws-b").map { workspace ->
                    chat(clock) {
                        put("workspace_id", workspace).put("muted", workspace == "ws-a")
                        stamp?.let { put("workspace_updated_at_ms", it) }
                    }
                }
            }
        }
        snapshots.forEach { a ->
            assertTrue(MultibotSyncMerge.merge(a, a).sameContent(a))
            snapshots.forEach { b ->
                assertTrue(MultibotSyncMerge.merge(a, b).sameContent(MultibotSyncMerge.merge(b, a)))
                snapshots.forEach { c ->
                    val left = MultibotSyncMerge.merge(MultibotSyncMerge.merge(a, b), c)
                    assertTrue(left.sameContent(MultibotSyncMerge.merge(a, MultibotSyncMerge.merge(b, c))))
                }
            }
        }
    }

    @Test
    fun corruptGeneralAssignmentHealsToTheGroupsWorkspace() {
        val groups = mapOf("grp-2" to entity("grp-2", 1, JSONObject().put("name", "Leads").put("workspace_id", "ws-hypertask-1")))
        val corrupt = chat(10) { put("workspace_id", "general").put("group_id", "grp-2") }
        (mergedBothWays(corrupt, corrupt.copy(groups = groups)) + mergedBothWays(corrupt, SyncSnapshot(groups = groups))).forEach {
            assertEquals("ws-hypertask-1", it.liveObject()!!.getString("workspace_id"))
            assertEquals("grp-2", it.liveObject()!!.getString("group_id"))
        }
        val archived = SyncSnapshot(
            workspaces = mapOf("ws-hypertask-1" to entity("ws-hypertask-1", 1, JSONObject().put("name", "Hypertask").put("archived", true))),
            groups = groups,
        )
        mergedBothWays(corrupt, archived).forEach {
            assertEquals("general", it.liveObject()!!.getString("workspace_id"))
        }
        val deletedGroup = SyncSnapshot(groups = mapOf("grp-2" to entity("grp-2", 2, null, deleted = 2)))
        mergedBothWays(corrupt, deletedGroup).forEach {
            assertEquals("general", it.liveObject()!!.getString("workspace_id"))
        }
    }
}
