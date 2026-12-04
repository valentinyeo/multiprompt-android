package dev.multiprompt.companion.ui

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import dev.multiprompt.companion.AppUiState
import dev.multiprompt.companion.account.AccountLayout
import dev.multiprompt.companion.account.AccountTab
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.TmuxSession
import dev.multiprompt.companion.reader.MultibotPermissionDecision
import dev.multiprompt.companion.reader.MultibotPermissionPrompt
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w411dp-h891dp-mdpi")
class PermissionApprovalUiTest {
    @get:Rule
    val compose = createComposeRule()

    private val prompt = MultibotPermissionPrompt(
        sessionId = "s", requestId = "r-1", agent = "claude", toolName = "Bash",
        summary = "rm -rf build/", detail = "build/output", reason = "Needs confirmation",
        canAllowForSession = true, createdAtMs = 1_700_000_000_000,
    )

    private fun renderCard(onRespond: (MultibotPermissionDecision) -> Unit = {}, shown: MultibotPermissionPrompt = prompt) {
        compose.setContent {
            MaterialTheme {
                PermissionApprovalCard(prompt = shown, sending = false, onRespond = onRespond)
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun theCardShowsTheToolSummaryAndEveryOfferedAction() {
        renderCard()
        compose.onNodeWithTag("permission-card").assertIsDisplayed()
        compose.onNodeWithText("Bash").assertIsDisplayed()
        compose.onNodeWithText("Approval needed").assertIsDisplayed()
        compose.onNodeWithText("rm -rf build/").assertIsDisplayed()
        compose.onNodeWithText("build/output").assertIsDisplayed()
        compose.onNodeWithText("Needs confirmation").assertIsDisplayed()
        compose.onNodeWithTag("permission-allow-once").assertIsDisplayed()
        compose.onNodeWithTag("permission-allow-session").assertIsDisplayed()
        compose.onNodeWithTag("permission-deny").assertIsDisplayed()
    }

    @Test
    fun sessionApprovalIsHiddenWhenTheHostDidNotOfferIt() {
        renderCard(shown = prompt.copy(canAllowForSession = false))
        compose.onNodeWithTag("permission-allow-session").assertDoesNotExist()
        compose.onNodeWithTag("permission-allow-once").assertIsDisplayed()
        compose.onNodeWithTag("permission-deny").assertIsDisplayed()
    }

    @Test
    fun allowOnceSendsAllowOnce() {
        var seen: MultibotPermissionDecision? = null
        renderCard({ seen = it })
        compose.onNodeWithTag("permission-allow-once").performClick()
        assertEquals(MultibotPermissionDecision.AllowOnce, seen)
    }

    @Test
    fun allowForSessionSendsAllowForSession() {
        var seen: MultibotPermissionDecision? = null
        renderCard({ seen = it })
        compose.onNodeWithTag("permission-allow-session").performClick()
        assertEquals(MultibotPermissionDecision.AllowForSession, seen)
    }

    @Test
    fun denyCarriesTheTrimmedOptionalNote() {
        var seen: MultibotPermissionDecision? = null
        renderCard({ seen = it })
        compose.onNode(hasSetTextAction()).performTextInput("  no rm  ")
        compose.onNodeWithTag("permission-deny").performClick()
        assertEquals(MultibotPermissionDecision.Deny("no rm"), seen)
    }

    @Test
    fun denyWithoutANoteSendsABareDeny() {
        var seen: MultibotPermissionDecision? = null
        renderCard({ seen = it })
        compose.onNodeWithTag("permission-deny").performClick()
        assertEquals(MultibotPermissionDecision.Deny(), seen)
    }

    private val host = HostProfile("host", "VPS", "example.com", username = "user", keySecretId = "key")
    private val session = TmuxSession("host", "claude-reader", 1, 0, 1_799_999_400, preview = "⏺ Ready", replyWaiting = false)
    private val state = mutableStateOf(AppUiState())
    private val layout = AccountLayout(
        1,
        listOf("Other"),
        listOf(AccountTab("claude-reader", "claude-reader", 0, "Other", favorite = false)),
    )

    private fun renderInbox(shown: TmuxSession) {
        state.value = AppUiState(
            hosts = listOf(host),
            sessions = listOf(shown),
            signedIn = true,
            accountLayout = layout,
            accountHosts = mapOf(0 to host),
            newestSessionsAtBottom = false,
        )
        compose.setContent {
            MaterialTheme {
                SessionsScreen(
                    state = state.value, signedIn = true, onSignIn = {}, onSignOut = {},
                    onOpen = {}, onOpenTerminal = {}, onArchive = {}, onRestore = {}, onDissolve = {}, onEnd = {},
                    onRestoreDissolved = {}, onForgetDissolved = {},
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

    @Test
    fun theInboxRowShowsAnApprovalPillWhilePermissionIsPending() {
        renderInbox(
            session.copy(
                multibotSessionId = "s", multibotAgent = "claude",
                multibotWaitingForPermission = true,
            ),
        )
        compose.onNodeWithText("claude-reader", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("session-approval-pill", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Approval", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun noApprovalPillWithoutAPendingPermission() {
        renderInbox(session.copy(multibotSessionId = "s", multibotAgent = "claude"))
        compose.onNodeWithText("claude-reader", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("session-approval-pill", useUnmergedTree = true).assertDoesNotExist()
    }
}
