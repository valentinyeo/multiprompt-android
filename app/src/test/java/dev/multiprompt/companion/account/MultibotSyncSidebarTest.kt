package dev.multiprompt.companion.account

import dev.multiprompt.companion.data.ReadStatePlan
import dev.multiprompt.companion.data.StoredReadState
import dev.multiprompt.companion.data.StoredWaiting
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.TmuxSession
import dev.multiprompt.companion.ui.SessionGroups
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MultibotSyncSidebarTest {

    private val key = "vps:claude:work"

    private fun read(stored: StoredReadState, assistant: String? = null) = SyncLocalRead(key, stored, assistant)

    private fun boundary(clock: Long, lastReadMs: Long, manual: Boolean? = null, assistant: String? = "m1") = SyncEntity(
        key, clock, null,
        JSONObject().put("last_read_assistant_id", assistant ?: JSONObject.NULL).put("last_read_ms", lastReadMs)
            .put("manual_unread", manual ?: JSONObject.NULL),
    )

    private fun waiting(clock: Long, archivedAtMs: Long, quiet: Boolean = false) = SyncEntity(
        key, clock, null,
        JSONObject().put("archived_at_ms", archivedAtMs).put("last_activity_ms", 1_729_999_999_789L)
            .put("last_assistant_id", "m1").put("was_unread", true).put("quiet_at_archive", quiet)
            .put("approval_at_archive", false),
    )

    private val desktop = SyncSnapshot(
        sectionCollapse = SyncEntity(
            SyncSectionCollapse.ID, 50, null,
            JSONObject().put("pinned", true).put("recents", false).put("rooms", true),
        ),
        unreadBoundaries = mapOf(key to boundary(60, 1_730_000_000_123L)),
        waitingSessions = mapOf(key to waiting(70, 1_730_000_000_456L, quiet = true)),
        inboxExcluded = mapOf(
            "vps:claude:done" to SyncEntity("vps:claude:done", 80, null, true),
            "vps:claude:back" to SyncEntity("vps:claude:back", 81, 81, null),
        ),
    )

    @Test
    fun sectionCollapseKeepsNamedGroupsAndOnlyOwnsPinnedAndRecents() {
        val local = setOf("group:Ops", SessionGroups.RECENTS_KEY)
        assertEquals(SyncSectionCollapse(pinned = false, recents = true), SyncSectionCollapse.of(local))
        assertEquals(
            setOf("group:Ops", SessionGroups.PINNED_KEY),
            SyncSectionCollapse(pinned = true, recents = false).applyTo(local),
        )
        assertEquals(setOf("group:Ops"), SyncSectionCollapse(pinned = false, recents = false).applyTo(local))
        assertEquals(
            SyncSectionCollapse(pinned = false, recents = false),
            SyncSectionCollapse.read(SyncEntity(SyncSectionCollapse.ID, 9, 9, null)),
        )
        assertNull(SyncSectionCollapse.read(null))
    }

    @Test
    fun sectionCollapseIsNotExportedUntilSomethingIsCollapsed() {
        val idle = SyncLocalState(sectionCollapse = SyncSectionCollapse(pinned = false, recents = false))
        assertNull(MultibotSyncExport.snapshot(SyncSnapshot.EMPTY, idle, 1_000L).sectionCollapse)
        val tomb = SyncSnapshot(sectionCollapse = SyncEntity(SyncSectionCollapse.ID, 5, 5, null))
        assertTrue(MultibotSyncExport.snapshot(tomb, idle, 1_000L).sectionCollapse!!.deleted)

        val collapsed = SyncLocalState(sectionCollapse = SyncSectionCollapse(pinned = true, recents = false))
        val entity = MultibotSyncExport.snapshot(SyncSnapshot.EMPTY, collapsed, 1_000L).sectionCollapse!!
        assertEquals(SyncSectionCollapse.ID, entity.id)
        assertEquals(1_000L, entity.updatedAtMs)
        val value = entity.liveObject()!!
        assertEquals(setOf("pinned", "recents", "rooms"), value.keys().asSequence().toSet())
        assertEquals(true, value.getBoolean("pinned"))
        assertEquals(false, value.getBoolean("rooms"))
    }

    @Test
    fun sectionCollapseExportNeverClobbersDesktopRooms() {
        val local = SyncLocalState(sectionCollapse = SyncSectionCollapse(pinned = false, recents = true))
        val entity = MultibotSyncExport.snapshot(desktop, local, 10L).sectionCollapse!!
        assertEquals(51L, entity.updatedAtMs)
        val value = entity.liveObject()!!
        assertEquals(false, value.getBoolean("pinned"))
        assertEquals(true, value.getBoolean("recents"))
        assertEquals(true, value.getBoolean("rooms"))
        val same = SyncLocalState(sectionCollapse = SyncSectionCollapse(pinned = true, recents = false))
        assertTrue(MultibotSyncExport.snapshot(desktop, same, 9_999L).sameContent(desktop))
    }

    @Test
    fun boundaryExportSkipsNeverReadChatsAndWritesOnlyDesktopFields() {
        val never = SyncLocalState(reads = listOf(read(StoredReadState())))
        assertTrue(MultibotSyncExport.snapshot(SyncSnapshot.EMPTY, never, 1_000L).unreadBoundaries.isEmpty())

        val readNow = SyncLocalState(reads = listOf(read(StoredReadState(readAtSeconds = 1_234), "m7")))
        val entity = MultibotSyncExport.snapshot(SyncSnapshot.EMPTY, readNow, 9_000_000L).unreadBoundaries.getValue(key)
        assertEquals(1_234_000L, entity.updatedAtMs)
        val value = entity.liveObject()!!
        assertEquals(setOf("last_read_assistant_id", "last_read_ms", "manual_unread"), value.keys().asSequence().toSet())
        assertEquals(1_234_000L, value.getLong("last_read_ms"))
        assertEquals("m7", value.getString("last_read_assistant_id"))
        assertTrue(value.isNull("manual_unread"))

        val manual = SyncLocalState(reads = listOf(read(StoredReadState(readAtSeconds = 1_233, manualUnread = true))))
        val marked = MultibotSyncExport.snapshot(SyncSnapshot.EMPTY, manual, 1_000L).unreadBoundaries.getValue(key)
        assertEquals(true, marked.liveObject()!!.getBoolean("manual_unread"))
    }

    @Test
    fun boundaryExportKeepsDesktopMillisecondsWhenSecondsAgree() {
        val local = SyncLocalState(reads = listOf(read(StoredReadState(readAtSeconds = 1_730_000_000), "m2")))
        val exported = MultibotSyncExport.snapshot(desktop, local, 9_999L).unreadBoundaries.getValue(key)
        assertTrue(exported.sameContent(desktop.unreadBoundaries.getValue(key)))

        val later = SyncLocalState(reads = listOf(read(StoredReadState(readAtSeconds = 1_730_000_100), "m2")))
        val moved = MultibotSyncExport.snapshot(desktop, later, 10L).unreadBoundaries.getValue(key)
        assertEquals(61L, moved.updatedAtMs)
        assertEquals(1_730_000_100_000L, moved.liveObject()!!.getLong("last_read_ms"))
        assertEquals("m2", moved.liveObject()!!.getString("last_read_assistant_id"))
    }

    @Test
    fun boundaryExportNeverRollsDesktopBackBeforeAndroidCatchesUp() {
        val behind = SyncLocalState(reads = listOf(read(StoredReadState(readAtSeconds = 1_000), "m0")))
        assertTrue(MultibotSyncExport.snapshot(desktop, behind, 9_999L).unreadBoundaries.getValue(key)
            .sameContent(desktop.unreadBoundaries.getValue(key)))

        val manualDesktop = SyncSnapshot(unreadBoundaries = mapOf(key to boundary(60, 5_000_000L, manual = true)))
        val notManual = SyncLocalState(reads = listOf(read(StoredReadState(readAtSeconds = 4_000))))
        assertTrue(MultibotSyncExport.snapshot(manualDesktop, notManual, 9_999L).unreadBoundaries.getValue(key)
            .sameContent(manualDesktop.unreadBoundaries.getValue(key)))

        val readLater = SyncLocalState(reads = listOf(read(StoredReadState(readAtSeconds = 6_000))))
        val cleared = MultibotSyncExport.snapshot(manualDesktop, readLater, 10L).unreadBoundaries.getValue(key).liveObject()!!
        assertEquals(6_000_000L, cleared.getLong("last_read_ms"))
        assertEquals(false, cleared.getBoolean("manual_unread"))
        assertEquals("m1", cleared.getString("last_read_assistant_id"))

        val markedOnAndroid = SyncLocalState(reads = listOf(read(StoredReadState(readAtSeconds = 999, manualUnread = true))))
        val marked = MultibotSyncExport.snapshot(desktop, markedOnAndroid, 10L).unreadBoundaries.getValue(key).liveObject()!!
        assertEquals(true, marked.getBoolean("manual_unread"))
        assertEquals(1_730_000_000_123L, marked.getLong("last_read_ms"))
        val markedEntity = MultibotSyncExport.snapshot(desktop, markedOnAndroid, 10L).unreadBoundaries.getValue(key)
        assertEquals(
            ReadStatePlan.NONE,
            MultibotSyncReads.plan(StoredReadState(readAtSeconds = 999, manualUnread = true), markedEntity, null),
        )
    }

    @Test
    fun waitingExportKeepsDesktopFlagsForTheSameArchiveAndResetsThemForANewOne() {
        val same = StoredWaiting(1_730_000_000_456L, 1_729_999_999L, "m1")
        val kept = MultibotSyncExport.snapshot(
            desktop,
            SyncLocalState(reads = listOf(read(StoredReadState(readAtSeconds = 1_730_000_000, waiting = same)))),
            9_999L,
        ).waitingSessions.getValue(key)
        assertTrue(kept.sameContent(desktop.waitingSessions.getValue(key)))

        val firstArchive = MultibotSyncExport.snapshot(
            SyncSnapshot.EMPTY,
            SyncLocalState(reads = listOf(read(StoredReadState(waiting = same)))),
            9_000_000_000_000L,
        ).waitingSessions.getValue(key)
        assertEquals(1_730_000_000_456L, firstArchive.updatedAtMs)

        val fresh = StoredWaiting(1_730_000_900_000L, 1_730_000_800L, null)
        val rearchived = MultibotSyncExport.snapshot(
            desktop,
            SyncLocalState(reads = listOf(read(StoredReadState(waiting = fresh)))),
            10L,
        ).waitingSessions.getValue(key)
        assertEquals(71L, rearchived.updatedAtMs)
        val value = rearchived.liveObject()!!
        assertEquals(
            setOf("archived_at_ms", "last_activity_ms", "last_assistant_id", "was_unread", "quiet_at_archive", "approval_at_archive"),
            value.keys().asSequence().toSet(),
        )
        assertEquals(1_730_000_900_000L, value.getLong("archived_at_ms"))
        assertEquals(1_730_000_800_000L, value.getLong("last_activity_ms"))
        assertTrue(value.isNull("last_assistant_id"))
        assertFalse(value.getBoolean("quiet_at_archive"))
        assertFalse(value.getBoolean("was_unread"))
    }

    @Test
    fun waitingTombstonesOnlyVisibleSessionsThatLeftWaiting() {
        val neverApplied = MultibotSyncExport.snapshot(
            desktop,
            SyncLocalState(reads = listOf(read(StoredReadState(readAtSeconds = 1_730_000_000)))),
            10L,
        ).waitingSessions.getValue(key)
        assertTrue(neverApplied.sameContent(desktop.waitingSessions.getValue(key)))

        val leftEarlier = StoredReadState(waitingLeftAtMs = 1_730_000_000_455L)
        val stale = MultibotSyncExport.snapshot(desktop, SyncLocalState(reads = listOf(read(leftEarlier))), 10L)
        assertTrue(stale.waitingSessions.getValue(key).sameContent(desktop.waitingSessions.getValue(key)))

        val left = StoredReadState(readAtSeconds = 1_730_000_000, waitingLeftAtMs = 1_730_000_000_456L)
        val restored = MultibotSyncExport.snapshot(desktop, SyncLocalState(reads = listOf(read(left))), 10L)
            .waitingSessions.getValue(key)
        assertTrue(restored.deleted)
        assertEquals(71L, restored.deletedAtMs)

        val unseen = MultibotSyncExport.snapshot(desktop, SyncLocalState(), 10L)
        assertTrue(unseen.waitingSessions.getValue(key).sameContent(desktop.waitingSessions.getValue(key)))

        val snoozed = StoredWaiting(1_730_000_900_000L, 1L, null, snoozed = true)
        val held = MultibotSyncExport.snapshot(
            desktop,
            SyncLocalState(reads = listOf(read(StoredReadState(waiting = snoozed)))),
            10L,
        )
        assertTrue(held.waitingSessions.getValue(key).sameContent(desktop.waitingSessions.getValue(key)))

        val tomb = SyncSnapshot(waitingSessions = mapOf(key to SyncEntity(key, 5, 5, null)))
        val stillGone = MultibotSyncExport.snapshot(tomb, SyncLocalState(reads = listOf(read(StoredReadState()))), 10L)
        assertTrue(stillGone.waitingSessions.getValue(key).sameContent(tomb.waitingSessions.getValue(key)))
    }

    @Test
    fun inboxExcludedPassesThroughExportUntouched() {
        val exported = MultibotSyncExport.snapshot(
            desktop,
            SyncLocalState(reads = listOf(read(StoredReadState(readAtSeconds = 1)))),
            10_000L,
        )
        assertEquals(desktop.inboxExcluded.keys, exported.inboxExcluded.keys)
        desktop.inboxExcluded.forEach { (id, entity) -> assertTrue(exported.inboxExcluded.getValue(id).sameContent(entity)) }
    }

    @Test
    fun boundaryPlanOnlyMovesReadForwardAndHonoursManualUnread() {
        val stored = StoredReadState(readAtSeconds = 2_000)
        assertEquals(ReadStatePlan.NONE, MultibotSyncReads.plan(stored, boundary(1, 1_999_999L), null))
        assertEquals(
            ReadStatePlan(readAtSeconds = 2_500, readAtMs = 2_500_400L, lastReadAssistantId = "m1"),
            MultibotSyncReads.plan(stored, boundary(1, 2_500_400L), null),
        )
        assertEquals(ReadStatePlan(manualUnread = true), MultibotSyncReads.plan(stored, boundary(1, 1_000L, manual = true), null))

        val marked = StoredReadState(readAtSeconds = 2_000, manualUnread = true)
        assertEquals(ReadStatePlan.NONE, MultibotSyncReads.plan(marked, boundary(1, 1_500_000L, manual = false), null))
        assertEquals(
            ReadStatePlan(readAtSeconds = 2_100, manualUnread = false, lastReadAssistantId = "m1"),
            MultibotSyncReads.plan(marked, boundary(1, 2_100_000L, manual = false), null),
        )
        assertEquals(ReadStatePlan.NONE, MultibotSyncReads.plan(stored, SyncEntity(key, 9, 9, null), null))
    }

    @Test
    fun boundaryPlanClearsStaleManualUnreadAtEqualMillisecondsAndTracksAssistantId() {
        val stored = StoredReadState(
            readAtSeconds = 2_000,
            manualUnread = true,
            readAtMs = 2_000_000,
            lastReadAssistantId = "m1",
        )
        assertEquals(
            ReadStatePlan(manualUnread = false),
            MultibotSyncReads.plan(stored, boundary(1, 2_000_000L, manual = false, assistant = "m1"), null),
        )
        assertEquals(
            ReadStatePlan(readAtSeconds = 2_000, readAtMs = 2_000_000, manualUnread = false, lastReadAssistantId = "m2"),
            MultibotSyncReads.plan(stored, boundary(1, 2_000_000L, manual = false, assistant = "m2"), null),
        )
    }

    @Test
    fun boundaryExportKeepsMillisecondReadTimeAndStoredAssistantId() {
        val precise = StoredReadState(readAtSeconds = 1, readAtMs = 1_234_567L, lastReadAssistantId = "m9")
        val entity = MultibotSyncExport.snapshot(
            SyncSnapshot.EMPTY,
            SyncLocalState(reads = listOf(SyncLocalRead(key, precise, null))),
            10L,
        ).unreadBoundaries.getValue(key).liveObject()!!
        assertEquals(1_234_567L, entity.getLong("last_read_ms"))
        assertEquals("m9", entity.getString("last_read_assistant_id"))
    }

    @Test
    fun waitingPlanArchivesNewerEntriesAndReleasesOnlyOlderLocalArchives() {
        val idle = StoredReadState()
        val plan = MultibotSyncReads.plan(idle, null, waiting(1, 5_000L))
        assertEquals(StoredWaiting(5_000L, 1_729_999_999L, "m1"), plan.archive)
        assertFalse(plan.restore)

        val newerLocal = StoredReadState(waiting = StoredWaiting(6_000L, 1L, null))
        assertEquals(ReadStatePlan.NONE, MultibotSyncReads.plan(newerLocal, null, waiting(1, 5_000L)))

        val archived = StoredReadState(waiting = StoredWaiting(5_000L, 1L, null))
        assertEquals(ReadStatePlan(restore = true), MultibotSyncReads.plan(archived, null, SyncEntity(key, 5_000L, 5_000L, null)))
        assertEquals(ReadStatePlan.NONE, MultibotSyncReads.plan(archived, null, SyncEntity(key, 4_999L, 4_999L, null)))
        val snoozed = StoredReadState(waiting = StoredWaiting(5_000L, 1L, null, snoozed = true))
        assertEquals(ReadStatePlan.NONE, MultibotSyncReads.plan(snoozed, null, SyncEntity(key, 9_000L, 9_000L, null)))
        assertEquals(ReadStatePlan.NONE, MultibotSyncReads.plan(idle, null, SyncEntity(key, 9_000L, 9_000L, null)))
    }

    @Test
    fun desktopStateAppliedOnAndroidExportsBackWithoutChurn() {
        val before = StoredReadState(readAtSeconds = 1_000)
        val plan = MultibotSyncReads.plan(before, desktop.unreadBoundaries[key], desktop.waitingSessions[key])
        val after = StoredReadState(
            readAtSeconds = plan.readAtSeconds ?: before.readAtSeconds,
            manualUnread = plan.manualUnread ?: before.manualUnread,
            waiting = plan.archive ?: before.waiting,
            readAtMs = plan.readAtMs,
            lastReadAssistantId = plan.lastReadAssistantId,
        )
        assertEquals(1_730_000_000L, after.readAtSeconds)
        assertEquals(StoredWaiting(1_730_000_000_456L, 1_729_999_999L, "m1"), after.waiting)
        val collapsed = SyncSectionCollapse.read(desktop.sectionCollapse)!!.applyTo(setOf("group:Ops"))
        assertEquals(setOf("group:Ops", SessionGroups.PINNED_KEY), collapsed)

        val local = SyncLocalState(
            sectionCollapse = SyncSectionCollapse.of(collapsed),
            reads = listOf(read(after, "m2")),
        )
        assertTrue(MultibotSyncExport.snapshot(desktop, local, 9_000_000_000_000L).sameContent(desktop))
        assertEquals(ReadStatePlan.NONE, MultibotSyncReads.plan(after, desktop.unreadBoundaries[key], desktop.waitingSessions[key]))
    }

    @Test
    fun applyMapsSidebarStateToAndroidKeysAndDropsUnknownSessions() {
        val profile = HostProfile(id = "host-1", label = "vps", hostname = "host.example", username = "dev")
        val session = TmuxSession(
            hostId = "host-1",
            name = "work",
            windows = 1,
            attachedClients = 0,
            lastActivityEpochSeconds = 1,
            multibotSessionId = "session-1",
            multibotAgent = "claude",
        )
        val merged = desktop.copy(
            unreadBoundaries = desktop.unreadBoundaries + ("vps:claude:gone" to SyncEntity("vps:claude:gone", 1, null, JSONObject())),
        )
        val applied = MultibotSyncApply.apply(merged, listOf(profile), null, mapOf(0 to profile), listOf(session))
        assertEquals(SyncSectionCollapse(pinned = true, recents = false), applied.sectionCollapse)
        assertEquals(setOf("host-1::work"), applied.unreadBoundaries.keys)
        assertEquals(setOf("host-1::work"), applied.waitingSessions.keys)
        assertNull(MultibotSyncApply.apply(SyncSnapshot.EMPTY, listOf(profile), null, mapOf(0 to profile), listOf(session)).sectionCollapse)
    }

    @Test
    fun localStateBuildsReadsOnlyForMappedSessionsWithStoredState() {
        val profile = HostProfile(id = "host-1", label = "vps", hostname = "host.example", username = "dev")
        val session = TmuxSession(
            hostId = "host-1",
            name = "work",
            windows = 1,
            attachedClients = 0,
            lastActivityEpochSeconds = 100,
            multibotSessionId = "session-1",
            multibotAgent = "claude",
            multibotLastAssistantId = "m9",
        )
        val stray = session.copy(hostId = "host-2", name = "stray")
        val state = MultibotLocalState.build(
            layout = null,
            profiles = listOf(profile),
            mapping = mapOf(0 to profile),
            sessions = listOf(session, stray),
            pinnedKeys = emptyList(),
            collapsedSections = setOf(SessionGroups.PINNED_KEY, "group:Ops"),
            reads = mapOf(
                "host-1::work" to StoredReadState(readAtSeconds = 200),
                "host-2::stray" to StoredReadState(readAtSeconds = 300),
            ),
        )
        assertEquals(SyncSectionCollapse(pinned = true, recents = false), state.sectionCollapse)
        assertEquals(listOf(SyncLocalRead(key, StoredReadState(readAtSeconds = 200), "m9")), state.reads)
        val unread = MultibotLocalState.build(
            null, listOf(profile), mapOf(0 to profile), listOf(session), emptyList(),
            reads = mapOf("host-1::work" to StoredReadState(readAtSeconds = 50)),
        )
        assertNull(unread.reads.single().readAssistantId)
        assertNull(MultibotLocalState.build(null, listOf(profile), mapOf(0 to profile), listOf(session), emptyList()).sectionCollapse)
    }

    @Test
    fun aLocalSeedNeverOutvotesAnotherDeviceUntilTheChatIsReallyVisited() {
        val seed = StoredReadState(
            readAtSeconds = 1_730_000_100, lastReadAssistantId = "m2", seededOnly = true,
        )
        val seeded = SyncLocalState(reads = listOf(read(seed, "m2")))
        assertTrue(MultibotSyncExport.snapshot(SyncSnapshot.EMPTY, seeded, 9_999L).unreadBoundaries.isEmpty())

        val remote = desktop.unreadBoundaries.getValue(key)
        assertTrue(MultibotSyncExport.snapshot(desktop, seeded, 9_999L).unreadBoundaries.getValue(key).sameContent(remote))

        val adopted = MultibotSyncReads.plan(seed, remote, null)
        assertEquals(1_730_000_000L, adopted.readAtSeconds)
        assertEquals(1_730_000_000_123L, adopted.readAtMs)
        assertEquals("m1", adopted.lastReadAssistantId)
        assertEquals(true, MultibotSyncReads.plan(seed, boundary(60, 1_730_000_000_123L, manual = true), null).manualUnread)

        for (visit in listOf(seed.copy(seededOnly = false), seed.copy(seededOnly = false, manualUnread = true))) {
            val local = SyncLocalState(reads = listOf(read(visit, "m2")))
            val exported = MultibotSyncExport.snapshot(SyncSnapshot.EMPTY, local, 9_999L).unreadBoundaries.getValue(key)
            assertEquals(1_730_000_100_000L, exported.liveObject()!!.getLong("last_read_ms"))
            assertEquals(visit.manualUnread, exported.liveObject()!!.opt("manual_unread") == true)
        }
    }
}
