package dev.multiprompt.companion.account

import dev.multiprompt.companion.AppUiState
import dev.multiprompt.companion.data.SessionReadStore
import dev.multiprompt.companion.model.HostBackend
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.TmuxSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.json.JSONObject

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class AccountSplitParityTest {
    private val host = HostProfile("v", "Hetzner", "vps", username = "valentin", keySecretId = "key")
    private val mapping = mapOf(0 to host)
    private val live = TmuxSession(host.id, "live-one", 2, 0, 5)
    private val liveTab = AccountTab("Live one", "live-one", 0, "Work", favorite = true)
    private val goneTab = AccountTab("Gone one", "gone-one", 0, "Work", favorite = true)
    private val unmappedTab = AccountTab("Elsewhere", "elsewhere", 1, "Work", favorite = true)
    private val layout = AccountLayout(1, listOf("Work"), listOf(liveTab, goneTab, unmappedTab))

    @Test fun everyMappedAccountTabIsListedEvenWithoutALiveSession() {
        val listed = AccountHostMap.withAccountSessions(listOf(live), layout, mapping)
        assertEquals(listOf("live-one", "gone-one"), listed.map { it.name })
        assertEquals(live.copy(accountName = liveTab.name, workspaceName = "Work"), listed.first())
        assertEquals("Gone one", listed.last().accountName)
    }

    @Test fun accountFavoritesWithoutALiveSessionAppearInTheFavoritesSplit() {
        val listed = AccountHostMap.withAccountSessions(listOf(live), layout, mapping)
        assertEquals(listOf("live-one", "gone-one"), listed.filter { isFavoriteSession(it, layout, mapping) }.map { it.name })
    }

    @Test fun placeholdersJoinTheirAccountWorkspace() {
        val assignments = AccountHostMap.workspaceAssignments(listOf(live), layout, mapping)
        assertEquals("Work", assignments[SessionReadStore.key(host.id, "gone-one")])
        assertEquals("Work", assignments[SessionReadStore.key(host.id, "live-one")])
    }

    @Test fun liveCaseDifferenceDoesNotDuplicateTheRow() {
        val listed = AccountHostMap.withAccountSessions(listOf(live.copy(name = "LIVE-ONE")), layout, mapping)
        assertEquals(listOf("LIVE-ONE", "gone-one"), listed.map { it.name })
    }

    @Test fun renamedAccountSessionUsesOneNameInInboxReaderAndPersistedLayout() {
        val inventory = listOf(live.copy(title = "Old agent title", windowName = "old-window"))
        val renamed = layout.renameTab(liveTab.identity, "Renamed session")
        val restored = AccountLayout.parse(JSONObject(renamed.json().toString()))
        for (current in listOf(renamed, restored)) {
            val state = AppUiState(sessions = inventory, accountLayout = current, accountHosts = mapping)
            val row = state.inboxSessions.first()
            val reader = AccountHostMap.sessionFor(current.tabs.first(), inventory, mapping)!!
            assertEquals("Renamed session", row.displayName)
            assertEquals(reader.displayName, row.displayName)
            assertEquals(live.name, row.name)
            assertEquals(live.lastActivityEpochSeconds, row.lastActivityEpochSeconds)
            assertEquals(inventory.first().copy(accountName = "Renamed session", workspaceName = "Work"), row)
        }
    }

    @Test fun unmappedProfilesKeepTheirOwnNamesAndMetadata() {
        val other = live.copy(hostId = "different-login", title = "Local session")
        val listed = AccountHostMap.withAccountSessions(listOf(other), layout, mapping)
        assertEquals(other, listed.first())
    }

    @Test fun withoutAnAccountLayoutTheInventoryIsUnchanged() {
        assertEquals(listOf(live), AccountHostMap.withAccountSessions(listOf(live), null, mapping))
        assertTrue(AccountHostMap.workspaceAssignments(listOf(live), null, mapping).isEmpty())
    }

    @Test fun multibotHostListsOnlyItsLiveInventory() {
        val multibot = host.copy(backend = HostBackend.MULTIBOT)
        val multibotMapping = mapOf(0 to multibot)
        val liveSession = live.copy(hostId = multibot.id)
        val listed = AccountHostMap.withAccountSessions(listOf(liveSession), layout, multibotMapping)
        assertEquals(listOf("live-one"), listed.map { it.name })
        assertEquals(listOf("live-one"), listed.filter { isFavoriteSession(it, layout, multibotMapping) }.map { it.name })
        val assignments = AccountHostMap.workspaceAssignments(listOf(liveSession), layout, multibotMapping)
        assertEquals(mapOf(SessionReadStore.key(multibot.id, "live-one") to "Work"), assignments)
        assertNull(AccountHostMap.sessionFor(goneTab, listOf(liveSession), multibotMapping, layout))
    }

    @Test fun multibotTabsKeepTheirLookKeyBeforeTheInventoryLoads() {
        val multibot = host.copy(backend = HostBackend.MULTIBOT)
        val multibotMapping = mapOf(0 to multibot)
        assertEquals(SessionReadStore.key(multibot.id, "gone-one"), AccountHostMap.sessionKey(goneTab, emptyList(), multibotMapping))
        assertEquals(SessionReadStore.key(multibot.id, "LIVE-ONE"), AccountHostMap.sessionKey(liveTab, listOf(live.copy(name = "LIVE-ONE")), multibotMapping))
        assertNull(AccountHostMap.sessionKey(unmappedTab, emptyList(), multibotMapping))
    }

    @Test fun multibotLiveSessionsKeepTheirSyncedAccountNameAndWorkspace() {
        val multibot = host.copy(backend = HostBackend.MULTIBOT)
        val multibotMapping = mapOf(0 to multibot)
        val colored = layout.copy(workspaceColors = mapOf("Work" to 3))
        val liveSession = live.copy(hostId = multibot.id)
        val listed = AccountHostMap.withAccountSessions(listOf(liveSession), colored, multibotMapping)
        assertEquals(listOf(liveSession.copy(accountName = "Live one", workspaceName = "Work", workspaceColor = 3)), listed)
        val reader = AccountHostMap.sessionFor(liveTab, listOf(liveSession), multibotMapping, colored)!!
        assertEquals("Live one", reader.accountName)
        assertEquals("Work", reader.workspaceName)
        assertEquals(3, reader.workspaceColor)
    }

    @Test fun legacyHostStillListsAccountTabsWithoutALiveSession() {
        assertEquals(HostBackend.LEGACY, host.backend)
        val listed = AccountHostMap.withAccountSessions(listOf(live), layout, mapping)
        assertEquals(listOf("live-one", "gone-one"), listed.map { it.name })
        assertEquals("gone-one", AccountHostMap.sessionFor(goneTab, listOf(live), mapping, layout)?.name)
    }
}
