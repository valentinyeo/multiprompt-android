package dev.multiprompt.companion.account

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MultibotSyncExportTest {

    private val local = SyncLocalState(
        hosts = listOf(SyncHostValue("vps", "host.example", "dev", 22, true)),
        workspaces = listOf(SyncLocalWorkspace("App", 0), SyncLocalWorkspace("Ops", 1)),
        groups = listOf(SyncLocalGroup("Backlog", "App")),
        sessions = listOf(
            SyncLocalSession(
                key = "vps:claude:work",
                workspaceName = "App",
                groupName = "Backlog",
                pinned = true,
                muted = false,
                face = 3,
                lastUsedMs = 500,
                lastInputMs = 600,
                visits = listOf(100, 200),
            ),
        ),
        favorites = setOf("vps:claude:work"),
        inbox = SyncInboxValue(frequent = true, favorites = false, all = true, frequentFirst = false),
    )

    @Test
    fun firstExportClocksEverythingAtNow() {
        val snapshot = MultibotSyncExport.snapshot(SyncSnapshot.EMPTY, local, 1_000L)
        assertEquals(1_000L, snapshot.hosts.getValue("vps").updatedAtMs)
        assertEquals(1_000L, snapshot.workspaces.getValue("App").updatedAtMs)
        assertEquals(1_000L, snapshot.groups.values.single().updatedAtMs)
        assertEquals(1_000L, snapshot.sessionMeta.getValue("vps:claude:work").updatedAtMs)
        assertEquals(true, snapshot.favorites.getValue("vps:claude:work").value)
        assertEquals(1_000L, snapshot.inboxSplits!!.updatedAtMs)
    }

    @Test
    fun unchangedContentKeepsItsClock() {
        val first = MultibotSyncExport.snapshot(SyncSnapshot.EMPTY, local, 1_000L)
        val second = MultibotSyncExport.snapshot(first, local, 9_999L)
        assertTrue(first.sameContent(second))
    }

    @Test
    fun androidExportPreservesDesktopAutoDeployTrue() {
        val remote = SyncSnapshot(
            hosts = mapOf(
                "vps" to SyncEntity(
                    "vps",
                    10,
                    null,
                    JSONObject().put("label", "vps").put("hostname", "host.example").put("user", "dev")
                        .put("port", 22).put("auto_deploy", true),
                ),
            ),
        )
        val androidLocal = local.copy(hosts = listOf(SyncHostValue("vps", "host.example", "dev", 22, null)))
        val exported = MultibotSyncExport.snapshot(remote, androidLocal, 2_000L)
        val host = exported.hosts.getValue("vps")
        assertEquals(true, host.liveObject()!!.getBoolean("auto_deploy"))
        assertEquals(true, SyncHostValue.read(host)!!.autoDeploy)
        assertTrue(remote.hosts.getValue("vps").sameContent(host))
        assertEquals(10L, host.updatedAtMs)
    }

    @Test
    fun androidExportKeepsADisabledAutoDeployDisabled() {
        val remote = SyncSnapshot(
            hosts = mapOf(
                "vps" to SyncEntity(
                    "vps",
                    10,
                    null,
                    JSONObject().put("label", "vps").put("hostname", "host.example").put("user", "dev")
                        .put("port", 22).put("auto_deploy", false),
                ),
            ),
        )
        val androidLocal = local.copy(hosts = listOf(SyncHostValue("vps", "host.example", "dev", 22, null)))
        val exported = MultibotSyncExport.snapshot(remote, androidLocal, 2_000L)
        assertEquals(false, exported.hosts.getValue("vps").liveObject()!!.getBoolean("auto_deploy"))
        assertTrue(remote.hosts.getValue("vps").sameContent(exported.hosts.getValue("vps")))
        assertEquals(10L, exported.hosts.getValue("vps").updatedAtMs)
    }

    @Test
    fun aHostTheDeviceNeverSawDefaultsToAutoDeployOn() {
        val androidLocal = local.copy(hosts = listOf(SyncHostValue("vps", "host.example", "dev", 22, null)))
        val exported = MultibotSyncExport.snapshot(SyncSnapshot.EMPTY, androidLocal, 1_000L)
        assertEquals(true, exported.hosts.getValue("vps").liveObject()!!.getBoolean("auto_deploy"))
    }

    @Test
    fun changedHostFieldsStillKeepThePreviousAutoDeployPreference() {
        val remote = SyncSnapshot(
            hosts = mapOf(
                "vps" to SyncEntity(
                    "vps",
                    10,
                    null,
                    JSONObject().put("label", "vps").put("hostname", "host.example").put("user", "dev")
                        .put("port", 22).put("auto_deploy", true),
                ),
            ),
        )
        val moved = local.copy(hosts = listOf(SyncHostValue("vps", "other.example", "dev", 2222)))
        val exported = MultibotSyncExport.snapshot(remote, moved, 2_000L)
        val value = exported.hosts.getValue("vps").liveObject()!!
        assertEquals("other.example", value.getString("hostname"))
        assertEquals(2222, value.getInt("port"))
        assertEquals(true, value.getBoolean("auto_deploy"))
        assertEquals(2_000L, exported.hosts.getValue("vps").updatedAtMs)
    }

    @Test
    fun changedContentClocksAboveThePreviousClock() {
        val first = MultibotSyncExport.snapshot(SyncSnapshot.EMPTY, local, 1_000L)
        val renamed = local.copy(hosts = listOf(SyncHostValue("vps", "host.example", "dev", 22, false)))
        val second = MultibotSyncExport.snapshot(first, renamed, 500L)
        assertEquals(1_001L, second.hosts.getValue("vps").updatedAtMs)
        assertEquals(1_000L, second.workspaces.getValue("App").updatedAtMs)
    }

    @Test
    fun unknownDesktopFieldsAreNeverClobbered() {
        val remote = SyncSnapshot(
            sessionMeta = mapOf(
                "vps:claude:work" to SyncEntity(
                    "vps:claude:work",
                    10,
                    null,
                    JSONObject()
                        .put("favicon", "desktop-icon.png")
                        .put("hibernate_reply_boundary", JSONObject().put("archived_at_ms", 42))
                        .put("workspace_id", "old"),
                ),
            ),
            workspaces = mapOf(
                "App" to SyncEntity("App", 10, null, JSONObject().put("id", "App").put("name", "App").put("color", "#fff")),
            ),
        )
        val exported = MultibotSyncExport.snapshot(remote, local, 2_000L)
        val meta = exported.sessionMeta.getValue("vps:claude:work").liveObject()!!
        assertEquals("desktop-icon.png", meta.getString("favicon"))
        assertEquals(42, meta.getJSONObject("hibernate_reply_boundary").getInt("archived_at_ms"))
        assertEquals(true, meta.getBoolean("pinned"))
        assertEquals(2_000L, exported.sessionMeta.getValue("vps:claude:work").updatedAtMs)
    }

    @Test
    fun desktopHibernateAndSnoozeSurviveTheRoundTrip() {
        val remote = SyncSnapshot(
            sessionMeta = mapOf(
                "vps:claude:work" to SyncEntity(
                    "vps:claude:work",
                    10,
                    null,
                    JSONObject().put("hibernated_indefinitely", true).put("remind_at_ms", 9_000L).put("workspace_id", "App"),
                ),
            ),
            workspaces = mapOf(
                "App" to SyncEntity(
                    "App",
                    10,
                    null,
                    JSONObject().put("id", "App").put("name", "App").put("snoozed", true).put("snoozed_until_ms", 8_000L),
                ),
                "Ops" to SyncEntity("Ops", 10, null, JSONObject().put("id", "Ops").put("name", "Ops").put("snoozed", true)),
            ),
        )
        val exported = MultibotSyncExport.snapshot(remote, local, 2_000L)
        val meta = exported.sessionMeta.getValue("vps:claude:work").liveObject()!!
        assertEquals(true, meta.getBoolean("hibernated_indefinitely"))
        assertEquals(9_000L, meta.getLong("remind_at_ms"))
        val app = exported.workspaces.getValue("App").liveObject()!!
        assertEquals(true, app.getBoolean("snoozed"))
        assertEquals(8_000L, app.getLong("snoozed_until_ms"))
        assertFalse(exported.workspaces.getValue("Ops").liveObject()!!.has("snoozed_until_ms"))

        val session = SyncSessionValue.read(exported.sessionMeta.getValue("vps:claude:work"))!!
        assertTrue(session.hibernatedIndefinitely)
        assertEquals(9_000L, session.remindAtMs)
        val workspace = SyncWorkspaceValue.read(exported.workspaces.getValue("App"))!!
        assertTrue(workspace.snoozed)
        assertEquals(8_000L, workspace.snoozedUntilMs)
        assertTrue(workspace.isHiddenAt(7_999L))
        assertFalse(workspace.isHiddenAt(8_000L))
        assertTrue(SyncWorkspaceValue.read(exported.workspaces.getValue("Ops"))!!.isHiddenAt(Long.MAX_VALUE))
    }

    @Test
    fun favoriteRemovalProducesATombstone() {
        val remote = SyncSnapshot(
            favorites = mapOf("vps:claude:work" to SyncEntity("vps:claude:work", 10, null, true)),
        )
        val removed = local.copy(favorites = emptySet(), removedFavorites = setOf("vps:claude:work"))
        val exported = MultibotSyncExport.snapshot(remote, removed, 2_000L)
        val entity = exported.favorites.getValue("vps:claude:work")
        assertTrue(entity.deleted)
        assertEquals(2_000L, entity.deletedAtMs)
        assertEquals(null, entity.value)
    }

    @Test
    fun accessIsNotClobberedForSessionsTheDeviceNeverSaw() {
        val remote = SyncSnapshot(
            sessionMeta = mapOf("vps:codex:other" to SyncEntity("vps:codex:other", 10, null, JSONObject().put("pinned", true))),
            favorites = mapOf("vps:codex:other" to SyncEntity("vps:codex:other", 10, null, true)),
        )
        val exported = MultibotSyncExport.snapshot(remote, local, 2_000L)
        assertEquals(10L, exported.sessionMeta.getValue("vps:codex:other").updatedAtMs)
        assertEquals(10L, exported.favorites.getValue("vps:codex:other").updatedAtMs)
    }

    @Test
    fun tombstonesAndHashesPassThroughUntouched() {
        val remote = SyncSnapshot(
            groups = mapOf("gone" to SyncEntity("gone", 10, 11, null)),
            faviconHashes = mapOf("icon.png" to "a".repeat(64)),
        )
        val exported = MultibotSyncExport.snapshot(remote, local, 2_000L)
        assertTrue(exported.groups.getValue("gone").deleted)
        assertEquals("a".repeat(64), exported.faviconHashes.getValue("icon.png"))
    }

    @Test
    fun pinnedIsOnlyWrittenWhenTheDevicePins() {
        val unpinned = local.copy(sessions = local.sessions.map { it.copy(pinned = false) })
        val exported = MultibotSyncExport.snapshot(SyncSnapshot.EMPTY, unpinned, 1_000L)
        assertFalse(exported.sessionMeta.getValue("vps:claude:work").liveObject()!!.has("pinned"))
    }

    @Test
    fun exportedSnapshotAlwaysMatchesTheSchemaShape() {
        val snapshot = MultibotSyncExport.snapshot(SyncSnapshot.EMPTY, local, 1_000L)
        val text = snapshot.json().toString()
        listOf(
            "schema_version", "hosts", "workspaces", "groups", "session_meta",
            "favorites", "inbox_splits", "section_collapse", "unread_boundaries",
            "waiting_sessions", "inbox_excluded", "favicon_hashes",
        ).forEach { field -> assertTrue("Missing $field", text.contains("\"$field\"")) }
        assertEquals(1, snapshot.json().getInt("schema_version"))
    }

    private fun live(id: String, vararg fields: Pair<String, Any>) =
        id to SyncEntity(id, 10, null, JSONObject().apply { fields.forEach { (key, value) -> put(key, value) } })

    private fun placed(vararg fields: Pair<String, Any>) = SyncSnapshot(
        workspaces = mapOf(
            live("general", "id" to "general", "name" to "General"),
            live("ws-hypertask-1", "id" to "ws-hypertask-1", "name" to "Hypertask"),
        ),
        groups = mapOf(
            live("grp-1", "id" to "grp-1", "name" to "Leads", "workspace_id" to "general"),
            live("grp-2", "id" to "grp-2", "name" to "Leads", "workspace_id" to "ws-hypertask-1"),
        ),
        sessionMeta = mapOf(live("vps:claude:work", *fields)),
    )

    private fun chatIn(workspace: String?, group: String? = null) = SyncLocalState(
        workspaces = listOf(SyncLocalWorkspace("General", 0), SyncLocalWorkspace("Hypertask", 1)),
        sessions = listOf(
            SyncLocalSession(
                key = "vps:claude:work",
                workspaceName = workspace,
                groupName = group,
                pinned = false,
                muted = false,
                face = null,
                lastUsedMs = 0L,
                lastInputMs = null,
                visits = emptyList(),
                layoutOwned = false,
            ),
        ),
    )

    private fun exportedChat(previous: SyncSnapshot, local: SyncLocalState): JSONObject =
        MultibotSyncExport.snapshot(previous, local, 2_000L).sessionMeta.getValue("vps:claude:work").liveObject()!!

    @Test
    fun movingToAnotherWorkspaceClearsTheOldGroupAndStampsTheMove() {
        val previous = placed("workspace_id" to "ws-hypertask-1", "group_id" to "grp-2", "workspace_updated_at_ms" to 500L)
        val moved = exportedChat(previous, chatIn("General"))
        assertEquals("general", moved.getString("workspace_id"))
        assertFalse(moved.has("group_id"))
        assertEquals(2_000L, moved.getLong("workspace_updated_at_ms"))
    }

    @Test
    fun aMoveMadeBehindTheLastStampStillGetsANewerStamp() {
        val previous = placed("workspace_id" to "ws-hypertask-1", "workspace_updated_at_ms" to 9_000L)
        assertEquals(9_001L, exportedChat(previous, chatIn("General")).getLong("workspace_updated_at_ms"))
    }

    @Test
    fun activityAndStateUpdatesNeverTouchTheMoveStamp() {
        val local = chatIn("Hypertask").let { state ->
            state.copy(sessions = state.sessions.map {
                it.copy(
                    lastInputMs = 1_900L, visits = listOf(1_900L), muted = true, mutedExplicit = true,
                    hibernatedIndefinitely = true, lifecycleOwned = true,
                )
            })
        }
        val stamped = placed("workspace_id" to "ws-hypertask-1", "group_id" to "grp-2", "workspace_updated_at_ms" to 500L)
        val kept = exportedChat(stamped, local)
        assertEquals(500L, kept.getLong("workspace_updated_at_ms"))
        assertEquals("grp-2", kept.getString("group_id"))
        assertEquals(1_900L, kept.getLong("last_input_ms"))
        assertTrue(kept.getBoolean("muted"))
        val unstamped = exportedChat(placed("workspace_id" to "ws-hypertask-1"), local)
        assertEquals(10L, unstamped.getLong("workspace_updated_at_ms"))
        assertEquals(1_900L, unstamped.getLong("last_input_ms"))
    }

    @Test
    fun aGroupNameOnlyResolvesInsideTheTargetWorkspace() {
        val previous = placed("workspace_id" to "general")
        assertEquals("grp-2", exportedChat(previous, chatIn("Hypertask", "Leads")).getString("group_id"))
        assertEquals("grp-1", exportedChat(previous, chatIn("General", "Leads")).getString("group_id"))
        val withoutOwned = previous.copy(groups = previous.groups - "grp-2")
        assertFalse(exportedChat(withoutOwned, chatIn("Hypertask", "Leads")).has("group_id"))
    }

    @Test
    fun repairingACorruptGeneralAssignmentIsNotAMove() {
        val repaired = exportedChat(placed("workspace_id" to "general", "group_id" to "grp-2"), chatIn("Hypertask"))
        assertEquals("ws-hypertask-1", repaired.getString("workspace_id"))
        assertEquals("grp-2", repaired.getString("group_id"))
        assertEquals(10L, repaired.getLong("workspace_updated_at_ms"))
    }

    @Test
    fun seedingAnEmptyAccountLosesToAnyRealMove() {
        val seeded = exportedChat(SyncSnapshot.EMPTY, chatIn("Hypertask"))
        assertEquals("Hypertask", seeded.getString("workspace_id"))
        assertEquals(1L, seeded.getLong("workspace_updated_at_ms"))
    }

    @Test
    fun anUnchangedChatWithoutAStampIsLeftAlone() {
        val previous = placed("workspace_id" to "ws-hypertask-1")
        val exported = MultibotSyncExport.snapshot(previous, chatIn("Hypertask"), 2_000L)
        assertTrue(previous.sessionMeta.getValue("vps:claude:work").sameContent(exported.sessionMeta["vps:claude:work"]))
    }

    @Test
    fun aMoveReplacesAFolderAssignmentWithAManualOne() {
        val previous = placed("workspace_id" to "ws-hypertask-1", "workspace_source" to "folder")
        assertEquals("manual", exportedChat(previous, chatIn("General")).getString("workspace_source"))
        assertEquals("folder", exportedChat(previous, chatIn("Hypertask")).getString("workspace_source"))
    }

    private fun exportedInbox(previous: JSONObject, value: SyncInboxValue): SyncEntity = requireNotNull(
        MultibotSyncExport.snapshot(
            SyncSnapshot(inboxSplits = SyncEntity(SyncInboxValue.ID, 10, null, previous)),
            local.copy(inbox = value),
            2_000L,
        ).inboxSplits,
    )

    private fun order(entity: SyncEntity): List<String> = entity.liveObject()!!.getJSONArray("split_order").let { ids ->
        (0 until ids.length()).map(ids::getString)
    }

    @Test
    fun proactiveChoiceRoundTripsThroughExport() {
        val before = JSONObject().put("frequent", false).put("favorites", true).put("all", true)
            .put("frequent_first", false).put("general", false)
        val off = exportedInbox(before, SyncInboxValue(false, true, true, false, proactive = false))
        assertEquals(false, SyncInboxValue.read(off)!!.proactive)
        assertEquals(false, off.liveObject()!!.getBoolean("general"))
        assertEquals(2_000L, off.updatedAtMs)
        val on = exportedInbox(off.liveObject()!!, SyncInboxValue(false, true, true, false, proactive = true))
        assertEquals(true, SyncInboxValue.read(on)!!.proactive)
        assertFalse(on.liveObject()!!.has("proactive"))
    }

    @Test
    fun splitOrderKeepsProactiveWhereDesktopPutItAndAddsItAfterFavoritesWhenMissing() {
        val value = SyncInboxValue(true, true, true, false, proactive = false)
        val chosen = listOf("__proactive__", "__all__", "__starred__", "general")
        assertEquals(chosen, order(exportedInbox(JSONObject().put("split_order", JSONArray(chosen)), value)))
        val older = JSONObject().put("split_order", JSONArray(listOf("__all__", "__starred__", "ws-1", "general")))
        assertEquals(listOf("__all__", "__starred__", "__proactive__", "ws-1", "general"), order(exportedInbox(older, value)))
        assertFalse(exportedInbox(JSONObject().put("frequent", true), value).liveObject()!!.has("split_order"))
    }

    @Test
    fun anUnchangedInboxNeverRewritesAnOlderSplitOrder() {
        val older = JSONObject().put("split_order", JSONArray(listOf("__all__", "general")))
        val exported = exportedInbox(older, SyncInboxValue(true, true, true, true))
        assertEquals(10L, exported.updatedAtMs)
        assertEquals(listOf("__all__", "general"), order(exported))
    }
}
