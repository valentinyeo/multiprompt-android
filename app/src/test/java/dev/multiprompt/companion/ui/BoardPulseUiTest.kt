package dev.multiprompt.companion.ui

import android.app.Application
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.multiprompt.companion.model.BoardPulse
import dev.multiprompt.companion.model.TmuxSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w390dp-h844dp-mdpi")
class BoardPulseUiTest {
    @get:Rule val compose = createComposeRule()

    private val pulse = BoardPulse(
        board = "14063", updatedAtMs = 1_700_000_000_000L, open = 2, todo = 1, doing = 1,
        review = 0, other = 0, done1h = 0, done3h = 1, done12h = 3,
        loopArmed = true, loopName = "MBRU loop", loopEvery = "5m",
    )

    private val session = TmuxSession("host", "Board pulse chat", 1, 0, 20)

    private fun render(content: @Composable () -> Unit) {
        compose.setContent {
            MultipromptTheme(sunlight = false, readerStyle = true) {
                Surface(Modifier.fillMaxSize()) { content() }
            }
        }
    }

    @Composable
    private fun bar(session: TmuxSession, onBoardPulse: (() -> Unit)? = null) {
        ReaderTopBar(
            session = session,
            modelLabel = "Claude Opus · high",
            onModelCommand = {},
            onOpenTerminal = {},
            onReleaseNotes = {},
            onMenuClick = {},
            menuContent = {},
            onWorkers = {},
            onBoardPulse = onBoardPulse,
        )
    }

    private fun sheetText(value: String) = compose.onNode(hasText(value) and hasAnyAncestor(isDialog()))

    @Test
    fun labelAndWarningMatchDesktop() {
        assertEquals("Open 2 · Done 0/1/3 · Loop on", boardPulseLabel(pulse))
        assertEquals("Open 0 · Done 0/0/0 · Loop off", boardPulseLabel(BoardPulse()))
        assertFalse(boardPulseIsWarning(pulse))
        assertTrue(boardPulseIsWarning(BoardPulse(open = 3)))
        assertFalse(boardPulseIsWarning(BoardPulse()))
        assertEquals("Board 14063", boardPulseTitle(pulse))
        assertEquals("Board pulse", boardPulseTitle(BoardPulse()))
        assertEquals("Open: 2 (Todo 1, Doing 1, Review 0, Other 0)", boardPulseOpenLine(pulse))
        assertEquals("Done (1h / 3h / 12h): 0 / 1 / 3", boardPulseDoneLine(pulse))
    }

    @Test
    fun loopLineNamesEveryArmedShape() {
        assertEquals("Loop: off", boardPulseLoopLine(BoardPulse(open = 3)))
        assertEquals("Loop: armed", boardPulseLoopLine(BoardPulse(loopArmed = true)))
        assertEquals("Loop: every 5m (armed)", boardPulseLoopLine(BoardPulse(loopArmed = true, loopEvery = "5m")))
        assertEquals("Loop: MBRU loop (armed)", boardPulseLoopLine(BoardPulse(loopArmed = true, loopName = "MBRU loop")))
        assertEquals("Loop: MBRU loop every 5m (armed)", boardPulseLoopLine(pulse))
    }

    @Test
    fun chatBarHidesThePillUntilTheHostReportsAPulse() {
        render { bar(session) }
        compose.onNodeWithTag("reader-board-pulse-pill").assertDoesNotExist()
        compose.onNodeWithTag("reader-floating-controls", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun chatBarShowsThePulseAndOpensItsSheetOnTap() {
        var opened = 0
        render { bar(session.copy(multibotSessionId = "s1", multibotBoardPulse = pulse)) { opened++ } }
        compose.onNodeWithText("Open 2 · Done 0/1/3 · Loop on").assertIsDisplayed()
        compose.onNodeWithTag("reader-board-pulse-pill").performClick()
        compose.runOnIdle { assertEquals(1, opened) }
    }

    @Test
    fun sheetBreaksThePulseDownAndCloses() {
        var dismissals = 0
        render { BoardPulseSheet(pulse) { dismissals++ } }
        sheetText("Board 14063").assertIsDisplayed()
        sheetText("Open: 2 (Todo 1, Doing 1, Review 0, Other 0)").assertIsDisplayed()
        sheetText("Done (1h / 3h / 12h): 0 / 1 / 3").assertIsDisplayed()
        sheetText("Loop: MBRU loop every 5m (armed)").assertIsDisplayed()
        sheetText("Close").performClick()
        compose.runOnIdle { assertEquals(1, dismissals) }
    }
}
