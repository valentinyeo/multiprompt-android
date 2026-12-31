package dev.multiprompt.companion.ui

import android.app.Application
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.multiprompt.companion.model.BoardPulse
import dev.multiprompt.companion.model.MultibotProactiveConfig
import dev.multiprompt.companion.model.TmuxSession
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w390dp-h844dp-mdpi")
class HeaderProactiveChipTest {
    @get:Rule val compose = createComposeRule()

    private val on = TmuxSession(
        "host", "Scheduled chat", 1, 0, 20, multibotSessionId = "s1", multibotAgent = "claude",
        multibotProactive = MultibotProactiveConfig(true, 60),
    )
    private val session = mutableStateOf(on)
    private var opened = 0

    private fun render(material3: Boolean) {
        compose.setContent {
            MultipromptTheme(sunlight = false, material3 = material3, readerStyle = !material3) {
                Surface(Modifier.fillMaxSize()) {
                    ReaderTopBar(
                        session = session.value,
                        modelLabel = "Claude Opus · high",
                        onModelCommand = {},
                        onOpenTerminal = {},
                        onReleaseNotes = {},
                        onMenuClick = {},
                        menuContent = {},
                        onProactive = { opened++ },
                    )
                }
            }
        }
    }

    private fun check(material3: Boolean) {
        render(material3)
        compose.onNodeWithText("1h", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("header-proactive-chip").performClick()
        compose.runOnIdle { assertEquals(1, opened) }
        listOf(
            on.copy(multibotProactive = null),
            on.copy(multibotProactive = MultibotProactiveConfig(false, 60)),
            on.copy(multibotAgent = "shell"),
        ).forEach { hidden ->
            compose.runOnIdle { session.value = hidden }
            compose.onNodeWithTag("header-proactive-chip").assertDoesNotExist()
        }
    }

    @Test fun floatingHeaderShowsTheChipOnlyWhileProactiveIsOn() = check(material3 = false)

    @Test fun materialHeaderShowsTheChipOnlyWhileProactiveIsOn() = check(material3 = true)

    @Test fun theChipSharesItsRowWithTheBoardPulse() {
        session.value = on.copy(multibotBoardPulse = BoardPulse(open = 2, loopArmed = true))
        render(material3 = false)
        compose.onNodeWithTag("reader-board-pulse-pill").assertIsDisplayed()
        compose.onNodeWithTag("header-proactive-chip").assertIsDisplayed()
    }
}
