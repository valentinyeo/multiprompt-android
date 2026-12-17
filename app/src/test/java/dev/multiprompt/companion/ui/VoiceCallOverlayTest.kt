package dev.multiprompt.companion.ui

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import dev.multiprompt.companion.voice.VoiceCallEvent
import dev.multiprompt.companion.voice.VoiceCallMachine
import dev.multiprompt.companion.voice.VoiceCallPhase
import dev.multiprompt.companion.voice.VoiceCallRole
import dev.multiprompt.companion.voice.VoiceCallTurn
import dev.multiprompt.companion.voice.VoiceCallUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w390dp-h844dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VoiceCallOverlayTest {
    @get:Rule val compose = createComposeRule()

    private var call by mutableStateOf(VoiceCallUiState(activeHostId = "h", activeSessionId = "s-1", activeSessionTitle = "Android release"))

    private fun send(event: VoiceCallEvent) {
        call = VoiceCallMachine.reduce(call, event)
    }

    private val controls = VoiceCallControls(
        onToggleMute = { send(VoiceCallEvent.ToggleMute) },
        onToggleDrawer = { send(VoiceCallEvent.ToggleDrawer) },
        onToggleSettings = { send(VoiceCallEvent.ToggleSettings) },
        onHangUp = { send(VoiceCallEvent.HangUp) },
        onInterrupt = { send(VoiceCallEvent.BargeIn) },
        onRetry = { send(VoiceCallEvent.Start) },
        onVoice = { send(VoiceCallEvent.VoiceChosen(it)) },
        onSpeed = { send(VoiceCallEvent.SpeedChosen(it)) },
        onAddKey = {},
    )

    private fun actions() = PaletteActions(
        newSession = {},
        newWorkspace = {},
        openSettings = {},
        voiceSettings = {},
        setTheme = {},
        selectBucket = {},
        unreadOnly = false,
        toggleUnreadOnly = {},
        refresh = {},
        aiUsage = {},
        releaseNotes = {},
        account = PaletteAccount(true, {}, {}),
        theme = AppTheme.DARK,
    )

    private fun liveCall(turns: Int, drawerOpen: Boolean): VoiceCallUiState {
        val started = VoiceCallMachine.reduce(VoiceCallMachine.reduce(call, VoiceCallEvent.Start), VoiceCallEvent.Connected)
        return started.copy(
            drawerOpen = drawerOpen,
            turns = (1..turns).map { index ->
                VoiceCallTurn(index.toLong(), if (index % 2 == 1) VoiceCallRole.USER else VoiceCallRole.ASSISTANT, "Message $index", "Android release", index.toLong())
            },
        )
    }

    @Test fun startVoiceCallFromThePaletteShowsTheFloatingPill() {
        compose.setContent {
            MaterialTheme {
                val entry = VoiceCallPaletteEntry(call.phase.active) {
                    if (call.phase.active) send(VoiceCallEvent.HangUp) else {
                        send(VoiceCallEvent.Start)
                        send(VoiceCallEvent.Connected)
                    }
                }
                CompositionLocalProvider(LocalVoiceCallPalette provides entry) {
                    Box(Modifier.fillMaxSize()) {
                        InboxOverflowMenu(actions())
                        VoiceCallOverlay(call, controls, Modifier.align(Alignment.BottomCenter))
                    }
                }
            }
        }
        compose.onNodeWithTag(VoiceCallTags.PILL).assertDoesNotExist()
        compose.onNodeWithContentDescription("Session list actions").performClick()
        compose.onNodeWithText("Start Voice Call").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithTag(VoiceCallTags.PILL).assertIsDisplayed()
        compose.onNodeWithText("Listening").assertIsDisplayed()
        compose.onNodeWithText("Android release").assertIsDisplayed()
        compose.onNodeWithContentDescription("Session list actions").performClick()
        compose.onNodeWithText("End Voice Call").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithTag(VoiceCallTags.PILL).assertDoesNotExist()
    }

    @Test fun paletteLabelsFollowTheCallState() {
        val idle = globalPaletteCommands(actions().withVoiceCall(VoiceCallPaletteEntry(false) {})).single { it.id == PaletteIds.VOICE_CALL }
        assertEquals("Start Voice Call", idle.label)
        val live = globalPaletteCommands(actions().withVoiceCall(VoiceCallPaletteEntry(true) {})).single { it.id == PaletteIds.VOICE_CALL }
        assertEquals("End Voice Call", live.label)
        assertTrue(live.destructive)
        assertTrue(globalPaletteCommands(actions()).none { it.id == PaletteIds.VOICE_CALL })
    }

    @Test fun pillControlsMuteAndHangUp() {
        call = liveCall(turns = 0, drawerOpen = false)
        compose.setContent { MaterialTheme { VoiceCallOverlay(call, controls) } }
        compose.onNodeWithTag(VoiceCallTags.MUTE).performClick()
        compose.onNodeWithText("Muted").assertIsDisplayed()
        compose.runOnIdle { assertEquals(VoiceCallPhase.MUTED, call.phase) }
        compose.onNodeWithTag(VoiceCallTags.HANG_UP).performClick()
        compose.onNodeWithTag(VoiceCallTags.PILL).assertDoesNotExist()
    }

    @Test fun openingTheCallChatShowsTheNewestMessageAndFollowsNewOnes() {
        call = liveCall(turns = 25, drawerOpen = false)
        compose.setContent { MaterialTheme { VoiceCallOverlay(call, controls) } }
        compose.onNodeWithTag(VoiceCallTags.DRAWER).assertDoesNotExist()
        compose.onNodeWithTag(VoiceCallTags.DRAWER_TOGGLE).performClick()
        compose.onNodeWithTag(VoiceCallTags.DRAWER).assertIsDisplayed()
        compose.onNodeWithText("Message 25").assertIsDisplayed()
        compose.onAllNodesWithText("Message 1").assertCountEquals(0)
        compose.runOnIdle {
            call = call.copy(turns = call.turns + VoiceCallTurn(26, VoiceCallRole.ASSISTANT, "Newest answer", "Android release", 26))
        }
        compose.onNodeWithText("Newest answer").assertIsDisplayed()
        compose.runOnIdle { call = call.copy(partialTranscript = "and one more thing") }
        compose.onNodeWithText("and one more thing").assertIsDisplayed()
        compose.onNodeWithTag(VoiceCallTags.DRAWER_TOGGLE).performClick()
        compose.onNodeWithTag(VoiceCallTags.DRAWER).assertDoesNotExist()
        compose.runOnIdle {
            call = call.copy(partialTranscript = "", turns = call.turns + VoiceCallTurn(27, VoiceCallRole.USER, "Asked while closed", "Android release", 27))
        }
        compose.onNodeWithTag(VoiceCallTags.DRAWER_TOGGLE).performClick()
        compose.onNodeWithText("Asked while closed").assertIsDisplayed()
    }

    @Test fun scrollingTheCallChatNeverScrollsTheChatBehindIt() {
        call = liveCall(turns = 30, drawerOpen = true)
        val background = LazyListState(firstVisibleItemIndex = 100)
        compose.setContent {
            MaterialTheme {
                Box(Modifier.fillMaxSize()) {
                    LazyColumn(state = background, modifier = Modifier.fillMaxSize().testTag("background-chat")) {
                        items(300) { index -> Text("Chat line $index", Modifier.fillMaxWidth().height(48.dp)) }
                    }
                    VoiceCallOverlay(call, controls, Modifier.align(Alignment.BottomCenter))
                }
            }
        }
        compose.onNodeWithText("Message 30").assertIsDisplayed()
        val start = compose.runOnIdle { background.firstVisibleItemIndex to background.firstVisibleItemScrollOffset }
        assertEquals(100 to 0, start)
        repeat(10) { compose.onNodeWithTag(VoiceCallTags.TURNS).performTouchInput { swipeDown() } }
        compose.onNodeWithText("Message 1").assertIsDisplayed()
        compose.runOnIdle { assertEquals(start, background.firstVisibleItemIndex to background.firstVisibleItemScrollOffset) }
        repeat(10) { compose.onNodeWithTag(VoiceCallTags.TURNS).performTouchInput { swipeUp() } }
        compose.onNodeWithText("Message 30").assertIsDisplayed()
        compose.runOnIdle { assertEquals(start, background.firstVisibleItemIndex to background.firstVisibleItemScrollOffset) }
        compose.onNodeWithTag(VoiceCallTags.DRAWER).performTouchInput { swipe(Offset(centerX, top + 6f), Offset(centerX, top - 300f)) }
        compose.onNodeWithTag(VoiceCallTags.DRAWER).performTouchInput { swipeDown(startY = top + 6f, endY = bottom) }
        compose.runOnIdle { assertEquals(start, background.firstVisibleItemIndex to background.firstVisibleItemScrollOffset) }
        compose.onNodeWithTag(VoiceCallTags.PILL).performTouchInput { swipeUp() }
        compose.onNodeWithTag(VoiceCallTags.PILL).performTouchInput { swipeDown() }
        compose.runOnIdle { assertEquals(start, background.firstVisibleItemIndex to background.firstVisibleItemScrollOffset) }
        compose.onNodeWithTag("background-chat").performTouchInput { swipeUp(startY = top + 200f, endY = top + 20f) }
        compose.runOnIdle { assertTrue(background.firstVisibleItemIndex > 100 || background.firstVisibleItemScrollOffset > 0) }
    }
}
