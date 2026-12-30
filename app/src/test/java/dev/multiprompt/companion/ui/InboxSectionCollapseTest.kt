package dev.multiprompt.companion.ui

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import dev.multiprompt.companion.AppUiState
import dev.multiprompt.companion.account.AccountLayout
import dev.multiprompt.companion.account.AccountTab
import dev.multiprompt.companion.data.PinnedChats
import dev.multiprompt.companion.data.SessionReadStore
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.TmuxSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w411dp-h891dp-mdpi")
class InboxSectionCollapseTest {
    @get:Rule val compose = createComposeRule()
    private val host = HostProfile("host-1", "Hetzner", "vps", username = "valentin", keySecretId = "key")
    private val alpha = TmuxSession(host.id, "alpha", 1, 0, 300)
    private val beta = TmuxSession(host.id, "beta", 1, 0, 200)
    private val gamma = TmuxSession(host.id, "gamma", 1, 0, 100)
    private val renamed = mutableListOf<Pair<String, String>>()
    private val state = mutableStateOf(
        AppUiState(
            hosts = listOf(host),
            sessions = listOf(alpha, beta, gamma),
            sessionInteractionEpochSeconds = mapOf(
                SessionReadStore.key(host.id, "alpha") to 300L,
                SessionReadStore.key(host.id, "beta") to 200L,
                SessionReadStore.key(host.id, "gamma") to 100L,
            ),
            newestSessionsAtBottom = false,
            signedIn = true,
            accountLayout = AccountLayout(
                revision = 1,
                workspaces = listOf("Other"),
                tabs = listOf(
                    AccountTab("alpha", "alpha", 0, "Other", group = "Runners"),
                    AccountTab("beta", "beta", 0, "Other"),
                    AccountTab("gamma", "gamma", 0, "Other"),
                ),
            ),
            accountHosts = mapOf(0 to host),
            pinnedSessionKeys = listOf(PinnedChats.key(gamma)),
        ),
    )

    private fun render() {
        compose.setContent {
            MaterialTheme {
                SessionsScreen(
                    state = state.value,
                    signedIn = false,
                    onSignIn = {},
                    onSignOut = {},
                    onOpen = {},
                    onOpenTerminal = {},
                    onArchive = {},
                                        onRestore = {},
                    onDissolve = {},
                    onEnd = {},
                    onRestoreDissolved = {},
                    onForgetDissolved = {},
                    onMarkUnread = {},
                    onToggleArchived = {},
                    onSelectSessionBucket = {},
                    onSelectWorkspace = {},
                    onSwitchWorkspace = {},
                    onMoveWorkspaceSplit = { _, _ -> },
                    onResetWorkspaceSplitOrder = {},
                    onCreateWorkspace = { null },
                    onMoveSession = { _, _ -> },
                    onRenameSession = { _, _ -> null },
                    onSetFavorite = { _, _, _ -> },
                    onRefresh = {},
                    onSelectSection = {},
                    onForgetSession = {},
                    onStartNewSession = {},
                    onSetNewestSessionsAtBottom = {},
                    onSetAllSplitOnRight = {},
                    appTheme = AppTheme.SYSTEM,
                    onSetAppTheme = {},
                    onClearSessionActionError = {},
                    readerDefaultFontScale = 1f,
                    onSetReaderDefaultFontScale = {},
                    crashReport = null,
                    onClearCrashReport = {},
                    onMapAccountHost = { _, _ -> },
                    onRenameGroup = { from, to ->
                        renamed += from to to
                        null
                    },
                    onToggleSection = { key ->
                        state.value = state.value.copy(collapsedSectionKeys = SessionGroups.toggle(state.value.collapsedSectionKeys, key))
                    },
                )
            }
        }
        compose.waitForIdle()
    }

    private fun topY(label: String): Float = compose.onNodeWithText(label).fetchSemanticsNode().boundsInRoot.top

    private fun tap(label: String) {
        compose.onNodeWithText(label).performClick()
        compose.waitForIdle()
    }

    private fun assertRows(vararg labels: String) {
        listOf("alpha", "beta", "gamma").forEach { label ->
            if (label in labels) compose.onNodeWithText(label).assertIsDisplayed()
            else compose.onNodeWithText(label).assertDoesNotExist()
        }
    }

    @Test
    fun everySectionStartsExpanded() {
        render()
        compose.onNodeWithText("PINNED").assertIsDisplayed()
        compose.onNodeWithText("RECENTS").assertIsDisplayed()
        compose.onNodeWithText("RUNNERS").assertIsDisplayed()
        assertRows("alpha", "beta", "gamma")
    }

    @Test
    fun tappingPinnedHidesItsRowsAndTappingAgainRestoresThem() {
        render()
        tap("PINNED")
        assertEquals(setOf(SessionGroups.PINNED_KEY), state.value.collapsedSectionKeys)
        compose.onNodeWithText("PINNED · 1").assertIsDisplayed()
        assertRows("alpha", "beta")

        tap("PINNED · 1")
        assertEquals(emptySet<String>(), state.value.collapsedSectionKeys)
        compose.onNodeWithText("PINNED").assertIsDisplayed()
        assertRows("alpha", "beta", "gamma")
    }

    @Test
    fun tappingANamedGroupHidesItsRowsAndTappingAgainRestoresThem() {
        render()
        tap("RUNNERS")
        assertEquals(setOf("group:Runners"), state.value.collapsedSectionKeys)
        compose.onNodeWithText("RUNNERS · 1").assertIsDisplayed()
        assertRows("beta", "gamma")

        tap("RUNNERS · 1")
        compose.onNodeWithText("RUNNERS").assertIsDisplayed()
        assertRows("alpha", "beta", "gamma")
    }

    @Test
    fun tappingRecentsHidesItsRowsAndTappingAgainRestoresThem() {
        render()
        tap("RECENTS")
        assertEquals(setOf("recents"), state.value.collapsedSectionKeys)
        compose.onNodeWithText("RECENTS · 1").assertIsDisplayed()
        assertRows("alpha", "gamma")

        tap("RECENTS · 1")
        compose.onNodeWithText("RECENTS").assertIsDisplayed()
        assertRows("alpha", "beta", "gamma")
    }

    @Test
    fun longPressingANamedGroupStillRenamesWithoutCollapsingIt() {
        render()
        compose.onNodeWithText("RUNNERS").performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onNodeWithText("Rename group").assertIsDisplayed()
        assertEquals(emptySet<String>(), state.value.collapsedSectionKeys)
        compose.onNodeWithText("Rename").performClick()
        compose.waitForIdle()
        assertEquals(listOf("Runners" to "Runners"), renamed)
        compose.onNodeWithText("Rename group").assertDoesNotExist()
        assertRows("alpha", "beta", "gamma")

        tap("RUNNERS")
        assertRows("beta", "gamma")
        compose.onNodeWithText("RUNNERS · 1").performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onNodeWithText("Rename group").assertIsDisplayed()
        assertEquals(setOf("group:Runners"), state.value.collapsedSectionKeys)
    }

    @Test
    fun newestAtBottomKeepsEachHeaderAboveItsRowsWhileASectionIsCollapsed() {
        state.value = state.value.copy(newestSessionsAtBottom = true)
        render()
        assertTrue(topY("PINNED") < topY("gamma"))
        assertTrue(topY("gamma") < topY("RUNNERS"))
        assertTrue(topY("RUNNERS") < topY("alpha"))
        assertTrue(topY("alpha") < topY("RECENTS"))
        assertTrue(topY("RECENTS") < topY("beta"))

        tap("RUNNERS")
        assertRows("beta", "gamma")
        assertTrue(topY("PINNED") < topY("gamma"))
        assertTrue(topY("gamma") < topY("RUNNERS · 1"))
        assertTrue(topY("RUNNERS · 1") < topY("RECENTS"))
        assertTrue(topY("RECENTS") < topY("beta"))

        tap("RUNNERS · 1")
        assertRows("alpha", "beta", "gamma")
        assertTrue(topY("RUNNERS") < topY("alpha"))
        assertTrue(topY("alpha") < topY("RECENTS"))
    }

    @Test
    fun aStoredCollapseWithoutAShownHeadingHidesNothing() {
        state.value = state.value.copy(
            accountLayout = null,
            accountHosts = emptyMap(),
            pinnedSessionKeys = emptyList(),
            collapsedSectionKeys = setOf("recents"),
        )
        render()
        compose.onNodeWithText("RECENTS").assertDoesNotExist()
        assertRows("alpha", "beta", "gamma")
    }

    @Test
    fun hidingGroupsShowsEveryChatAndShowingThemRestoresTheCollapsedGroup() {
        val layout = state.value.accountLayout
        state.value = state.value.copy(
            showSidebarGroups = false,
            collapsedSectionKeys = setOf("group:Runners", SessionGroups.RECENTS_KEY, SessionGroups.PINNED_KEY),
        )
        render()
        listOf("PINNED", "PINNED · 1", "RECENTS", "RECENTS · 2", "RUNNERS", "RUNNERS · 1").forEach {
            compose.onNodeWithText(it).assertDoesNotExist()
        }
        assertRows("alpha", "beta", "gamma")

        compose.runOnIdle { state.value = state.value.copy(pinnedSessionKeys = emptyList()) }
        compose.waitForIdle()
        compose.onNodeWithText("PINNED").assertDoesNotExist()
        compose.onNodeWithText("RECENTS").assertDoesNotExist()
        assertRows("alpha", "beta", "gamma")

        compose.runOnIdle { state.value = state.value.copy(showSidebarGroups = true, collapsedSectionKeys = setOf("group:Runners")) }
        compose.waitForIdle()
        compose.onNodeWithText("RUNNERS · 1").assertIsDisplayed()
        assertRows("beta", "gamma")
        assertEquals(layout, state.value.accountLayout)
    }
}
