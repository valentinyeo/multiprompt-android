package dev.multiprompt.companion.ui

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import dev.multiprompt.companion.AppUiState
import dev.multiprompt.companion.SessionBucket
import dev.multiprompt.companion.data.SessionHistoryHit
import dev.multiprompt.companion.data.SessionReadStore
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.TmuxSession
import dev.multiprompt.companion.model.Workspace
import dev.multiprompt.companion.reader.MultibotSearchHit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w390dp-h844dp-mdpi")
class InboxSearchTest {
    @get:Rule val compose = createComposeRule()
    private val host = HostProfile("host", "VPS", "vps", username = "user", keySecretId = "key")
    private fun chat(name: String, title: String, usedMs: Long, preview: String = "") = TmuxSession(
        host.id, name, 1, 0, usedMs / 1000, title = title, preview = preview,
        multibotSessionId = name, multibotAgent = "claude", multibotUpdatedAtMs = usedMs,
    )
    private val android = chat("mb-mobile", "Multi Bot Android", 1_000_000)
    private val desktop = chat("mb-desktop", "Multi Bot Desktop", 9_000_000, preview = "Shipped the Android build")
    private val wander = chat("wander", "Wandr notes", 8_000_000)
    private val mobile = Workspace("ws-mobile", "Mobile", host.id, "/mobile")
    private val androidWorkspace = Workspace("ws-android", "Android app", host.id, "/android")
    private val state = mutableStateOf(AppUiState(
        hosts = listOf(host),
        sessions = listOf(android, desktop, wander),
        workspaces = listOf(mobile, androidWorkspace),
        sessionWorkspaceIds = mapOf(SessionReadStore.key(host.id, android.name) to mobile.id),
        newestSessionsAtBottom = true,
    ))
    private val selectedWorkspaces = mutableListOf<String?>()

    private fun render() {
        compose.setContent {
            MaterialTheme {
                SessionsScreen(
                    state = state.value, signedIn = false, onSignIn = {}, onSignOut = {},
                    onOpen = {}, onOpenTerminal = {}, onArchive = {}, onArchiveUntil = { _, _ -> }, onRestore = {},
                    onDissolve = {}, onEnd = {}, onRestoreDissolved = {}, onForgetDissolved = {},
                    onMarkUnread = {}, onToggleArchived = {},
                    onSelectSessionBucket = { state.value = state.value.copy(sessionBucket = it) },
                    onSelectWorkspace = {
                        selectedWorkspaces += it
                        state.value = state.value.copy(selectedWorkspaceId = it)
                    },
                    onSwitchWorkspace = {}, onMoveWorkspaceSplit = { _, _ -> }, onResetWorkspaceSplitOrder = {},
                    onCreateWorkspace = { null }, onMoveSession = { _, _ -> }, onRenameSession = { _, _ -> null },
                    onSetFavorite = { _, _, _ -> }, onRefresh = {}, onSelectSection = {}, onForgetSession = {},
                    onStartNewSession = {}, onSetNewestSessionsAtBottom = {}, onSetAllSplitOnRight = {},
                    appTheme = AppTheme.DARK, onSetAppTheme = {}, onClearSessionActionError = {},
                    readerDefaultFontScale = 1f, onSetReaderDefaultFontScale = {}, crashReport = null,
                    onClearCrashReport = {}, onMapAccountHost = { _, _ -> },
                )
            }
        }
    }

    private fun search(query: String) {
        compose.onNodeWithContentDescription("Search sessions").performClick()
        compose.onNode(hasSetTextAction()).performTextInput(query)
        compose.waitForIdle()
    }

    private fun row(name: String) = compose.onNodeWithContentDescription("Session row $name")
    private fun bounds(name: String) = row(name).fetchSemanticsNode().boundsInRoot

    @Test
    fun searchFromInboxFindsADoneChatAboveWeakerMatchesAndIgnoresPreviewProse() {
        state.value = state.value.copy(archivedSessionKeys = setOf(SessionReadStore.key(host.id, android.name)))
        render()
        row(android.name).assertDoesNotExist()
        search("andr")
        row(android.name).assertIsDisplayed()
        row(wander.name).assertIsDisplayed()
        row(desktop.name).assertDoesNotExist()
        compose.onNodeWithText("Mobile · Done", useUnmergedTree = true).assertIsDisplayed()
        assertTrue("Word-start match must rank above a newer substring match", bounds(android.name).bottom <= bounds(wander.name).top)
    }

    @Test
    fun searchFromInboxFindsAHibernatedChat() {
        state.value = state.value.copy(
            sessions = listOf(android.copy(multibotArchived = true), desktop, wander),
            sessionWorkspaceIds = emptyMap(),
        )
        render()
        search("andr")
        row(android.name).assertIsDisplayed()
        compose.onNodeWithText("Hibernated", useUnmergedTree = true).assertIsDisplayed()
        row(desktop.name).assertDoesNotExist()
    }

    @Test
    fun searchIgnoresTheOpenSplitAndBucket() {
        state.value = state.value.copy(sessionBucket = SessionBucket.ARCHIVE, selectedWorkspaceId = androidWorkspace.id)
        render()
        search("andr")
        row(android.name).assertIsDisplayed()
        row(wander.name).assertIsDisplayed()
    }

    @Test
    fun matchingWorkspacesSitBelowChatsAndOpenTheirSplit() {
        render()
        search("andr")
        val workspace = compose.onNodeWithContentDescription("Workspace result Android app").assertIsDisplayed()
        compose.onNodeWithContentDescription("Workspace result Mobile").assertDoesNotExist()
        assertTrue(bounds(wander.name).bottom <= workspace.fetchSemanticsNode().boundsInRoot.top)
        workspace.performClick()
        compose.waitForIdle()
        assertEquals(listOf<String?>(androidWorkspace.id), selectedWorkspaces)
        compose.onNodeWithText("Search all sessions").assertDoesNotExist()
        compose.onNodeWithContentDescription("Search sessions").assertIsDisplayed()
    }

    @Test
    fun searchShowsNoEarlierMessagesOrResultCount() {
        state.value = state.value.copy(
            daemonHistory = listOf(SessionHistoryHit(desktop, MultibotSearchHit("m1", 0, snippet = "android terminal snippet"))),
        )
        render()
        search("andr")
        row(android.name).assertIsDisplayed()
        compose.onNodeWithText("earlier", substring = true).assertDoesNotExist()
        compose.onNodeWithText("android terminal snippet", substring = true).assertDoesNotExist()
        compose.onNodeWithText("across all splits", substring = true).assertDoesNotExist()
    }
}
