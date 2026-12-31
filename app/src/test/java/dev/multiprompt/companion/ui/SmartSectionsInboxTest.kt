package dev.multiprompt.companion.ui

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import dev.multiprompt.companion.AppUiState
import dev.multiprompt.companion.account.AccountLayout
import dev.multiprompt.companion.account.AccountTab
import dev.multiprompt.companion.account.FAVORITES_SPLIT_ID
import dev.multiprompt.companion.account.FREQUENT_SPLIT_ID
import dev.multiprompt.companion.data.PinnedChats
import dev.multiprompt.companion.data.SessionReadStore
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.MultibotProactiveConfig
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
class SmartSectionsInboxTest {
    @get:Rule val compose = createComposeRule()
    private val host = HostProfile("host-1", "Hetzner", "vps", username = "valentin", keySecretId = "key")
    private val now = System.currentTimeMillis()
    private val recent = now - 60L * 60L * 1_000L
    private val old = now - 2L * IDLE_SESSION_CUTOFF_MS
    private val savedToggles = mutableListOf<String>()
    private val state = mutableStateOf(
        AppUiState(
            hosts = listOf(host),
            sessions = listOf(
                chat("fresh", recent),
                chat("news", recent),
                chat("checker", recent).copy(multibotProactive = MultibotProactiveConfig(enabled = true, intervalMins = 60)),
                chat("sleeper", old),
            ),
            unreadSessionKeys = setOf(SessionReadStore.key(host.id, "news")),
            newestSessionsAtBottom = false,
            signedIn = true,
            smartSectionsConfig = SmartSectionsConfig(enabled = true),
            accountLayout = AccountLayout(
                revision = 1,
                workspaces = listOf("Other"),
                tabs = listOf(AccountTab("fresh", "fresh", 0, "Other", group = "Runners")),
            ),
            accountHosts = mapOf(0 to host),
        ),
    )

    private fun chat(name: String, atMs: Long) = TmuxSession(
        host.id, name, 1, 0, atMs / 1_000L, title = name,
        multibotSessionId = name, multibotAgent = "claude", multibotUpdatedAtMs = atMs,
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
                    nowMillis = { now },
                    onToggleSection = { savedToggles += it },
                    onSetPinned = { session, pinned ->
                        val key = PinnedChats.key(session)
                        val pins = state.value.pinnedSessionKeys
                        state.value = state.value.copy(
                            pinnedSessionKeys = if (pinned) PinnedChats.pin(pins, key) else PinnedChats.unpin(pins, key),
                        )
                    },
                    onSetPinnedInAll = { session, pinned ->
                        val key = PinnedChats.key(session)
                        val pins = state.value.allPinnedSessionKeys
                        state.value = state.value.copy(
                            allPinnedSessionKeys = if (pinned) PinnedChats.pin(pins, key) else PinnedChats.unpin(pins, key),
                        )
                    },
                    onToggleSmartSection = { id ->
                        val section = SmartSection.fromId(id)!!
                        val collapsed = state.value.smartSectionCollapsed
                        state.value = state.value.copy(
                            smartSectionCollapsed = collapsed + (id to !isSmartSectionCollapsed(collapsed, section)),
                        )
                    },
                )
            }
        }
        compose.waitForIdle()
    }

    private fun topY(label: String): Float = compose.onNodeWithText(label).fetchSemanticsNode().boundsInRoot.top

    private fun update(change: (AppUiState) -> AppUiState) {
        compose.runOnIdle { state.value = change(state.value) }
        compose.waitForIdle()
    }

    private fun assertNoSmartHeaders() {
        listOf("UNREAD", "ACTIVE", "PROACTIVE", "IDLE", "IDLE · 1").forEach { compose.onNodeWithText(it).assertDoesNotExist() }
    }

    private fun assertDisplayOrder(vararg labels: String) {
        labels.toList().zipWithNext().forEach { (above, below) -> assertTrue("$above above $below", topY(above) < topY(below)) }
    }

    @Test
    fun allSplitsIntoSectionsWithIdleCollapsed() {
        render()
        assertDisplayOrder("UNREAD", "news", "ACTIVE", "fresh", "PROACTIVE", "checker", "IDLE · 1")
        compose.onNodeWithText("sleeper").assertDoesNotExist()
        compose.onNodeWithText("RUNNERS").assertDoesNotExist()
    }

    @Test
    fun newestAtBottomKeepsTheSameSectionOrder() {
        state.value = state.value.copy(newestSessionsAtBottom = true)
        render()
        assertDisplayOrder("UNREAD", "news", "ACTIVE", "fresh", "PROACTIVE", "checker", "IDLE · 1")
    }

    @Test
    fun tappingIdleShowsItsChatsAndNeverTouchesSavedSections() {
        render()
        compose.onNodeWithText("IDLE · 1").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("IDLE").assertIsDisplayed()
        compose.onNodeWithText("sleeper").assertIsDisplayed()
        assertEquals(mapOf(SmartSection.IDLE.id to false), state.value.smartSectionCollapsed)
        assertEquals(emptyList<String>(), savedToggles)

        compose.onNodeWithText("ACTIVE").performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onNodeWithText("Rename group").assertDoesNotExist()
    }

    @Test
    fun otherListsStayAsTheyWere() {
        render()
        for (split in listOf(FAVORITES_SPLIT_ID, FREQUENT_SPLIT_ID)) {
            update { it.copy(selectedWorkspaceId = split) }
            assertNoSmartHeaders()
        }
        update { it.copy(selectedWorkspaceId = null, unreadOnly = true) }
        assertNoSmartHeaders()
        compose.onNodeWithText("news").assertIsDisplayed()

        update { it.copy(unreadOnly = false, smartSectionsConfig = SmartSectionsConfig()) }
        assertNoSmartHeaders()
        compose.onNodeWithText("RUNNERS").assertIsDisplayed()
        compose.onNodeWithText("sleeper").assertIsDisplayed()
    }

    @Test
    fun anOpenedChatStaysUnderUnreadUntilAnotherChatOpens() {
        val news = state.value.sessions.single { it.name == "news" }
        val fresh = state.value.sessions.single { it.name == "fresh" }
        state.value = state.value.copy(
            unreadSessionKeys = emptySet(),
            readerSession = news,
            pinnedSmartSection = SessionReadStore.key(host.id, "news") to SmartSection.UNREAD,
        )
        render()
        assertDisplayOrder("UNREAD", "news", "ACTIVE", "fresh")
        update { it.copy(readerSession = fresh, pinnedSmartSection = null) }
        compose.onNodeWithText("UNREAD").assertDoesNotExist()
        assertTrue(topY("ACTIVE") < topY("news"))
    }

    @Test
    fun settingsAlwaysShowTheSectionSwitchesAndEachWorksOnItsOwn() {
        val config = mutableStateOf(SmartSectionsConfig())
        compose.setContent {
            MaterialTheme {
                Column {
                    SmartSectionsSetting(
                        config.value,
                        onSetEnabled = { config.value = config.value.withEnabled(it) },
                        onSetSectionShown = { section, shown -> config.value = config.value.withSection(section, shown) },
                    )
                }
            }
        }
        val sections = listOf("Unread section", "Proactive section", "Idle (24h+) section")
        sections.forEach {
            compose.onNodeWithText(it).assertIsDisplayed()
            compose.onNodeWithContentDescription(it).assertIsOff()
        }

        compose.onNodeWithContentDescription("Unread section").performClick()
        compose.waitForIdle()
        assertEquals(SmartSectionsConfig(enabled = true, unread = true, proactive = false, idle = false), config.value)
        compose.onNodeWithContentDescription("Smart sections in All").assertIsOn()
        compose.onNodeWithContentDescription("Unread section").assertIsOn()
        compose.onNodeWithContentDescription("Proactive section").assertIsOff()
        compose.onNodeWithContentDescription("Idle (24h+) section").assertIsOff()

        compose.onNodeWithContentDescription("Unread section").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Smart sections in All").assertIsOff()
        compose.onNodeWithContentDescription("Smart sections in All").performClick()
        compose.waitForIdle()
        assertEquals(SmartSectionsConfig(enabled = true), config.value)
        sections.forEach { compose.onNodeWithContentDescription(it).assertIsOn() }
    }

    private fun keys(vararg names: String) = names.map { SessionReadStore.key(host.id, it) }

    @Test
    fun pinsInAllSitAboveEverySectionInBothListDirections() {
        state.value = state.value.copy(allPinnedSessionKeys = keys("sleeper", "news"))
        render()
        assertDisplayOrder("PINNED", "sleeper", "news", "ACTIVE", "fresh", "PROACTIVE", "checker")
        listOf("UNREAD", "IDLE", "IDLE · 1").forEach { compose.onNodeWithText(it).assertDoesNotExist() }

        update { it.copy(newestSessionsAtBottom = true) }
        assertDisplayOrder("PINNED", "sleeper", "news", "ACTIVE", "fresh", "PROACTIVE", "checker")

        update { it.copy(collapsedSectionKeys = setOf(SessionGroups.PINNED_KEY)) }
        compose.onNodeWithText("PINNED · 2").assertIsDisplayed().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("sleeper").assertDoesNotExist()
        assertEquals(listOf(SessionGroups.PINNED_KEY), savedToggles)
    }

    @Test
    fun theRowMenuPinsInAllApartFromWorkspacePins() {
        state.value = state.value.copy(pinnedSessionKeys = keys("fresh"))
        render()
        compose.onNodeWithText("PINNED").assertDoesNotExist()
        compose.onNodeWithText("fresh").performTouchInput { longClick() }
        compose.onNodeWithText(PinnedChats.PIN_LABEL).performClick()
        compose.waitForIdle()
        assertEquals(keys("fresh"), state.value.allPinnedSessionKeys)
        assertEquals(keys("fresh"), state.value.pinnedSessionKeys)
        assertDisplayOrder("PINNED", "fresh", "UNREAD", "news")

        compose.onNodeWithText("fresh").performTouchInput { longClick() }
        compose.onNodeWithText(PinnedChats.UNPIN_LABEL).performClick()
        compose.waitForIdle()
        assertEquals(emptyList<String>(), state.value.allPinnedSessionKeys)
        assertEquals(keys("fresh"), state.value.pinnedSessionKeys)
        compose.onNodeWithText("PINNED").assertDoesNotExist()
    }

    @Test
    fun theRowMenuInFavoritesKeepsUsingWorkspacePins() {
        state.value = state.value.copy(
            selectedWorkspaceId = FAVORITES_SPLIT_ID,
            syncedFavoriteSessionKeys = keys("fresh").toSet(),
            allPinnedSessionKeys = keys("fresh"),
        )
        render()
        compose.onNodeWithText("fresh").performTouchInput { longClick() }
        compose.onNodeWithText(PinnedChats.PIN_LABEL).performClick()
        compose.waitForIdle()
        assertEquals(keys("fresh"), state.value.pinnedSessionKeys)
        assertEquals(keys("fresh"), state.value.allPinnedSessionKeys)
    }

    @Test
    fun flatAllShowsPinnedOnlyWhileSomethingIsPinnedThere() {
        state.value = state.value.copy(
            smartSectionsConfig = SmartSectionsConfig(),
            showSidebarGroups = false,
            pinnedSessionKeys = keys("news"),
        )
        render()
        listOf("PINNED", "RECENTS", "RUNNERS").forEach { compose.onNodeWithText(it).assertDoesNotExist() }

        for (showGroups in listOf(false, true)) {
            update {
                it.copy(showSidebarGroups = showGroups, accountLayout = null, allPinnedSessionKeys = keys("sleeper", "checker"))
            }
            assertDisplayOrder("PINNED", "sleeper", "checker", "RECENTS", "fresh")
            assertNoSmartHeaders()
        }

        update { it.copy(allPinnedSessionKeys = emptyList()) }
        listOf("PINNED", "RECENTS").forEach { compose.onNodeWithText(it).assertDoesNotExist() }
    }
}
