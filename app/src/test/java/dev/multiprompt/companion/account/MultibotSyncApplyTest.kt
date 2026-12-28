package dev.multiprompt.companion.account

import dev.multiprompt.companion.data.SessionReadStore
import dev.multiprompt.companion.model.HostBackend
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.LauncherFolderRule
import dev.multiprompt.companion.model.TmuxSession
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MultibotSyncApplyTest {

    private val profile = HostProfile(
        id = "host-1",
        label = "vps",
        hostname = "host.example",
        username = "dev",
        keySecretId = "host_key_host-1",
        passphraseSecretId = "passphrase_host-1",
        hostKeyType = "ssh-ed25519",
        hostKeyFingerprint = "SHA256:pinned",
        hostKeys = listOf("ssh-ed25519 AAAAC3Nza"),
    )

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

    private fun entity(id: String, clock: Long, value: JSONObject?) = SyncEntity(id, clock, null, value)

    private val layout = AccountLayout(
        revision = 1,
        workspaces = listOf("Old"),
        tabs = listOf(AccountTab("Work", "work", 0, "Old")),
    )

    @Test
    fun hostMetadataMergesWithoutTouchingLocalAuthentication() {
        val merged = MultibotSyncApply.mergeHosts(
            listOf(profile),
            listOf(SyncHostValue("Renamed", "host.example", "dev", 22, true)),
        )
        val host = merged.single()
        assertEquals("Renamed", host.label)
        assertEquals("host_key_host-1", host.keySecretId)
        assertEquals("passphrase_host-1", host.passphraseSecretId)
        assertEquals(listOf("ssh-ed25519 AAAAC3Nza"), host.hostKeys)
        assertEquals("SHA256:pinned", host.hostKeyFingerprint)
    }

    @Test
    fun endpointMoveClearsPinnedKeysButKeepsTheSecretReference() {
        val merged = MultibotSyncApply.mergeHosts(
            listOf(profile),
            listOf(SyncHostValue("vps", "host.example", "dev", 2222, false)),
        )
        val host = merged.single()
        assertEquals(2222, host.port)
        assertNull(host.hostKeyType)
        assertNull(host.hostKeyFingerprint)
        assertTrue(host.hostKeys.isEmpty())
        assertEquals("host_key_host-1", host.keySecretId)
        assertEquals("passphrase_host-1", host.passphraseSecretId)
    }

    @Test
    fun newDesktopHostGetsItsOwnProfileWithoutBorrowingAnotherSecret() {
        val merged = MultibotSyncApply.mergeHosts(
            listOf(profile),
            listOf(SyncHostValue("fresh", "fresh.example", "dev", 22, true)),
        )
        val added = merged.first { it.label == "fresh" }
        assertNotEquals(profile.id, added.id)
        assertNotEquals(profile.keySecretId, added.keySecretId)
        assertEquals("fresh.example", added.hostname)
    }

    @Test
    fun retiredHostsAreNeverResurrected() {
        val merged = MultibotSyncApply.mergeHosts(
            emptyList(),
            listOf(SyncHostValue("old", "157.173.109.227", "dev", 22, false)),
        )
        assertTrue(merged.isEmpty())
    }

    @Test
    fun layoutGainsWorkspaceGroupFavoriteAndInboxSettings() {
        val merged = SyncSnapshot(
            workspaces = mapOf("ws1" to entity("ws1", 10, JSONObject().put("id", "ws1").put("name", "App").put("position", 0))),
            groups = mapOf("g1" to entity("g1", 10, JSONObject().put("id", "g1").put("name", "Backlog").put("workspace_id", "ws1"))),
            sessionMeta = mapOf(
                "vps:claude:work" to entity(
                    "vps:claude:work",
                    10,
                    JSONObject().put("workspace_id", "ws1").put("group_id", "g1").put("face", 4)
                        .put("last_input_ms", 1_500).put("muted", true),
                ),
            ),
            favorites = mapOf("vps:claude:work" to SyncEntity("vps:claude:work", 10, null, true)),
            inboxSplits = entity(
                SyncInboxValue.ID,
                10,
                JSONObject().put("frequent", false).put("favorites", true).put("all", true).put("frequent_first", false),
            ),
        )
        val applied = MultibotSyncApply.apply(merged, listOf(profile), layout, mapping, listOf(session))
        val appliedLayout = applied.layout!!
        val tab = appliedLayout.tabs.single()
        assertEquals("App", tab.workspace)
        assertEquals("Backlog", tab.group)
        assertEquals(true, tab.favorite)
        assertEquals(4, tab.face)
        assertEquals(1_500L, tab.input)
        assertEquals(true, tab.muted)
        assertTrue(appliedLayout.workspaces.contains("App"))
        assertEquals(false, appliedLayout.settings!!["frequent"])
        assertEquals(false, appliedLayout.settings["frequent_first"])
        assertEquals(listOf("Backlog"), appliedLayout.groupOrder)
    }

    @Test
    fun faviconAndPinsMapOntoAndroidSessionKeys() {
        val merged = SyncSnapshot(
            sessionMeta = mapOf(
                "vps:claude:work" to entity(
                    "vps:claude:work",
                    10,
                    JSONObject().put("favicon", "icon.png").put("pinned", true),
                ),
            ),
            faviconHashes = mapOf("icon.png" to "a".repeat(64)),
        )
        val applied = MultibotSyncApply.apply(merged, listOf(profile), layout, mapping, listOf(session))
        val key = SessionReadStore.key("host-1", "work")
        assertEquals("icon.png", applied.favicons[key])
        assertEquals(true, applied.pins[key])
        assertEquals("a".repeat(64), applied.faviconHashes.getValue("icon.png"))
    }

    @Test
    fun favoriteTombstoneUnfavoritesTheSession() {
        val merged = SyncSnapshot(
            favorites = mapOf("vps:claude:work" to SyncEntity("vps:claude:work", 10, 10, null)),
            sessionMeta = mapOf("vps:claude:work" to entity("vps:claude:work", 10, JSONObject())),
        )
        val starred = layout.copy(tabs = listOf(AccountTab("Work", "work", 0, "Old", favorite = true)))
        val applied = MultibotSyncApply.apply(merged, listOf(profile), starred, mapping, listOf(session))
        assertEquals(false, applied.layout!!.tabs.single().favorite)
    }

    @Test
    fun malformedWorkspaceNamesNeverBreakTheLayout() {
        val long = "x".repeat(40)
        val merged = SyncSnapshot(
            workspaces = mapOf("ws" to entity("ws", 10, JSONObject().put("id", "ws").put("name", long).put("position", 0))),
        )
        val applied = MultibotSyncApply.apply(merged, listOf(profile), layout, mapping, listOf(session))
        assertNotNull(applied.layout)
        assertFalse(applied.layout!!.workspaces.contains(long))
    }

    @Test
    fun desktopDeletedWorkspaceIsDroppedAndNeverResurrectedOnTheNextExport() {
        val general = entity("default", 10, JSONObject().put("id", "default").put("name", "General").put("position", 0))
        val journal = SyncSnapshot(
            workspaces = mapOf(
                "default" to general,
                "ws-other" to entity("ws-other", 10, JSONObject().put("id", "ws-other").put("name", "Other").put("position", 1)),
            ),
            sessionMeta = mapOf(
                "vps:claude:work" to entity(
                    "vps:claude:work",
                    10,
                    JSONObject().put("workspace_id", "ws-other").put("muted", false).put("last_used_ms", 0),
                ),
            ),
        )
        val remote = SyncSnapshot(
            workspaces = mapOf("default" to general, "ws-other" to SyncEntity("ws-other", 20, 20, null)),
            sessionMeta = mapOf(
                "vps:claude:work" to entity(
                    "vps:claude:work",
                    20,
                    JSONObject().put("workspace_id", "default").put("muted", false).put("last_used_ms", 0),
                ),
            ),
        )
        val local = AccountLayout(
            revision = 1,
            workspaces = listOf("General", "Other"),
            tabs = listOf(AccountTab("Work", "work", 0, "Other")),
            workspaceColors = mapOf("Other" to 3),
        )
        val desired = MultibotSyncExport.snapshot(
            journal,
            MultibotLocalState.build(local, listOf(profile), mapping, listOf(session), emptyList()),
            30,
        )
        val merged = MultibotSyncMerge.merge(desired, remote)
        assertTrue(merged.workspaces.getValue("ws-other").deleted)

        val applied = MultibotSyncApply.apply(merged, listOf(profile), local, mapping, listOf(session)).layout!!
        assertEquals(listOf("General"), applied.workspaces)
        assertEquals("General", applied.tabs.single().workspace)
        assertFalse("Other" in applied.workspaceColors)

        val next = MultibotSyncExport.snapshot(
            merged,
            MultibotLocalState.build(applied, listOf(profile), mapping, listOf(session), emptyList()),
            40,
        )
        assertTrue(next.workspaces.getValue("ws-other").deleted)
        assertTrue(next.workspaces.values.none { SyncWorkspaceValue.read(it)?.name == "Other" })
        assertEquals("default", next.sessionMeta.getValue("vps:claude:work").liveObject()!!.optString("workspace_id"))
    }

    @Test
    fun orphanTabOfDeletedColoredWorkspaceMovesToGeneral() {
        val merged = SyncSnapshot(
            workspaces = mapOf(
                "ws-design" to entity("ws-design", 10, JSONObject().put("id", "ws-design").put("name", "Design").put("position", 0)),
                "ws-general" to entity("ws-general", 10, JSONObject().put("id", "ws-general").put("name", "General").put("position", 1)),
                "ws-gone" to SyncEntity("ws-gone", 20, 20, null),
            ),
        )
        val local = AccountLayout(
            revision = 1,
            workspaces = listOf("Design", "General", "Gone"),
            tabs = listOf(AccountTab("Work", "work", 0, "Gone")),
            workspaceColors = mapOf("Design" to 1, "Gone" to 2),
        )
        val applied = MultibotSyncApply.apply(merged, listOf(profile), local, mapping, listOf(session)).layout!!
        assertEquals(listOf("Design", "General"), applied.workspaces)
        assertEquals("General", applied.tabs.single().workspace)
        assertEquals(mapOf("Design" to 1), applied.workspaceColors)
        assertEquals(applied, applied.validate())
    }

    @Test
    fun noLayoutMeansNoTabChangesButHostsAndIconsStillResolve() {
        val merged = SyncSnapshot(
            hosts = mapOf("vps" to entity("vps", 10, JSONObject().put("label", "vps").put("hostname", "host.example").put("user", "dev").put("port", 22).put("auto_deploy", true))),
            sessionMeta = mapOf("vps:claude:work" to entity("vps:claude:work", 10, JSONObject().put("favicon", "icon.png"))),
        )
        val applied = MultibotSyncApply.apply(merged, listOf(profile), null, mapping, listOf(session))
        assertNull(applied.layout)
        assertEquals("icon.png", applied.favicons[SessionReadStore.key("host-1", "work")])
        assertEquals("host.example", applied.hosts.single().hostname)
    }

    @Test
    fun launcherFolderRulesResolveHostLabelsToHostIds() {
        val other = profile.copy(id = "host-2", label = "Hetzner", hostname = "other.example")
        val folders = org.json.JSONArray()
            .put(JSONObject().put("path", "/srv/app").put("host", "Desktop Box"))
            .put(JSONObject().put("path", "/srv/shared"))
            .put(JSONObject().put("path", "/srv/lost").put("host", "gone"))
        val snapshot = SyncSnapshot(
            hosts = mapOf("box" to entity("box", 10, JSONObject().put("label", "Desktop Box").put("hostname", "host.example").put("user", "dev").put("port", 22).put("auto_deploy", true))),
            workspaces = mapOf(
                workspace("general", "Home") { put("folders", folders) },
                workspace("ws-app", "App") { put("folders", folders) },
            ),
        )
        assertEquals(
            listOf(
                LauncherFolderRule("App", "host-1", "/srv/app", true),
                LauncherFolderRule("App", "host-1", "/srv/shared", false),
                LauncherFolderRule("App", "host-2", "/srv/shared", false),
            ),
            MultibotSyncApply.launcherFolderRules(snapshot, listOf(profile, other)),
        )
        assertEquals("Home", MultibotSyncApply.generalWorkspaceName(snapshot))
    }

    @Test
    fun explicitSessionWorkspacesCarryOnlyDesktopAssignmentsNotDisplayFallbacks() {
        val folders = org.json.JSONArray().put(JSONObject().put("path", "/srv/app"))
        val merged = SyncSnapshot(
            workspaces = mapOf(
                workspace("ws-general", "General") { put("position", 1) },
                workspace("ws-app", "App") { put("folders", folders) },
            ),
            sessionMeta = mapOf(
                "vps:claude:work" to entity("vps:claude:work", 10, JSONObject().put("workspace_id", "ws-app")),
            ),
        )
        val folderRouted = session.copy(name = "routed", multibotSessionId = "session-2", workingDirectory = "/srv/app")
        val general = session.copy(name = "general", multibotSessionId = "session-3")
        val applied = MultibotSyncApply.apply(merged, listOf(profile), layout, mapping, listOf(session, folderRouted, general))
        assertEquals(
            mapOf(SessionReadStore.key("host-1", "work") to "App"),
            applied.explicitSessionWorkspaces,
        )
        assertEquals(
            mapOf(
                SessionReadStore.key("host-1", "work") to "App",
                SessionReadStore.key("host-1", "routed") to "App",
                SessionReadStore.key("host-1", "general") to "General",
            ),
            applied.sessionWorkspaces,
        )
    }

    private val now = 1_000_000L

    private fun hibernatedKeys(meta: JSONObject): Set<String> = MultibotSyncApply.apply(
        SyncSnapshot(sessionMeta = mapOf("vps:claude:work" to entity("vps:claude:work", 10, meta))),
        listOf(profile),
        layout,
        mapping,
        listOf(session),
        now,
    ).hibernatedSessionKeys

    @Test
    fun chatHibernatedIndefinitelyOnDesktopIsHibernatedOnAndroid() {
        assertEquals(
            setOf(SessionReadStore.key("host-1", "work")),
            hibernatedKeys(JSONObject().put("hibernated_indefinitely", true)),
        )
    }

    @Test
    fun chatHibernatedUntilALaterTimeStaysHibernatedUntilThen() {
        assertEquals(
            setOf(SessionReadStore.key("host-1", "work")),
            hibernatedKeys(JSONObject().put("remind_at_ms", now + 60_000)),
        )
    }

    @Test
    fun chatWhoseTimedHibernateHasPassedIsAwake() {
        assertEquals(emptySet<String>(), hibernatedKeys(JSONObject().put("remind_at_ms", now)))
        assertEquals(emptySet<String>(), hibernatedKeys(JSONObject().put("remind_at_ms", now - 1)))
    }

    @Test
    fun chatWokenOnDesktopIsAwake() {
        assertEquals(emptySet<String>(), hibernatedKeys(JSONObject().put("hibernated_indefinitely", false)))
        assertEquals(emptySet<String>(), hibernatedKeys(JSONObject()))
    }

    private fun workspace(id: String, name: String, extra: JSONObject.() -> Unit = {}) =
        id to entity(id, 10, JSONObject().put("id", id).put("name", name).put("position", 0).apply(extra))

    @Test
    fun snoozedAndArchivedDesktopWorkspacesAreHiddenAndWokenOnesAreNot() {
        val merged = SyncSnapshot(
            workspaces = mapOf(
                workspace("ws-forever", "Forever") { put("snoozed", true) },
                workspace("ws-timed", "Timed") { put("snoozed", true).put("snoozed_until_ms", now + 60_000) },
                workspace("ws-expired", "Expired") { put("snoozed", true).put("snoozed_until_ms", now) },
                workspace("ws-woken", "Woken") { put("snoozed", false).put("snoozed_until_ms", now + 60_000) },
                workspace("ws-archived", "Archived") { put("archived", true) },
                workspace("ws-plain", "Plain"),
            ),
        )
        val applied = MultibotSyncApply.apply(merged, listOf(profile), layout, mapping, listOf(session), now)
        assertEquals(setOf("Forever", "Timed", "Archived"), applied.hiddenWorkspaces)
        assertEquals(setOf("Forever", "Timed", "Expired", "Woken", "Archived", "Plain"), applied.syncedWorkspaceNames)
    }

    @Test
    fun timedWorkspaceSnoozeEndsOnItsOwn() {
        val merged = SyncSnapshot(
            workspaces = mapOf(workspace("ws-timed", "Timed") { put("snoozed", true).put("snoozed_until_ms", now + 60_000) }),
        )
        val before = MultibotSyncApply.apply(merged, listOf(profile), layout, mapping, listOf(session), now)
        val after = MultibotSyncApply.apply(merged, listOf(profile), layout, mapping, listOf(session), now + 60_000)
        assertEquals(setOf("Timed"), before.hiddenWorkspaces)
        assertEquals(emptySet<String>(), after.hiddenWorkspaces)
        assertEquals(setOf("Timed"), after.syncedWorkspaceNames)
    }

    @Test
    fun deletedOrInvalidWorkspacesAreNeitherSyncedNorHidden() {
        val merged = SyncSnapshot(
            workspaces = mapOf(
                "ws-gone" to SyncEntity("ws-gone", 20, 20, null),
                workspace("ws-long", "x".repeat(129)) { put("snoozed", true) },
            ),
        )
        val applied = MultibotSyncApply.apply(merged, listOf(profile), layout, mapping, listOf(session), now)
        assertEquals(emptySet<String>(), applied.hiddenWorkspaces)
        assertEquals(emptySet<String>(), applied.syncedWorkspaceNames)
    }

    @Test
    fun deletedWorkspaceLeavesNoSyncedNameOrSessionAssignment() {
        val merged = SyncSnapshot(
            workspaces = mapOf(
                "ws-gone" to SyncEntity("ws-gone", 20, 20, null),
                workspace("ws-app", "App"),
            ),
            sessionMeta = mapOf(
                "vps:claude:work" to entity("vps:claude:work", 20, JSONObject().put("workspace_id", "ws-gone")),
            ),
        )
        val applied = MultibotSyncApply.apply(merged, listOf(profile), layout, mapping, listOf(session), now)
        assertEquals(listOf("App"), applied.syncedWorkspaces)
        assertTrue(applied.sessionWorkspaces.isEmpty())
    }

    private val fourth = HostProfile(
        id = "host-4",
        label = "Fourth",
        hostname = "fourth.example",
        username = "dev",
        backend = HostBackend.MULTIBOT,
        backendPinned = true,
    )

    private val later = TmuxSession(
        hostId = "host-4",
        name = "later",
        windows = 1,
        attachedClients = 0,
        lastActivityEpochSeconds = 2,
        multibotSessionId = "session-4",
        multibotAgent = "claude",
    )

    @Test
    fun mixedCaseHostLabelMatchesDesktopsCanonicalKey() {
        val mixed = profile.copy(label = "Hetzner")
        assertEquals("hetzner:claude:work", MultibotSyncKeys.canonical("Hetzner", session))
        val merged = SyncSnapshot(
            sessionMeta = mapOf(
                "hetzner:claude:work" to entity(
                    "hetzner:claude:work",
                    10,
                    JSONObject().put("favicon", "icon.png").put("pinned", true),
                ),
            ),
        )
        val applied = MultibotSyncApply.apply(merged, listOf(mixed), layout, mapOf(0 to mixed), listOf(session))
        val key = SessionReadStore.key("host-1", "work")
        assertEquals("icon.png", applied.favicons[key])
        assertEquals(true, applied.pins[key])
    }

    @Test
    fun multibotSessionOnAHostOutsideTheLegacySlotsTakesDesktopState() {
        val merged = SyncSnapshot(
            workspaces = mapOf(
                "ws-app" to entity("ws-app", 10, JSONObject().put("id", "ws-app").put("name", "App").put("position", 0)),
            ),
            sessionMeta = mapOf(
                "fourth:claude:later" to entity(
                    "fourth:claude:later",
                    10,
                    JSONObject().put("workspace_id", "ws-app").put("favicon", "later.png").put("pinned", true)
                        .put("hibernated_indefinitely", true),
                ),
            ),
            unreadBoundaries = mapOf(
                "fourth:claude:later" to entity(
                    "fourth:claude:later",
                    10,
                    JSONObject().put("last_read_assistant_id", "m3").put("last_read_ms", 1_700_000_000_000L),
                ),
            ),
        )
        val applied = MultibotSyncApply.apply(merged, listOf(profile, fourth), layout, mapping, listOf(session, later))
        val key = SessionReadStore.key("host-4", "later")
        assertEquals("App", applied.sessionWorkspaces[key])
        assertEquals("later.png", applied.favicons[key])
        assertEquals(true, applied.pins[key])
        assertTrue(key in applied.hibernatedSessionKeys)
        assertTrue(key in applied.unreadBoundaries)
    }

    @Test
    fun multibotSessionOutsideLegacyTabsStillGetsItsDesktopWorkspace() {
        val merged = SyncSnapshot(
            workspaces = mapOf(
                "ws-design" to entity("ws-design", 10, JSONObject().put("id", "ws-design").put("name", "Design").put("position", 0)),
            ),
            sessionMeta = mapOf(
                "vps:claude:work" to entity("vps:claude:work", 10, JSONObject().put("workspace_id", "ws-design")),
                "fourth:claude:later" to entity("fourth:claude:later", 10, JSONObject().put("workspace_id", "ws-design")),
            ),
        )
        val applied = MultibotSyncApply.apply(merged, listOf(profile, fourth), layout, mapping, listOf(session, later))
        assertEquals(
            mapOf(
                SessionReadStore.key("host-1", "work") to "Design",
                SessionReadStore.key("host-4", "later") to "Design",
            ),
            applied.sessionWorkspaces,
        )
        assertEquals("Design", applied.layout!!.tabs.single().workspace)
    }

    @Test
    fun everySyncedWorkspaceSurvivesInDesktopPositionOrder() {
        val merged = SyncSnapshot(
            workspaces = (0 until 12).associate { index ->
                val id = "ws-$index"
                id to entity(id, 10, JSONObject().put("id", id).put("name", "Space ${11 - index}").put("position", index))
            },
        )
        val applied = MultibotSyncApply.apply(merged, listOf(profile), layout, mapping, listOf(session))
        assertEquals((0 until 12).map { "Space ${11 - it}" }, applied.syncedWorkspaces)
        assertEquals(applied.syncedWorkspaces.toSet(), applied.syncedWorkspaceNames)
        assertEquals(9, applied.layout!!.workspaces.size)
    }

    @Test
    fun corruptGeneralAssignmentShowsInTheGroupsWorkspace() {
        val merged = SyncSnapshot(
            workspaces = mapOf(workspace("general", "General") {}, workspace("ws-hypertask-1", "Hypertask") {}),
            groups = mapOf(
                "grp-2" to entity(
                    "grp-2", 10,
                    JSONObject().put("id", "grp-2").put("name", "Leads").put("workspace_id", "ws-hypertask-1"),
                ),
            ),
            sessionMeta = mapOf(
                "vps:claude:work" to entity(
                    "vps:claude:work", 10,
                    JSONObject().put("workspace_id", "general").put("group_id", "grp-2"),
                ),
            ),
        )
        val applied = MultibotSyncApply.apply(merged, listOf(profile), layout, mapping, listOf(session))
        val expected = mapOf(SessionReadStore.key("host-1", "work") to "Hypertask")
        assertEquals(expected, applied.explicitSessionWorkspaces)
        assertEquals(expected, applied.sessionWorkspaces)
    }

    @Test
    fun aFallbackGeneralChatIsNeverExportedAsAGeneralAssignment() {
        val merged = SyncSnapshot(
            workspaces = mapOf(workspace("general", "General") {}),
            sessionMeta = mapOf("vps:claude:work" to entity("vps:claude:work", 10, JSONObject().put("last_input_ms", 5L))),
        )
        val applied = MultibotSyncApply.apply(merged, listOf(profile), layout, mapping, listOf(session))
        val key = SessionReadStore.key("host-1", "work")
        assertEquals("General", applied.sessionWorkspaces[key])
        assertFalse(key in applied.explicitSessionWorkspaces)
        val local = MultibotLocalState.build(
            layout = layout,
            profiles = listOf(profile),
            mapping = mapping,
            sessions = listOf(session),
            pinnedKeys = emptyList(),
            syncedWorkspaces = applied.syncedWorkspaces,
            syncedSessionWorkspaces = applied.explicitSessionWorkspaces,
            syncedFrequentActivity = mapOf(key to SyncFrequentActivity(9L, listOf(9L))),
            multibotSynced = true,
        )
        val value = MultibotSyncExport.snapshot(merged, local, 20L).sessionMeta.getValue("vps:claude:work").liveObject()!!
        assertEquals(9L, value.getLong("last_input_ms"))
        assertFalse(value.has("workspace_id"))
        assertEquals(10L, value.getLong("workspace_updated_at_ms"))
    }
}
