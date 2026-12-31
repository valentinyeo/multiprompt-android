package dev.multiprompt.companion.ui

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import dev.multiprompt.companion.AppUiState
import dev.multiprompt.companion.account.AccountLayout
import dev.multiprompt.companion.account.AccountTab
import dev.multiprompt.companion.data.SessionReadStore
import dev.multiprompt.companion.account.PROACTIVE_WORKSPACE_ID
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
class InboxRowMetadataTest {
    @get:Rule
    val compose = createComposeRule()

    private val host = HostProfile("host", "VPS", "example.com", username = "user", keySecretId = "key")
    private val session = TmuxSession("host", "claude-reader", 1, 0, 1_799_999_400, preview = "⏺ Ready", replyWaiting = false)
    private val sessionKey = SessionReadStore.key(session.hostId, session.name)
    private val state = mutableStateOf(AppUiState())

    private val layout = AccountLayout(
        1,
        listOf("Other"),
        listOf(AccountTab("claude-reader", "claude-reader", 0, "Other", favorite = true)),
    )

    private fun render() {
        compose.setContent {
            MaterialTheme {
                SessionsScreen(
                    state = state.value, signedIn = true, onSignIn = {}, onSignOut = {},
                    onOpen = {}, onOpenTerminal = {}, onArchive = {},                     onRestore = {}, onDissolve = {}, onEnd = {}, onRestoreDissolved = {}, onForgetDissolved = {},
                    onMarkUnread = {}, onToggleArchived = {}, onSelectSessionBucket = {}, onSelectWorkspace = {},
                    onSwitchWorkspace = {}, onMoveWorkspaceSplit = { _, _ -> }, onResetWorkspaceSplitOrder = {},
                    onCreateWorkspace = { null }, onMoveSession = { _, _ -> }, onRenameSession = { _, _ -> null },
                    onSetFavorite = { _, _, _ -> }, onRefresh = {}, onSelectSection = {}, onForgetSession = {},
                    onStartNewSession = {}, onSetNewestSessionsAtBottom = {}, onSetAllSplitOnRight = {},
                    appTheme = AppTheme.DARK, onSetAppTheme = {}, onClearSessionActionError = {},
                    readerDefaultFontScale = 1f, onSetReaderDefaultFontScale = {}, crashReport = null,
                    onClearCrashReport = {}, onMapAccountHost = { _, _ -> }, nowMillis = { 1_800_000_000_000 },
                    material3 = false,
                )
            }
        }
        compose.waitForIdle()
    }

    private fun baseState(unread: Boolean = true) = AppUiState(
        hosts = listOf(host),
        sessions = listOf(session),
        signedIn = true,
        accountLayout = layout,
        accountHosts = mapOf(0 to host),
        unreadSessionKeys = if (unread) setOf(sessionKey) else emptySet(),
        unreadCounts = if (unread) mapOf(sessionKey to 4) else emptyMap(),
        newestSessionsAtBottom = false,
    )

    @Test
    fun unreadDotAndBookmarkSitSideBySideBeforeTheTime() {
        state.value = baseState()
        render()
        val dot = compose.onNodeWithTag("Session unread badge", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val bookmark = compose.onNodeWithContentDescription("Session favorite dot", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val time = compose.onNodeWithTag("Session activity", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val title = compose.onNodeWithText("claude-reader", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue("bookmark=$bookmark dot=$dot", bookmark.left <= dot.left)
        assertTrue("dot=$dot time=$time", dot.left < time.left)
        assertTrue("title=$title bookmark=$bookmark", title.left < bookmark.left)
        assertEquals(6.5f, dot.width, 0.5f)
        assertEquals(6.5f, dot.height, 0.5f)
        assertTrue("dot=$dot time=$time", kotlin.math.abs(dot.center.y - time.center.y) < 2f)
    }

    @Test
    fun theRowDropsTheBookmarkInsideTheFavoritesSplit() {
        state.value = baseState().copy(selectedWorkspaceId = dev.multiprompt.companion.account.FAVORITES_SPLIT_ID)
        render()
        compose.onNodeWithContentDescription("Session favorite dot", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("Session unread badge", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun aDueReminderAddsTheAmberPillBeforeTheBookmark() {
        state.value = baseState(unread = false).copy(reminderDueSessionKeys = setOf(sessionKey))
        render()
        val due = compose.onNodeWithText("Due", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val bookmark = compose.onNodeWithContentDescription("Session favorite dot", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val time = compose.onNodeWithTag("Session activity", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue("due=$due bookmark=$bookmark", due.right <= bookmark.left)
        assertTrue("bookmark=$bookmark time=$time", bookmark.left < time.left)
    }

    @Test
    fun noDuePillWithoutADueReminder() {
        state.value = baseState()
        render()
        compose.onNodeWithText("Due", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun workerCountSitsOnTheTitleLineAboveAMutedPreview() {
        state.value = baseState().copy(
            sessions = listOf(
                session.copy(
                    multibotSessionId = "mb-1",
                    multibotAgent = "claude",
                    multibotSubworkers = listOf(
                        dev.multiprompt.companion.model.SessionWorker(1, "One"),
                        dev.multiprompt.companion.model.SessionWorker(2, "Two"),
                    ),
                ),
            ),
        )
        render()
        val workers = compose.onNodeWithTag("Session workers", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val title = compose.onNodeWithText("claude-reader", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val preview = compose.onNodeWithTag("Session preview", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue("title=$title workers=$workers", kotlin.math.abs(workers.center.y - title.center.y) < 3f)
        assertTrue("workers=$workers preview=$preview", workers.bottom <= preview.top + 1f)
        assertTrue("title=$title preview=$preview", kotlin.math.abs(preview.left - title.left) < 1f)
    }

    @Test
    fun theInboxPillCarriesTheBucketIconCountAndChevron() {
        state.value = baseState()
        render()
        compose.onNodeWithContentDescription("Switch session bucket").assertIsDisplayed()
        compose.onNodeWithText("Inbox").assertIsDisplayed()
        compose.onNodeWithTag("inbox-bucket-count", useUnmergedTree = true).assertIsDisplayed().assertTextEquals("1")
    }

    @Test
    fun theProactiveClockShowsOnlyWhileProactiveModeIsOn() {
        fun show(proactive: MultibotProactiveConfig?) {
            state.value = baseState().copy(sessions = listOf(session.copy(multibotSessionId = "mb-1", multibotAgent = "claude", multibotProactive = proactive)))
            compose.waitForIdle()
        }
        show(MultibotProactiveConfig(true, 30, "Watch CI"))
        render()
        compose.onNodeWithTag("session-proactive-marker", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Proactive · every 30m\nGoal: Watch CI", useUnmergedTree = true).assertIsDisplayed()
        show(MultibotProactiveConfig(false, 30))
        compose.onNodeWithTag("session-proactive-marker", useUnmergedTree = true).assertDoesNotExist()
        show(null)
        compose.onNodeWithTag("session-proactive-marker", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun theProactiveSplitListsOnlyProactiveChats() {
        val proactive = session.copy(name = "scheduled", multibotSessionId = "mb-1", multibotAgent = "claude", multibotProactive = MultibotProactiveConfig(true, 1440))
        state.value = baseState().copy(sessions = listOf(session, proactive), selectedWorkspaceId = PROACTIVE_WORKSPACE_ID)
        render()
        compose.onNodeWithContentDescription("Session row scheduled").assertIsDisplayed()
        compose.onNodeWithContentDescription("Session row claude-reader").assertDoesNotExist()
        state.value = state.value.copy(sessions = listOf(session))
        compose.onNodeWithText("No proactive chats").assertIsDisplayed()
    }
}
