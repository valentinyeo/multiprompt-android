package dev.multiprompt.companion.ui

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import dev.multiprompt.companion.model.TmuxSession
import dev.multiprompt.companion.voicecall.VoiceAgentModel
import dev.multiprompt.companion.voicecall.VoiceCallPhase
import dev.multiprompt.companion.voicecall.VoiceCallTurn
import dev.multiprompt.companion.voicecall.VoiceCallUiState
import dev.multiprompt.companion.voicecall.VoiceSpeed
import dev.multiprompt.companion.voicecall.VoiceTurnPace
import dev.multiprompt.companion.voicecall.VoiceTurnRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w360dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VoiceCallOverlayTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()

    private fun activeState(
        turns: Int = 0,
        drawerOpen: Boolean = false,
        settingsOpen: Boolean = false,
    ) = VoiceCallUiState(
        phase = VoiceCallPhase.LISTENING,
        targetHostId = "host",
        targetSessionId = "s-1",
        targetSessionTitle = "HT Product Lead",
        drawerOpen = drawerOpen,
        settingsOpen = settingsOpen,
        speed = VoiceSpeed.S100,
        levels = listOf(0f, 0.2f, 0.6f, 1f, 0f, 0.4f, 0.03f, 0.9f),
        turns = List(turns) { index ->
            VoiceCallTurn(if (index % 2 == 0) VoiceTurnRole.USER else VoiceTurnRole.AGENT, "Turn $index")
        },
    )

    private fun session(id: String, agent: String = "claude") =
        TmuxSession("host", id, 1, 0, 1, title = "Chat $id", multibotSessionId = id, multibotAgent = agent)

    private fun paletteActions(active: Boolean, toggle: (() -> Unit)?) = PaletteActions(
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
        voiceCallActive = active,
        toggleVoiceCall = toggle,
    )

    private fun setOverlay(state: () -> VoiceCallUiState, currentSession: () -> TmuxSession? = { null }) {
        compose.setContent {
            MultipromptTheme(sunlight = false, material3 = false) {
                Box(Modifier.fillMaxSize()) {
                    VoiceCallOverlay(
                        state = state(),
                        currentSession = currentSession(),
                        onToggleSettings = { calls += "settings" },
                        onToggleDrawer = { calls += "drawer" },
                        onToggleMute = { calls += "mute" },
                        onEndCall = { calls += "end" },
                        onCycleSpeed = { calls += "speed" },
                        onCycleTurnPace = { calls += "pace" },
                        onCycleAgentModel = { calls += "model" },
                        onFollowCurrentSession = { calls += "follow" },
                        onSendSummary = { calls += "summary" },
                        modifier = Modifier.align(Alignment.TopCenter),
                    )
                }
            }
        }
    }

    private fun turnIsInsideList(text: String): Boolean {
        val list = compose.onNodeWithTag("voice-call-turns").fetchSemanticsNode().boundsInRoot
        return compose.onAllNodesWithText(text).fetchSemanticsNodes().any { node ->
            val bounds = node.boundsInRoot
            node.layoutInfo.isPlaced && bounds.bottom > list.top + 1f && bounds.top < list.bottom - 1f
        }
    }

    @Test
    fun commandMenuStartsAndStopsVoiceCall() {
        var toggled = 0
        val idle = globalPaletteCommands(paletteActions(active = false) { toggled += 1 })
            .single { it.id == PaletteIds.VOICE_CALL }
        assertEquals("Start voice call", idle.label)
        assertEquals(PaletteCategory.CHAT, idle.category)
        assertNull(idle.detail)
        assertTrue(idle.contexts.isEmpty())
        idle.onRun()
        assertEquals(1, toggled)

        val live = globalPaletteCommands(paletteActions(active = true) { toggled += 1 })
            .single { it.id == PaletteIds.VOICE_CALL }
        assertEquals("End voice call", live.label)
        assertEquals("Live", live.detail)
        live.onRun()
        assertEquals(2, toggled)

        assertTrue(globalPaletteCommands(paletteActions(active = false, toggle = null)).none { it.id == PaletteIds.VOICE_CALL })
    }

    @Test
    fun floatingPillShowsPhaseDotsControlsAndSettings() {
        var state by mutableStateOf(activeState())
        var current by mutableStateOf<TmuxSession?>(session("s-2"))
        setOverlay({ state }, { current })

        compose.onNodeWithTag("voice-call-pill").assertIsDisplayed()
        compose.onNodeWithContentDescription("Talking to HT Product Lead").assertIsDisplayed()
        compose.onNodeWithTag("voice-call-dots").onChildren().assertCountEquals(8)
        for (i in 0 until 8) compose.onNodeWithTag("voice-call-dot-$i").assertIsDisplayed()
        compose.onNodeWithTag("voice-call-phase").assertTextEquals("Listening")
        compose.onNodeWithTag("voice-call-hangup-btn").assertIsDisplayed().assertWidthIsEqualTo(32.dp)
        val pill = compose.onNodeWithTag("voice-call-pill").getBoundsInRoot()
        val hangup = compose.onNodeWithTag("voice-call-hangup-btn").getBoundsInRoot()
        assertTrue("hang-up must sit inside the pill on a 360dp phone", hangup.right <= pill.right && pill.right <= 360.dp)

        compose.onNodeWithTag("voice-call-settings-btn").performClick()
        compose.onNodeWithTag("voice-call-drawer-btn").performClick()
        compose.onNodeWithContentDescription("Mute").performClick()
        compose.onNodeWithTag("voice-call-hangup-btn").performClick()
        compose.runOnIdle { assertEquals(listOf("settings", "drawer", "mute", "end"), calls) }

        compose.onNodeWithTag("voice-call-settings").assertDoesNotExist()
        state = activeState(settingsOpen = true).copy(muted = true)
        compose.onNodeWithTag("voice-call-phase").assertTextEquals("Muted")
        compose.onNodeWithContentDescription("Unmute").assertIsDisplayed()
        compose.onNodeWithTag("voice-call-settings").assertIsDisplayed()
        compose.onNodeWithTag("voice-call-speed-btn").assertIsDisplayed()
        compose.onNodeWithText("1x").assertIsDisplayed()
        compose.onNodeWithTag("voice-call-follow-btn").assertIsDisplayed().assertIsEnabled()
        compose.onNodeWithTag("voice-call-speed-btn").performClick()
        compose.onNodeWithTag("voice-call-follow-btn").performClick()
        compose.runOnIdle { assertEquals(listOf("settings", "drawer", "mute", "end", "speed", "follow"), calls) }

        current = session("s-1")
        compose.onNodeWithTag("voice-call-follow-btn").assertIsNotEnabled()
        current = session("s-3", agent = "shell")
        compose.onNodeWithTag("voice-call-follow-btn").assertIsNotEnabled()
        current = null
        compose.onNodeWithTag("voice-call-follow-btn").assertIsNotEnabled()
    }

    @Test
    fun turnPauseControlShowsThePaceAndCycles() {
        var state by mutableStateOf(activeState(settingsOpen = true))
        setOverlay({ state })
        compose.onNodeWithText("Turn pause").assertIsDisplayed()
        compose.onNodeWithTag("voice-call-turn-pace").assertIsDisplayed().assertTextEquals("Balanced")
        compose.onNodeWithTag("voice-call-turn-pace").performClick()
        compose.runOnIdle { assertEquals(listOf("pace"), calls) }

        state = state.copy(turnPace = VoiceTurnPace.PATIENT)
        compose.onNodeWithTag("voice-call-turn-pace").assertTextEquals("Patient")
    }

    @Test
    fun voiceBrainControlShowsTheModelAndCycles() {
        var state by mutableStateOf(activeState(settingsOpen = true))
        setOverlay({ state })
        compose.onNodeWithText("Voice brain").assertIsDisplayed()
        compose.onNodeWithTag("voice-call-agent-model").assertIsDisplayed().assertTextEquals("Opus 5.6 Medium")
        compose.onNodeWithTag("voice-call-agent-model").performClick()
        compose.runOnIdle { assertEquals(listOf("model"), calls) }

        state = state.copy(agentModel = VoiceAgentModel.SONNET_LOW)
        compose.onNodeWithTag("voice-call-agent-model").assertTextEquals("Sonnet 5.6 Low")
    }

    @Test
    fun callChatWindowAutoScrollsOnOpenAndOnNewMessages() {
        var state by mutableStateOf(activeState(turns = 25))
        setOverlay({ state })
        compose.onNodeWithTag("voice-call-drawer").assertDoesNotExist()

        state = state.copy(drawerOpen = true)
        compose.onNodeWithTag("voice-call-drawer").assertIsDisplayed()
        compose.onNodeWithTag("voice-call-drawer-title").assertTextEquals("HT Product Lead")
        compose.onNodeWithTag("voice-call-summary-btn").assertIsDisplayed()
        compose.onNodeWithText("Turn 24").assertIsDisplayed()
        assertTrue("opening must land on the newest turn", turnIsInsideList("Turn 24"))
        assertTrue("the oldest turn must be scrolled away", !turnIsInsideList("Turn 0"))

        state = state.copy(turns = state.turns + VoiceCallTurn(VoiceTurnRole.AGENT, "Turn 25"))
        compose.onNodeWithText("Turn 25").assertIsDisplayed()
        assertTrue("a new turn must scroll into view", turnIsInsideList("Turn 25"))

        state = state.copy(summaryPosted = true, error = "Voice reply failed: timeout")
        compose.onNodeWithTag("voice-call-summary-btn").assertDoesNotExist()
        compose.onNodeWithTag("voice-call-error").assertTextEquals("Voice reply failed: timeout")
    }

    @Test
    fun callChatWindowScrollIsIsolatedFromBackgroundChat() {
        lateinit var bgState: LazyListState
        compose.setContent {
            MultipromptTheme(sunlight = false, material3 = false) {
                bgState = rememberLazyListState()
                Box(Modifier.fillMaxSize()) {
                    LazyColumn(state = bgState, modifier = Modifier.fillMaxSize().testTag("background-chat")) {
                        items(50) { index ->
                            Text("Background $index", Modifier.fillMaxWidth().height(60.dp))
                        }
                    }
                    VoiceCallOverlay(
                        state = activeState(turns = 25, drawerOpen = true),
                        currentSession = null,
                        onToggleSettings = {},
                        onToggleDrawer = {},
                        onToggleMute = {},
                        onEndCall = {},
                        onCycleSpeed = {},
                        onCycleTurnPace = {},
                        onCycleAgentModel = {},
                        onFollowCurrentSession = {},
                        onSendSummary = {},
                        modifier = Modifier.align(Alignment.TopCenter),
                    )
                }
            }
        }
        compose.onNodeWithText("Turn 24").assertIsDisplayed()

        repeat(4) { compose.onNodeWithTag("voice-call-turns").performTouchInput { swipeUp() } }
        compose.runOnIdle {
            assertEquals(0, bgState.firstVisibleItemIndex)
            assertEquals(0, bgState.firstVisibleItemScrollOffset)
        }
        repeat(12) { compose.onNodeWithTag("voice-call-turns").performTouchInput { swipeDown() } }
        compose.runOnIdle {
            assertEquals(0, bgState.firstVisibleItemIndex)
            assertEquals(0, bgState.firstVisibleItemScrollOffset)
        }
        assertTrue("the call chat window itself must have scrolled back to the first turn", turnIsInsideList("Turn 0"))
        compose.onNodeWithTag("voice-call-drawer").performTouchInput { swipeUp() }
        compose.onNodeWithTag("voice-call-pill").performTouchInput { swipeUp() }
        compose.runOnIdle {
            assertEquals(0, bgState.firstVisibleItemIndex)
            assertEquals(0, bgState.firstVisibleItemScrollOffset)
        }

        compose.onNodeWithTag("background-chat").performTouchInput {
            swipeUp(startY = bottom - 20f, endY = bottom - 260f)
        }
        compose.runOnIdle {
            assertTrue(
                "a swipe outside the call chat window must still scroll the chat",
                bgState.firstVisibleItemIndex > 0 || bgState.firstVisibleItemScrollOffset > 0,
            )
        }
    }

    @Test
    fun errorBannerShowsBelowPillWhenDrawerClosedAndTogglesDrawer() {
        var state by mutableStateOf(activeState().copy(error = "Voice reply failed: timeout"))
        setOverlay({ state })

        compose.onNodeWithTag("voice-call-drawer").assertDoesNotExist()
        compose.onNodeWithTag("voice-call-pill-error").assertIsDisplayed().assertTextEquals("Voice reply failed: timeout")
        val pill = compose.onNodeWithTag("voice-call-pill").getBoundsInRoot()
        val banner = compose.onNodeWithTag("voice-call-pill-error").getBoundsInRoot()
        assertTrue("error banner must sit below the pill", banner.top >= pill.bottom)

        compose.onNodeWithTag("voice-call-pill-error").performClick()
        compose.runOnIdle { assertEquals(listOf("drawer"), calls) }

        state = state.copy(drawerOpen = true)
        compose.onNodeWithTag("voice-call-pill-error").assertDoesNotExist()
        compose.onNodeWithTag("voice-call-error").assertTextEquals("Voice reply failed: timeout")
    }

    @Test
    fun inactiveVoiceCallRendersNothing() {
        setOverlay({ VoiceCallUiState(phase = VoiceCallPhase.OFF, drawerOpen = true, settingsOpen = true) })
        compose.onNodeWithTag("voice-call-pill").assertDoesNotExist()
        compose.onNodeWithTag("voice-call-drawer").assertDoesNotExist()
        compose.onNodeWithTag("voice-call-settings").assertDoesNotExist()
    }
}
