package dev.multiprompt.companion.ui

import android.app.Application
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import dev.multiprompt.companion.model.MultibotProactiveConfig
import dev.multiprompt.companion.model.TmuxSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w390dp-h844dp-mdpi")
class ProactiveModeSheetTest {
    @get:Rule val compose = createComposeRule()

    private val calls = mutableListOf<Pair<MultibotProactiveConfig?, Boolean>>()
    private var dismissals = 0

    private fun render(current: MultibotProactiveConfig?) {
        compose.setContent {
            MultipromptTheme(sunlight = false, readerStyle = true) {
                Surface(Modifier.fillMaxSize()) {
                    ProactiveModeSheet(current, { config, runNow -> calls += config to runNow }) { dismissals++ }
                }
            }
        }
    }

    @Test
    fun enablingSendsTheChosenCadenceAndGoal() {
        render(null)
        compose.onNodeWithTag("proactive-cadence-60").assertIsSelected()
        compose.onNodeWithTag("proactive-turn-off").assertDoesNotExist()
        compose.onNodeWithTag("proactive-cadence-1440").performScrollTo().performClick()
        compose.onNodeWithTag("proactive-cadence-1440").assertIsSelected()
        compose.onNodeWithContentDescription("Goal (optional)").performTextReplacement("  Watch CI ")
        compose.onNodeWithTag("proactive-save").performClick()
        compose.runOnIdle {
            assertEquals(listOf(MultibotProactiveConfig(true, 1440, "Watch CI") to false), calls)
            assertEquals(1, dismissals)
        }
    }

    @Test
    fun runNowKeepsTheSavedScheduleAndGoal() {
        render(MultibotProactiveConfig(true, 30, "Watch CI", lastRunMs = 7L, nextRunMs = 9L))
        compose.onNodeWithTag("proactive-cadence-30").assertIsSelected()
        compose.onNodeWithContentDescription("Goal (optional)").assertTextEquals("Watch CI")
        compose.onNodeWithTag("proactive-run-now").performClick()
        compose.runOnIdle {
            assertEquals(listOf(MultibotProactiveConfig(true, 30, "Watch CI", lastRunMs = 7L) to true), calls)
        }
    }

    @Test
    fun turningOffClearsTheSchedule() {
        render(MultibotProactiveConfig(true, 90))
        compose.onNodeWithTag("proactive-cadence-90").assertIsSelected()
        compose.onNodeWithTag("proactive-turn-off").performClick()
        compose.runOnIdle {
            assertEquals(listOf<Pair<MultibotProactiveConfig?, Boolean>>(null to false), calls)
            assertEquals(1, dismissals)
        }
    }

    @Test
    fun paletteOffersProactiveModeOnlyForNonShellMultibotChats() {
        var opened = 0
        val actions = PaletteActions(
            newSession = {}, newWorkspace = {}, openSettings = {}, voiceSettings = {}, setTheme = {},
            selectBucket = {}, unreadOnly = false, toggleUnreadOnly = {}, refresh = {}, aiUsage = {},
            releaseNotes = {}, account = PaletteAccount(true, {}, {}), theme = AppTheme.DARK,
        )
        fun command(session: TmuxSession) =
            chatPaletteCommands(session, actions, PaletteChatActions(proactive = { opened++ }))
                .singleOrNull { it.label == "Proactive mode" }
        val tmux = TmuxSession("host", "chat", 1, 0, 20)
        val chat = tmux.copy(multibotSessionId = "s1", multibotAgent = "claude")
        assertNull(command(tmux))
        assertNull(command(chat.copy(multibotAgent = "shell")))
        assertEquals("Schedule periodic check-ins", command(chat)!!.detail)
        val config = MultibotProactiveConfig(true, 30)
        assertEquals("Every 30m", command(chat.copy(multibotProactive = config))!!.detail)
        assertEquals("Schedule periodic check-ins", command(chat.copy(multibotProactive = config.copy(enabled = false)))!!.detail)
        command(chat)!!.onRun()
        assertEquals(1, opened)
    }
}
