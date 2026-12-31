package dev.multiprompt.companion.account

import dev.multiprompt.companion.AppUiState
import dev.multiprompt.companion.data.SessionReadStore
import dev.multiprompt.companion.model.HostBackend
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.TmuxSession
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncedInboxSplitsRegressionTest {

    private val now = 1_700_000_000_000L

    private val profile = HostProfile(
        id = "host-1",
        label = "Hetzner VPS",
        hostname = "vps.example",
        username = "dev",
    )

    private val mapping = mapOf(0 to profile)

    private fun chat(
        name: String,
        agent: String = "claude",
        hostId: String = "host-1",
        directory: String = "",
        workspaceName: String = "",
    ) = TmuxSession(
        hostId = hostId,
        name = name,
        windows = 1,
        attachedClients = 0,
        lastActivityEpochSeconds = 1,
        workingDirectory = directory,
        workspaceName = workspaceName,
        multibotSessionId = "session-$name",
        multibotAgent = agent,
    )

    private fun entity(id: String, value: JSONObject?, clock: Long = 10L, deletedAt: Long? = null) =
        SyncEntity(id, clock, deletedAt, value)

    private fun workspace(id: String, name: String, position: Long = 0L, folders: JSONArray? = null) =
        id to entity(
            id,
            JSONObject().put("id", id).put("name", name).put("position", position)
                .also { if (folders != null) it.put("folders", folders) },
        )

    private fun folder(path: String, host: String? = null) =
        JSONObject().put("path", path).also { if (host != null) it.put("host", host) }

    private fun sessionMeta(
        waves: String,
        workspaceId: String? = null,
        muted: Boolean? = null,
        lastInputMs: Long? = null,
        visits: List<Long> = emptyList(),
    ) = waves to entity(
        waves,
        JSONObject().apply {
            put("id", waves)
            workspaceId?.let { put("workspace_id", it) }
            muted?.let { put("muted", it) }
            lastInputMs?.let { put("last_input_ms", it) }
            if (visits.isNotEmpty()) put("frequent_visits_ms", JSONArray(visits))
        },
    )

    private fun key(name: String, hostId: String = "host-1") = SessionReadStore.key(hostId, name)

    private fun applied(
        snapshot: SyncSnapshot,
        sessions: List<TmuxSession>,
        profiles: List<HostProfile> = listOf(profile),
        hosts: Map<Int, HostProfile> = mapping,
    ) = MultibotSyncApply.apply(snapshot, profiles, null, hosts, sessions, now)

    @Test
    fun syncedChatWithoutLegacyTabLandsInItsWorkspaceFavoritesAndFrequent() {
        val snapshot = SyncSnapshot(
            workspaces = mapOf(workspace("ws-app", "App")),
            sessionMeta = mapOf(sessionMeta("hetzner vps:claude:work", "ws-app", lastInputMs = now - 1_000)),
            favorites = mapOf("hetzner vps:claude:work" to SyncEntity("hetzner vps:claude:work", 10L, null, true)),
        )
        val sessions = listOf(chat("work"))
        val result = applied(snapshot, sessions)
        assertEquals(mapOf(key("work") to "App"), result.sessionWorkspaces)
        assertEquals(setOf(key("work")), result.favoriteSessionKeys)
        assertEquals(setOf(key("work")), result.unmutedSessionKeys)
        assertEquals(mapOf(key("work") to SyncFrequentActivity(lastInputMs = now - 1_000)), result.frequentActivity)
        assertTrue(frequentSessions(sessions, null, mapping, now, result.frequentActivity).map { it.name } == listOf("work"))
    }

    @Test
    fun syncedChatWaitsForItsSessionsThenFillsEverySplitOnTheSecondApply() {
        val snapshot = SyncSnapshot(
            workspaces = mapOf(workspace("ws-app", "App")),
            sessionMeta = mapOf(sessionMeta("hetzner vps:claude:work", "ws-app", lastInputMs = now - 1_000)),
            favorites = mapOf("hetzner vps:claude:work" to SyncEntity("hetzner vps:claude:work", 10L, null, true)),
        )
        val cold = applied(snapshot, emptyList())
        assertTrue(cold.sessionWorkspaces.isEmpty())
        assertTrue(cold.favoriteSessionKeys.isEmpty())
        assertTrue(cold.frequentActivity.isEmpty())
        val warm = applied(snapshot, listOf(chat("work")))
        assertEquals(mapOf(key("work") to "App"), warm.sessionWorkspaces)
        assertEquals(setOf(key("work")), warm.favoriteSessionKeys)
        assertTrue(isFavoriteSession(chat("work"), null, mapping, warm.favoriteSessionKeys, warm.unfavoritedSessionKeys))
        assertEquals(1, frequentSessions(listOf(chat("work")), null, mapping, now, warm.frequentActivity).size)
    }

    @Test
    fun mutedSyncChatIsHiddenFromEverySplitAndNotifiesNothing() {
        val snapshot = SyncSnapshot(
            workspaces = mapOf(workspace("ws-app", "App")),
            sessionMeta = mapOf(sessionMeta("hetzner vps:claude:work", "ws-app", muted = true)),
        )
        val result = applied(snapshot, listOf(chat("work")))
        assertEquals(setOf(key("work")), result.mutedSessionKeys)
        assertTrue(result.unmutedSessionKeys.isEmpty())
        assertTrue(isMutedSession(chat("work"), null, mapping, result.mutedSessionKeys, result.unmutedSessionKeys))
        assertTrue(isHiddenAsMuted(chat("work"), null, mapping, "App", false, result.mutedSessionKeys, result.unmutedSessionKeys))
        assertFalse(isHiddenAsMuted(chat("work"), null, mapping, FAVORITES_SPLIT_ID, false, result.mutedSessionKeys, result.unmutedSessionKeys))
    }

    @Test
    fun unmutedSyncChatOverridesALegacyMutedTab() {
        val tab = AccountTab("Work", "work", 0, "App", muted = true)
        val layout = AccountLayout(revision = 1, workspaces = listOf("App"), tabs = listOf(tab))
        val snapshot = SyncSnapshot(
            workspaces = mapOf(workspace("ws-app", "App")),
            sessionMeta = mapOf(sessionMeta("hetzner vps:claude:work", "ws-app", muted = false)),
        )
        val result = MultibotSyncApply.apply(snapshot, listOf(profile), layout, mapping, listOf(chat("work")), now)
        assertFalse(isMutedSession(chat("work"), layout, mapping, result.mutedSessionKeys, result.unmutedSessionKeys))
        assertTrue(isMutedSession(chat("work"), layout, mapping))
    }

    @Test
    fun unfavoritedTombstoneHidesTheChatFromFavorites() {
        val snapshot = SyncSnapshot(
            workspaces = mapOf(workspace("ws-app", "App")),
            favorites = mapOf("hetzner vps:claude:work" to entity("hetzner vps:claude:work", null, 20L, deletedAt = 20L)),
        )
        val result = applied(snapshot, listOf(chat("work")))
        assertEquals(setOf(key("work")), result.unfavoritedSessionKeys)
        assertTrue(result.favoriteSessionKeys.isEmpty())
        assertFalse(isFavoriteSession(chat("work"), null, mapping, result.favoriteSessionKeys, result.unfavoritedSessionKeys))
    }

    @Test
    fun syncedInboxSplitsDriveTheVisibleSplitToggles() {
        val snapshot = SyncSnapshot(
            inboxSplits = entity(
                SyncInboxValue.ID,
                JSONObject().put("frequent", false).put("favorites", false).put("all", true).put("frequent_first", false),
            ),
        )
        val result = applied(snapshot, listOf(chat("work")))
        assertEquals(SyncInboxValue(frequent = false, favorites = false, all = true, frequentFirst = false), result.inboxSplits)
        val state = AppUiState(syncedInboxSplits = result.inboxSplits)
        assertFalse(state.showFrequentSplit)
        assertFalse(state.showFavoritesSplit)
        assertTrue(state.showAllSplit)
        assertFalse(state.frequentFirst)
        assertEquals(listOf(PROACTIVE_WORKSPACE_ID, null), state.visibleWorkspaceSplitIds)
    }

    @Test
    fun desktopHostLabelThatDiffersFromAndroidStillMatchesEveryChat() {
        val desktopHost = SyncHostValue("VPS", "vps.example", "dev", 22, true)
        val snapshot = SyncSnapshot(
            hosts = mapOf("VPS" to entity("VPS", desktopHost.json())),
            workspaces = mapOf(workspace("ws-app", "App")),
            sessionMeta = mapOf(sessionMeta("vps:claude:work", "ws-app", muted = true, lastInputMs = now - 1_000)),
            favorites = mapOf("vps:claude:work" to SyncEntity("vps:claude:work", 10L, null, true)),
        )
        val result = applied(snapshot, listOf(chat("work")))
        assertEquals(mapOf(key("work") to "App"), result.sessionWorkspaces)
        assertEquals(setOf(key("work")), result.favoriteSessionKeys)
        assertEquals(setOf(key("work")), result.mutedSessionKeys)
        assertEquals(setOf(key("work")), result.frequentActivity.keys)
        assertEquals("vps.example", result.hosts.single { it.id == profile.id }.hostname)
    }

    @Test
    fun unknownDesktopHostStillResolvesTheChatByItsUniqueMultibotId() {
        val unknown = HostProfile(id = "host-9", label = "Desktop Box", hostname = "other.example", username = "root", backend = HostBackend.MULTIBOT)
        val snapshot = SyncSnapshot(
            workspaces = mapOf(workspace("ws-app", "App")),
            sessionMeta = mapOf(sessionMeta("local:claude:session-work", "ws-app", lastInputMs = now - 1_000)),
            favorites = mapOf("local:claude:session-work" to SyncEntity("local:claude:session-work", 10L, null, true)),
            unreadBoundaries = mapOf(
                "local:claude:session-work" to entity(
                    "desktop box:claude:session-work",
                    JSONObject().put("last_read_ms", 5L),
                ),
            ),
        )
        val result = applied(snapshot, listOf(chat("work", hostId = "host-9")), listOf(profile, unknown), mapOf(0 to profile, 1 to unknown))
        assertEquals(mapOf(key("work", "host-9") to "App"), result.sessionWorkspaces)
        assertEquals(setOf(key("work", "host-9")), result.favoriteSessionKeys)
        assertEquals(setOf(key("work", "host-9")), result.frequentActivity.keys)
        assertTrue(key("work", "host-9") in result.unreadBoundaries)
    }

    @Test
    fun folderRoutingPicksTheLongestMatchingPathAndPrefersAHostSpecificFolder() {
        val snapshot = SyncSnapshot(
            hosts = mapOf("VPS" to entity("VPS", SyncHostValue("VPS", "vps.example", "dev", 22, true).json())),
            workspaces = mapOf(
                workspace("ws-general", "General", 0),
                workspace("ws-srv", "Server", 1, JSONArray().put(folder("/srv"))),
                workspace("ws-desktop", "Desktop Only", 2, JSONArray().put(folder("/srv/desktop-only", "VPS"))),
            ),
        )
        val sessions = listOf(
            chat("wildcard", directory = "/srv/app"),
            chat("nested", directory = "/srv/desktop-only/build"),
            chat("outside", directory = "/home/dev"),
        )
        val result = applied(snapshot, sessions)
        assertEquals("Server", result.sessionWorkspaces[key("wildcard")])
        assertEquals("Desktop Only", result.sessionWorkspaces[key("nested")])
        assertEquals("General", result.sessionWorkspaces[key("outside")])
    }

    @Test
    fun hostSpecificFolderNeverRoutesAChatFromAnotherHost() {
        val folders = JSONArray().put(folder("/srv/app", "Desktop Box"))
        val snapshot = SyncSnapshot(
            workspaces = mapOf(
                workspace("ws-general", "General", 0),
                workspace("ws-app", "App", 1, folders),
            ),
        )
        val result = applied(snapshot, listOf(chat("work", directory = "/srv/app")))
        assertEquals("General", result.sessionWorkspaces[key("work")])
    }

    @Test
    fun daemonWorkspaceHintRoutesAChatWithoutSessionMeta() {
        val snapshot = SyncSnapshot(
            workspaces = mapOf(workspace("ws-general", "General", 0), workspace("ws-design", "Design", 1)),
        )
        val result = applied(snapshot, listOf(chat("work", workspaceName = "Design")))
        assertEquals("Design", result.sessionWorkspaces[key("work")])
    }

    @Test
    fun generalCatchAllOnlySwallowsMultibotChats() {
        val legacy = TmuxSession("host-1", "plain", 1, 0, 1)
        val snapshot = SyncSnapshot(
            workspaces = mapOf(workspace("general", "General", 0), workspace("ws-app", "App", 1)),
        )
        val result = applied(snapshot, listOf(chat("work"), legacy))
        assertEquals(mapOf(key("work") to "General"), result.sessionWorkspaces)
    }

    @Test
    fun longWorkspaceNamesStillReachTheSplitListWhenTheLegacyLayoutCannotHoldThem() {
        val long = "Synced Workspace With A Long Name"
        val snapshot = SyncSnapshot(
            workspaces = mapOf(workspace("ws-long", long)),
            sessionMeta = mapOf(sessionMeta("hetzner vps:claude:work", "ws-long")),
        )
        val result = applied(snapshot, listOf(chat("work")))
        assertEquals(listOf(long), result.syncedWorkspaces)
        assertEquals(mapOf(key("work") to long), result.sessionWorkspaces)
    }

    @Test
    fun localExportSendsSyncedFavoriteMuteInputAndVisitsForAChatWithNoLegacyTab() {
        val local = MultibotLocalState.build(
            layout = null,
            profiles = listOf(profile),
            mapping = mapping,
            sessions = listOf(chat("work")),
            pinnedKeys = emptyList(),
            syncedWorkspaces = listOf("App"),
            syncedSessionWorkspaces = mapOf(key("work") to "App"),
            syncedFavorites = setOf(key("work")),
            syncedMuted = setOf(key("work")),
            syncedFrequentActivity = mapOf(key("work") to SyncFrequentActivity(1_500L, listOf(700L, 900L))),
        )
        assertEquals(setOf("hetzner vps:claude:work"), local.favorites)
        val exported = MultibotSyncExport.snapshot(SyncSnapshot.EMPTY, local, 2_000L)
        val meta = exported.sessionMeta.getValue("hetzner vps:claude:work").liveObject()!!
        assertEquals(true, meta.getBoolean("muted"))
        assertEquals(1_500L, meta.getLong("last_input_ms"))
        assertEquals(2, meta.getJSONArray("frequent_visits_ms").length())
        assertEquals(true, exported.favorites.getValue("hetzner vps:claude:work").value)
    }

    @Test
    fun localExportUnfavoritesAndKeepsDesktopFieldsAndroidDidNotTouch() {
        val remote = SyncSnapshot(
            sessionMeta = mapOf(
                "hetzner vps:claude:work" to entity(
                    "hetzner vps:claude:work",
                    JSONObject().put("favicon", "desktop-icon.png").put("color", "#fff").put("group_id", "g-desktop"),
                ),
            ),
            favorites = mapOf("hetzner vps:claude:work" to SyncEntity("hetzner vps:claude:work", 10L, null, true)),
        )
        val local = MultibotLocalState.build(
            layout = null,
            profiles = listOf(profile),
            mapping = mapping,
            sessions = listOf(chat("work")),
            pinnedKeys = emptyList(),
            syncedWorkspaces = listOf("App"),
            syncedSessionWorkspaces = mapOf(key("work") to "App"),
            syncedUnfavorited = setOf(key("work")),
        )
        assertEquals(setOf("hetzner vps:claude:work"), local.unfavorited)
        assertTrue(local.favorites.isEmpty())
        val live = remote.favorites.getValue("hetzner vps:claude:work").value
        val exported = MultibotSyncExport.snapshot(remote, local.copy(removedFavorites = setOf("hetzner vps:claude:work")), 2_000L)
        assertEquals(true, live)
        assertTrue(exported.favorites.getValue("hetzner vps:claude:work").deleted)
        val meta = exported.sessionMeta.getValue("hetzner vps:claude:work").liveObject()!!
        assertEquals("desktop-icon.png", meta.getString("favicon"))
        assertEquals("#fff", meta.getString("color"))
        assertEquals("g-desktop", meta.getString("group_id"))
        assertNull(meta.opt("last_input_ms"))
        assertNull(meta.opt("muted"))
    }

    @Test
    fun localExportUnmutesAChatThatOnlyCarriesSyncMuteState() {
        val local = MultibotLocalState.build(
            layout = null,
            profiles = listOf(profile),
            mapping = mapping,
            sessions = listOf(chat("work")),
            pinnedKeys = emptyList(),
            syncedWorkspaces = listOf("App"),
            syncedSessionWorkspaces = mapOf(key("work") to "App"),
            syncedUnmuted = setOf(key("work")),
        )
        val exported = MultibotSyncExport.snapshot(SyncSnapshot.EMPTY, local, 2_000L)
        val meta = exported.sessionMeta.getValue("hetzner vps:claude:work").liveObject()!!
        assertTrue(meta.has("muted"))
        assertFalse(meta.getBoolean("muted"))
    }

    @Test
    fun recordingInputOnAMutedChatKeepsItMuted() {
        val previous = SyncSnapshot(
            sessionMeta = mapOf(
                "hetzner vps:claude:work" to entity(
                    "hetzner vps:claude:work",
                    JSONObject().put("muted", true),
                ),
            ),
        )
        val local = MultibotLocalState.build(
            layout = null,
            profiles = listOf(profile),
            mapping = mapping,
            sessions = listOf(chat("work")),
            pinnedKeys = emptyList(),
            syncedWorkspaces = listOf("App"),
            syncedSessionWorkspaces = mapOf(key("work") to "App"),
            syncedFrequentActivity = mapOf(key("work") to SyncFrequentActivity(1_500L, listOf(700L))),
        )
        assertTrue(local.sessions.none { it.mutedExplicit })
        val exported = MultibotSyncExport.snapshot(previous, local, 2_000L)
        val meta = exported.sessionMeta.getValue("hetzner vps:claude:work").liveObject()!!
        assertTrue(meta.getBoolean("muted"))
        assertEquals(1_500L, meta.getLong("last_input_ms"))
    }

    @Test
    fun syncedFrequentActivitySurvivesALegacyTabItDoesNotOwn() {
        val tab = AccountTab("Work", "work", 0, "App", input = now - 10_000, visits = listOf(now - 20_000))
        val layout = AccountLayout(revision = 1, workspaces = listOf("App"), tabs = listOf(tab))
        val sessions = listOf(chat("work"))
        val activity = mapOf(key("work") to SyncFrequentActivity(now - 1_000, listOf(now - 2_000)))
        val result = frequentSessions(sessions, layout, mapping, now, activity)
        assertEquals(listOf("work"), result.map { it.name })
        val older = frequentSessions(sessions, layout, mapping, now, mapOf(key("work") to SyncFrequentActivity(now - 100_000)))
        assertEquals(listOf("work"), older.map { it.name })
        assertTrue(frequentSessions(sessions, layout, mapping, now + 3 * INPUT_WINDOW, activity).isEmpty())
    }

    @Test
    fun proactiveDefaultsOnForOlderPayloadsAndKeepsEveryOtherFlag() {
        val older = entity(SyncInboxValue.ID, JSONObject().put("frequent", false).put("favorites", true).put("all", true).put("frequent_first", false))
        val value = requireNotNull(SyncInboxValue.read(older))
        assertEquals(SyncInboxValue(frequent = false, favorites = true, all = true, frequentFirst = false, proactive = true), value)
        assertFalse(value.json().has("proactive"))
        assertTrue(AppUiState().showProactiveSplit)
        val off = value.with(PROACTIVE_SPLIT_SETTING, false)
        assertEquals(false, off.json().get("proactive"))
        assertEquals(off, SyncInboxValue.read(entity(SyncInboxValue.ID, off.json())))
        val result = applied(SyncSnapshot(inboxSplits = entity(SyncInboxValue.ID, off.json())), listOf(chat("work")))
        val state = AppUiState(syncedInboxSplits = result.inboxSplits)
        assertFalse(state.showProactiveSplit)
        assertFalse(PROACTIVE_WORKSPACE_ID in state.visibleWorkspaceSplitIds)
    }

    @Test
    fun theLastVisibleSplitIsKnownSoItCannotBeTurnedOff() {
        val onlyProactive = AppUiState(syncedInboxSplits = SyncInboxValue(false, false, false, false, true))
        assertTrue(onlyProactive.isLastVisibleSplit(PROACTIVE_SPLIT_SETTING))
        assertFalse(onlyProactive.isLastVisibleSplit("frequent_first"))
        assertEquals(PROACTIVE_WORKSPACE_ID, onlyProactive.fallbackSplitId)
        val withAll = AppUiState(syncedInboxSplits = SyncInboxValue(false, false, true, false, true))
        assertFalse(withAll.isLastVisibleSplit("all"))
        assertEquals(null, withAll.fallbackSplitId)
    }
}
