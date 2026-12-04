package dev.multiprompt.companion.ui

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import dev.multiprompt.companion.AppUiState
import dev.multiprompt.companion.SessionBucket
import dev.multiprompt.companion.data.SessionReadStore
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.TmuxSession
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w390dp-h844dp-mdpi")
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class DeepWorkInboxTest {
    @get:Rule val compose = createComposeRule()
    private val host = HostProfile("host", "VPS", "vps", username = "user", keySecretId = "key")
    private fun session(name: String, activity: Long) = TmuxSession(
        host.id, name, 1, 0, activity, title = name, multibotSessionId = name, multibotAgent = "claude",
        multibotUpdatedAtMs = activity * 1000, preview = "Reply from $name",
    )
    private val a = session("Alpha", 300)
    private val b = session("Beta", 200)
    private val c = session("Gamma", 100)
    private val state = mutableStateOf(AppUiState(
        hosts = listOf(host), sessions = listOf(a, b, c), newestSessionsAtBottom = false,
    ))
    private var doneCalls = 0
    private var restoreCalls = 0
    private var destructiveCalls = 0
    private var refreshCalls = 0

    private fun render() {
        compose.setContent {
            MaterialTheme {
                SessionsScreen(
                    state = state.value, signedIn = false, onSignIn = {}, onSignOut = {},
                    onOpen = {}, onOpenTerminal = {}, onArchive = { session ->
                        doneCalls++
                        state.value = state.value.copy(archivedSessionKeys = state.value.archivedSessionKeys + SessionReadStore.key(session.hostId, session.name))
                    }, onArchiveUntil = { _, _ -> }, onRestore = { session ->
                        restoreCalls++
                        state.value = state.value.copy(archivedSessionKeys = state.value.archivedSessionKeys - SessionReadStore.key(session.hostId, session.name))
                    }, onDissolve = { destructiveCalls++ }, onEnd = { destructiveCalls++ },
                    onArchiveMultibot = { destructiveCalls++ }, onRestoreDissolved = {}, onForgetDissolved = {},
                    onMarkUnread = {}, onToggleArchived = {},
                    onSelectSessionBucket = { state.value = state.value.copy(sessionBucket = it) },
                    onSelectWorkspace = { state.value = state.value.copy(selectedWorkspaceId = it) },
                    onSwitchWorkspace = {}, onMoveWorkspaceSplit = { _, _ -> }, onResetWorkspaceSplitOrder = {},
                    onCreateWorkspace = { null }, onMoveSession = { _, _ -> }, onRenameSession = { _, _ -> null },
                    onSetFavorite = { _, _, _ -> }, onRefresh = { refreshCalls++ }, onSelectSection = {}, onForgetSession = {},
                    onStartNewSession = {}, onSetNewestSessionsAtBottom = {}, onSetAllSplitOnRight = {},
                    appTheme = AppTheme.DARK, onSetAppTheme = {}, onClearSessionActionError = {},
                    readerDefaultFontScale = 1f, onSetReaderDefaultFontScale = {}, crashReport = null,
                    onClearCrashReport = {}, onMapAccountHost = { _, _ -> },
                )
            }
        }
    }

    private fun top(name: String) = compose.onNodeWithText(name).fetchSemanticsNode().boundsInRoot.top

    @Test
    fun swipeDoneShowsACompactRightEdgeUndoTabThatRestoresTheSession() {
        render()
        compose.onNodeWithContentDescription("Session row Alpha").performTouchInput { swipeLeft() }
        compose.onNodeWithText(OLD_BANNER).assertDoesNotExist()
        val tab = compose.onNodeWithText("Marked\ndone").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val splits = compose.onNodeWithText("All").fetchSemanticsNode().boundsInRoot
        assertEquals("Undo tab sits flush on the right edge", root.right, tab.right, 1f)
        assertTrue("Undo tab is compact, not a full-width bar", tab.width < root.width / 2)
        assertTrue("Undo tab never covers the split pills", tab.bottom <= splits.top)
        compose.onNodeWithText("Alpha").assertDoesNotExist()
        compose.onNodeWithText("UNDO").performClick()
        compose.onNodeWithText("Alpha").assertIsDisplayed()
        compose.onNodeWithText("Marked\ndone").assertDoesNotExist()
        compose.onNodeWithText("UNDO").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(1, doneCalls)
            assertEquals(1, restoreCalls)
            assertEquals(0, destructiveCalls)
        }
    }

    @Test
    fun undoTabClearsOnSearchAndExpiresAfterItsTimer() {
        render()
        compose.onNodeWithContentDescription("Session row Alpha").performTouchInput { swipeLeft() }
        compose.onNodeWithText("UNDO").assertIsDisplayed()
        compose.onNodeWithContentDescription("Search sessions").performClick()
        compose.onNodeWithText("UNDO").assertDoesNotExist()
        compose.onNodeWithContentDescription("Close session search").performClick()
        compose.onNodeWithContentDescription("Session row Beta").performTouchInput { swipeLeft() }
        compose.onNodeWithText("UNDO").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(2_000)
        compose.onNodeWithText("UNDO").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(1_600)
        compose.onNodeWithText("UNDO").assertDoesNotExist()
        compose.onNodeWithText(OLD_BANNER).assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, restoreCalls) }
    }

    @Test
    fun backgroundRefreshHoldsRowsThenReordersAfterThirtySecondsWithoutAButton() {
        render()
        assertTrue(top("Alpha") < top("Gamma"))
        compose.runOnIdle {
            state.value = state.value.copy(
                sessions = listOf(a, b, c.copy(lastActivityEpochSeconds = 400, multibotUpdatedAtMs = 400_000)),
                refreshing = true,
            )
        }
        compose.runOnIdle { state.value = state.value.copy(refreshing = false) }
        assertTrue(top("Alpha") < top("Gamma"))
        compose.onNodeWithText("Tap to refresh", substring = true).assertDoesNotExist()
        compose.mainClock.advanceTimeBy(20_000)
        assertTrue(top("Alpha") < top("Gamma"))
        compose.mainClock.advanceTimeBy(10_100)
        compose.waitForIdle()
        assertTrue(top("Gamma") < top("Alpha"))
        compose.onNodeWithText("Tap to refresh", substring = true).assertDoesNotExist()
    }

    @Test
    fun doneWorkingCountIsShownInMenuAndDoneHeaderButNotForHibernatedChats() {
        compose.runOnIdle {
            state.value = state.value.copy(
                sessions = listOf(a.copy(multibotWorking = true), b.copy(multibotWorking = true, multibotArchived = true), c),
                archivedSessionKeys = setOf(SessionReadStore.key(host.id, a.name), SessionReadStore.key(host.id, b.name)),
            )
        }
        render()
        compose.onNodeWithContentDescription("Switch session bucket").performClick()
        compose.onNodeWithText("Done · 1 working").assertIsDisplayed().performClick()
        compose.onNodeWithText("Done · 1 working").assertIsDisplayed()
        compose.onNodeWithText("Alpha").assertIsDisplayed()
        compose.onNodeWithText("Beta").assertDoesNotExist()
    }

    private companion object {
        const val OLD_BANNER = "Moved to Done · returns on reply or approval"
    }
}
