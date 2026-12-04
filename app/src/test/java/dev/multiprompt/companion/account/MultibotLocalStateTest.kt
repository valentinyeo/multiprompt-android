package dev.multiprompt.companion.account

import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.TmuxSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MultibotLocalStateTest {

    private val profile = HostProfile(id = "host-1", label = "vps", hostname = "host.example", username = "dev")

    private val mapping = mapOf(0 to profile)

    private val session = TmuxSession(
        hostId = "host-1",
        name = "work",
        windows = 1,
        attachedClients = 0,
        lastActivityEpochSeconds = 1,
        multibotSessionId = "session-1",
        multibotAgent = "claude",
    )

    private fun build(layout: AccountLayout?, syncedWorkspaces: List<String>) = MultibotLocalState.build(
        layout = layout,
        profiles = listOf(profile),
        mapping = mapping,
        sessions = listOf(session),
        pinnedKeys = emptyList(),
        syncedWorkspaces = syncedWorkspaces,
    )

    private fun exportedWorkspaceNames(state: SyncLocalState): List<String> =
        MultibotSyncExport.snapshot(SyncSnapshot.EMPTY, state, 10L).workspaces.values
            .mapNotNull { SyncWorkspaceValue.read(it)?.name }

    @Test
    fun exportedHostsCarryNoDeployPreferenceOfTheirOwn() {
        val state = build(null, emptyList())
        assertEquals(listOf(SyncHostValue("vps", "host.example", "dev", 22, null)), state.hosts)
        assertNull(state.hosts.single().autoDeploy)
    }

    @Test
    fun desktopWorkspacesReplaceTheLegacyLayoutOnExport() {
        val layout = AccountLayout(
            revision = 1,
            workspaces = listOf("App", "Gone"),
            tabs = listOf(AccountTab("Work", "work", 0, "App")),
        )
        val state = build(layout, listOf("App", "Design"))
        assertEquals(listOf("App", "Design"), state.workspaces.map { it.name })
        assertEquals(listOf(0L, 1L), state.workspaces.map { it.position })
        assertEquals(listOf("App", "Design"), exportedWorkspaceNames(state))
    }

    @Test
    fun legacyTabOnADeletedWorkspaceExportsNoWorkspace() {
        val layout = AccountLayout(
            revision = 1,
            workspaces = listOf("App", "Gone"),
            tabs = listOf(AccountTab("Work", "work", 0, "Gone")),
        )
        val state = build(layout, listOf("App"))
        assertNull(state.sessions.single().workspaceName)
        val exported = MultibotSyncExport.snapshot(SyncSnapshot.EMPTY, state, 10L)
        assertNull(exported.sessionMeta.getValue("vps:claude:work").liveObject()!!.opt("workspace_id"))
    }

    @Test
    fun emptyDesktopWorkspacesFallBackToTheLegacyLayout() {
        val layout = AccountLayout(
            revision = 1,
            workspaces = listOf("App", "Old"),
            tabs = listOf(AccountTab("Work", "work", 0, "Old")),
        )
        val state = build(layout, emptyList())
        assertEquals(listOf("App", "Old"), state.workspaces.map { it.name })
        assertEquals("Old", state.sessions.single().workspaceName)
        assertEquals(listOf("App", "Old"), exportedWorkspaceNames(state))
    }

    @Test
    fun desktopWorkspacesExportWithoutALegacyLayout() {
        val state = build(null, listOf("Design"))
        assertEquals(listOf("Design"), state.workspaces.map { it.name })
        assertTrue(state.sessions.isEmpty())
        assertEquals(listOf("Design"), exportedWorkspaceNames(state))
    }
}
