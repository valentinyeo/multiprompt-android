package dev.multiprompt.companion.account

import dev.multiprompt.companion.data.SessionReadStore
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.TmuxSession
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceFaviconAndArchiveSyncTest {

    private val now = 1_700_000_000_000L

    private val profile = HostProfile(
        id = "host-1",
        label = "vps",
        hostname = "vps.example",
        username = "dev",
    )

    private val mapping = mapOf(0 to profile)

    private fun chat(name: String, directory: String = "", workspaceName: String = "") = TmuxSession(
        hostId = "host-1",
        name = name,
        windows = 1,
        attachedClients = 0,
        lastActivityEpochSeconds = 1,
        workingDirectory = directory,
        workspaceName = workspaceName,
        multibotSessionId = "session-$name",
        multibotAgent = "claude",
    )

    private fun entity(id: String, value: JSONObject, clock: Long = 10L) = SyncEntity(id, clock, null, value)

    private fun workspace(id: String, name: String, position: Long = 0L, favicon: String? = null) =
        id to entity(
            id,
            JSONObject().put("id", id).put("name", name).put("position", position)
                .also { if (favicon != null) it.put("favicon", favicon) },
        )

    private fun sessionMeta(waves: String, workspaceId: String? = null, favicon: String? = null) =
        waves to entity(
            waves,
            JSONObject().apply {
                put("id", waves)
                workspaceId?.let { put("workspace_id", it) }
                favicon?.let { put("favicon", it) }
            },
        )

    private fun key(name: String) = SessionReadStore.key("host-1", name)

    private fun applied(snapshot: SyncSnapshot, sessions: List<TmuxSession>) =
        MultibotSyncApply.apply(snapshot, listOf(profile), null, mapping, sessions, now)

    @Test
    fun explicitSessionFaviconBeatsTheWorkspaceFavicon() {
        val snapshot = SyncSnapshot(
            workspaces = mapOf(workspace("ws-app", "App", favicon = "app.png")),
            sessionMeta = mapOf(sessionMeta("vps:claude:work", "ws-app", favicon = "work.png")),
        )
        val result = applied(snapshot, listOf(chat("work")))
        assertEquals("work.png", result.favicons[key("work")])
        assertEquals(mapOf("App" to "app.png"), result.workspaceFavicons)
    }

    @Test
    fun sessionWithoutItsOwnFaviconInheritsTheSyncedWorkspaceFavicon() {
        val snapshot = SyncSnapshot(
            workspaces = mapOf(workspace("ws-app", "App", favicon = "app.png")),
            sessionMeta = mapOf(sessionMeta("vps:claude:work", "ws-app")),
        )
        val result = applied(snapshot, listOf(chat("work")))
        assertEquals(mapOf(key("work") to "App"), result.sessionWorkspaces)
        assertEquals("app.png", result.favicons[key("work")])
    }

    @Test
    fun folderRoutedSessionInheritsItsWorkspaceFavicon() {
        val folders = org.json.JSONArray().put(JSONObject().put("path", "/srv/app"))
        val snapshot = SyncSnapshot(
            workspaces = mapOf(
                workspace("ws-general", "General"),
                "ws-srv" to entity(
                    "ws-srv",
                    JSONObject().put("id", "ws-srv").put("name", "Server").put("position", 1)
                        .put("favicon", "server.png").put("folders", folders),
                ),
            ),
        )
        val result = applied(snapshot, listOf(chat("work", directory = "/srv/app")))
        assertEquals("Server", result.sessionWorkspaces[key("work")])
        assertEquals("server.png", result.favicons[key("work")])
    }

    @Test
    fun sessionWithNoSyncedWorkspaceMetaInheritsTheGeneralFavicon() {
        val snapshot = SyncSnapshot(
            workspaces = mapOf(
                workspace("general", "General", favicon = "general.png"),
                workspace("ws-app", "App", position = 1, favicon = "app.png"),
            ),
        )
        val result = applied(snapshot, listOf(chat("work", directory = "/home/dev")))
        assertEquals("General", result.sessionWorkspaces[key("work")])
        assertEquals("general.png", result.favicons[key("work")])
    }

    @Test
    fun sessionInAWorkspaceWithoutAFaviconGetsNoInventedIcon() {
        val snapshot = SyncSnapshot(
            workspaces = mapOf(workspace("ws-app", "App"), workspace("ws-ops", "Ops", 1, favicon = "ops.png")),
            sessionMeta = mapOf(sessionMeta("vps:claude:work", "ws-app")),
        )
        val result = applied(snapshot, listOf(chat("work")))
        assertNull(result.favicons[key("work")])
        assertEquals(mapOf("Ops" to "ops.png"), result.workspaceFavicons)
    }

    @Test
    fun archivedWorkspaceExportsTheFlagWithoutClobberingDesktopFields() {
        val remote = SyncSnapshot(
            workspaces = mapOf(
                "ws-app" to SyncEntity(
                    "ws-app",
                    10,
                    null,
                    JSONObject().put("id", "ws-app").put("name", "App").put("position", 0)
                        .put("color", "#fff").put("favicon", "app.png").put("archived", false)
                        .put("snoozed", true).put("snoozed_until_ms", 8_000L)
                        .put("folders", org.json.JSONArray().put(JSONObject().put("path", "/srv/app")))
                        .put("last_active_session", "vps:claude:work"),
                ),
            ),
        )
        val local = SyncLocalState(workspaces = listOf(SyncLocalWorkspace("App", 0, archived = true)))
        val value = MultibotSyncExport.snapshot(remote, local, 2_000L).workspaces.getValue("ws-app").liveObject()!!
        assertEquals(true, value.getBoolean("archived"))
        assertEquals("#fff", value.getString("color"))
        assertEquals("app.png", value.getString("favicon"))
        assertEquals("/srv/app", value.getJSONArray("folders").getJSONObject(0).getString("path"))
        assertEquals("vps:claude:work", value.getString("last_active_session"))
        assertEquals(true, value.getBoolean("snoozed"))
        assertEquals(8_000L, value.getLong("snoozed_until_ms"))
        assertTrue(SyncWorkspaceValue.read(SyncEntity("ws-app", 2_000L, null, value))!!.archived)
    }

    @Test
    fun restoredWorkspaceExportsTheFlagAndClearsSnooze() {
        val remote = SyncSnapshot(
            workspaces = mapOf(
                "ws-app" to SyncEntity(
                    "ws-app",
                    10,
                    null,
                    JSONObject().put("id", "ws-app").put("name", "App").put("position", 0)
                        .put("archived", true).put("snoozed", true).put("snoozed_until_ms", 8_000L)
                        .put("color", "#fff"),
                ),
            ),
        )
        val local = SyncLocalState(workspaces = listOf(SyncLocalWorkspace("App", 0, archived = false)))
        val value = MultibotSyncExport.snapshot(remote, local, 2_000L).workspaces.getValue("ws-app").liveObject()!!
        assertEquals(false, value.getBoolean("archived"))
        assertEquals(false, value.getBoolean("snoozed"))
        assertFalse(value.has("snoozed_until_ms"))
        assertEquals("#fff", value.getString("color"))
        val parsed = SyncWorkspaceValue.read(SyncEntity("ws-app", 2_000L, null, value))!!
        assertFalse(parsed.archived)
        assertFalse(parsed.snoozed)
        assertFalse(parsed.isHiddenAt(now))
    }

    @Test
    fun untouchedWorkspaceKeepsDesktopsArchivedFlag() {
        val remote = SyncSnapshot(
            workspaces = mapOf(
                "ws-app" to SyncEntity(
                    "ws-app",
                    10,
                    null,
                    JSONObject().put("id", "ws-app").put("name", "App").put("position", 0)
                        .put("archived", true).put("snoozed_until_ms", 8_000L),
                ),
            ),
        )
        val local = SyncLocalState(workspaces = listOf(SyncLocalWorkspace("App", 0, archived = null)))
        val entity = MultibotSyncExport.snapshot(remote, local, 2_000L).workspaces.getValue("ws-app")
        val value = entity.liveObject()!!
        assertEquals(true, value.getBoolean("archived"))
        assertEquals(8_000L, value.getLong("snoozed_until_ms"))
        assertEquals(10L, entity.updatedAtMs)
        assertTrue(remote.workspaces.getValue("ws-app").sameContent(entity))
    }

    @Test
    fun localArchiveChoiceReachesTheExportAndSettlesOnceDesktopAgrees() {
        val snapshot = SyncSnapshot(
            workspaces = mapOf(workspace("ws-app", "App"), workspace("ws-ops", "Ops", 1)),
            sessionMeta = mapOf(sessionMeta("vps:claude:work", "ws-app")),
        )
        val sessions = listOf(chat("work"))
        val archived = MultibotLocalState.build(
            layout = null,
            profiles = listOf(profile),
            mapping = mapping,
            sessions = sessions,
            pinnedKeys = emptyList(),
            syncedWorkspaces = listOf("App", "Ops"),
            syncedSessionWorkspaces = mapOf(key("work") to "App"),
            workspaceArchiveChoices = mapOf("App" to true),
        )
        val exported = MultibotSyncExport.snapshot(snapshot, archived, 2_000L)
        assertEquals(true, SyncWorkspaceValue.read(exported.workspaces.getValue("ws-app"))!!.archived)
        assertNull(exported.workspaces.getValue("ws-ops").liveObject()!!.opt("archived"))

        val restored = MultibotLocalState.build(
            layout = null,
            profiles = listOf(profile),
            mapping = mapping,
            sessions = sessions,
            pinnedKeys = emptyList(),
            syncedWorkspaces = listOf("App", "Ops"),
            syncedSessionWorkspaces = mapOf(key("work") to "App"),
            workspaceArchiveChoices = mapOf("App" to false),
        )
        val restoredExport = MultibotSyncExport.snapshot(exported, restored, 3_000L)
        assertEquals(false, SyncWorkspaceValue.read(restoredExport.workspaces.getValue("ws-app"))!!.archived)
    }

    @Test
    fun workspaceWithoutALocalChoiceStaysUntouched() {
        val state = MultibotLocalState.build(
            layout = null,
            profiles = listOf(profile),
            mapping = mapping,
            sessions = listOf(chat("work")),
            pinnedKeys = emptyList(),
            syncedWorkspaces = listOf("App", "Empty"),
            syncedSessionWorkspaces = mapOf(key("work") to "App"),
        )
        assertNull(state.workspaces.single { it.name == "Empty" }.archived)
        assertNull(state.workspaces.single { it.name == "App" }.archived)
        assertNull(MultibotSyncExport.snapshot(SyncSnapshot.EMPTY, state, 1_000L).workspaces.getValue("App").liveObject()!!.opt("archived"))
    }
}
