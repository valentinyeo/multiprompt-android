package dev.multiprompt.companion.ui

import android.app.Application
import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import dev.multiprompt.companion.reader.MultibotQueuedPrompt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w390dp-h844dp-mdpi")
class QueuedPromptNavTest {
    @get:Rule val compose = createComposeRule()

    private val first = MultibotQueuedPrompt("q1", "First")
    private val second = MultibotQueuedPrompt("q2", "Second")
    private val third = MultibotQueuedPrompt("q3", "Third")
    private val queue = listOf(first, second, third)
    private val empty = TextFieldValue("")

    private fun at(index: Int, prompts: List<MultibotQueuedPrompt> = queue) =
        QueuedPromptSelection(prompts[index].queueId, index)

    private fun press(
        key: Key,
        selection: QueuedPromptSelection? = null,
        prompts: List<MultibotQueuedPrompt> = queue,
        field: TextFieldValue = empty,
        pickerOpen: Boolean = false,
        type: KeyEventType = KeyEventType.KeyDown,
        ctrl: Boolean = false,
        alt: Boolean = false,
        meta: Boolean = false,
        shift: Boolean = false,
        repeat: Boolean = false,
    ) = reduceQueuedPromptKey(
        selection = selection,
        prompts = prompts,
        field = field,
        pickerOpen = pickerOpen,
        key = key,
        type = type,
        isCtrlPressed = ctrl,
        isAltPressed = alt,
        isMetaPressed = meta,
        isShiftPressed = shift,
        isRepeat = repeat,
    )

    @Test fun upFromAnEmptyComposerOrTheVeryStartSelectsTheBottomMessage() {
        val selected = QueuedKeyResult(true, at(2))
        assertEquals(selected, press(Key.DirectionUp))
        assertEquals(selected, press(Key.DirectionUp, field = TextFieldValue("draft", TextRange(0))))
    }

    @Test fun upInsideADraftOrWithAModifierStaysInTheComposer() {
        val ignored = QueuedKeyResult(false, null)
        assertEquals(ignored, press(Key.DirectionUp, field = TextFieldValue("draft", TextRange(2))))
        assertEquals(ignored, press(Key.DirectionUp, field = TextFieldValue("draft", TextRange(0, 3))))
        assertEquals(ignored, press(Key.DirectionUp, ctrl = true))
        assertEquals(ignored, press(Key.DirectionUp, alt = true))
        assertEquals(ignored, press(Key.DirectionUp, meta = true))
        assertEquals(ignored, press(Key.DirectionUp, shift = true))
        assertEquals(ignored, press(Key.DirectionUp, prompts = emptyList()))
        assertEquals(ignored, press(Key.Enter))
        assertEquals(ignored, press(Key.Delete))
    }

    @Test fun arrowsStepThroughTheQueueAndLeaveAtTheBottom() {
        assertEquals(QueuedKeyResult(true, at(1)), press(Key.DirectionUp, at(2)))
        assertEquals(QueuedKeyResult(true, at(0)), press(Key.DirectionUp, at(1)))
        assertEquals(QueuedKeyResult(true, at(0)), press(Key.DirectionUp, at(0)))
        assertEquals(QueuedKeyResult(true, at(1)), press(Key.DirectionDown, at(0)))
        assertEquals(QueuedKeyResult(true, null), press(Key.DirectionDown, at(2)))
        assertEquals(QueuedKeyResult(true, null), press(Key.Escape, at(1)))
    }

    @Test fun enterEditsAndControlEnterSendsTheSelectedMessage() {
        listOf(Key.Enter, Key.NumPadEnter).forEach { enter ->
            assertEquals(QueuedKeyResult(true, null, QueuedNavAction.Edit(second)), press(enter, at(1)))
            assertEquals(QueuedKeyResult(true, null, QueuedNavAction.SendNow(second)), press(enter, at(1), ctrl = true))
            assertEquals(QueuedKeyResult(true, at(1)), press(enter, at(1), repeat = true))
            assertEquals(QueuedKeyResult(true, at(1)), press(enter, at(1), ctrl = true, repeat = true))
        }
    }

    @Test fun pressingControlItselfKeepsTheSelectionForControlEnter() {
        val up = press(Key.DirectionUp)
        val released = press(Key.DirectionUp, up.nextSelection, type = KeyEventType.KeyUp)
        assertEquals(QueuedKeyResult(false, at(2)), released)
        val control = press(Key.CtrlLeft, released.nextSelection, ctrl = true)
        assertEquals(QueuedKeyResult(false, at(2)), control)
        assertEquals(QueuedNavAction.SendNow(third), press(Key.Enter, control.nextSelection, ctrl = true).action)
    }

    @Test fun deleteRemovesOnceAndIgnoresAHeldKey() {
        listOf(Key.Delete, Key.Backspace).forEach { delete ->
            assertEquals(QueuedKeyResult(true, at(1), QueuedNavAction.Delete(second)), press(delete, at(1)))
            assertEquals(QueuedKeyResult(true, at(1)), press(delete, at(1), repeat = true))
        }
    }

    @Test fun aDrainedMessageNeverRedirectsTheKeyToItsNeighbour() {
        val drained = listOf(first, third)
        val neighbour = at(1, drained)
        listOf(
            Triple(Key.Enter, false, QueuedNavAction.Edit(third)),
            Triple(Key.Enter, true, QueuedNavAction.SendNow(third)),
            Triple(Key.Delete, false, QueuedNavAction.Delete(third)),
        ).forEach { (key, ctrl, expected) ->
            val moved = press(key, at(1), drained, ctrl = ctrl)
            assertEquals(QueuedKeyResult(true, neighbour), moved)
            assertNull(press(key, moved.nextSelection, drained, ctrl = ctrl, repeat = true).action)
            assertEquals(expected, press(key, moved.nextSelection, drained, ctrl = ctrl).action)
        }
    }

    @Test fun reconcilingFollowsTheMessageThenClampsThenClears() {
        assertEquals(ReconciledQueuedSelection(null, false), reconcileQueuedSelection(null, queue))
        assertEquals(ReconciledQueuedSelection(null, false), reconcileQueuedSelection(at(1), emptyList()))
        assertEquals(
            ReconciledQueuedSelection(QueuedPromptSelection("q3", 1), true),
            reconcileQueuedSelection(at(2), listOf(second, third)),
        )
        assertEquals(
            ReconciledQueuedSelection(QueuedPromptSelection("q2", 1), false),
            reconcileQueuedSelection(at(2), listOf(first, second)),
        )
    }

    @Test fun typingClearsTheSelectionAndReachesTheComposer() {
        assertEquals(QueuedKeyResult(false, null), press(Key.A, at(1)))
        assertEquals(QueuedKeyResult(false, null), press(Key.A, at(1), shift = true))
    }

    @Test fun anOpenPickerKeepsTheArrowKeys() {
        assertEquals(QueuedKeyResult(false, null), press(Key.DirectionUp, pickerOpen = true))
        assertFalse(press(Key.Enter, at(1), pickerOpen = true).consumed)
    }

    @Test fun nativeKeyEventsCarryModifiersAndRepeats() {
        fun native(code: Int, repeat: Int, meta: Int) = reduceQueuedPromptKey(
            event = KeyEvent(AndroidKeyEvent(0L, 0L, AndroidKeyEvent.ACTION_DOWN, code, repeat, meta)),
            selection = at(1),
            prompts = queue,
            field = empty,
            pickerOpen = false,
        )
        val control = AndroidKeyEvent.META_CTRL_ON or AndroidKeyEvent.META_CTRL_LEFT_ON
        assertEquals(QueuedNavAction.SendNow(second), native(AndroidKeyEvent.KEYCODE_ENTER, 0, control).action)
        assertEquals(QueuedNavAction.Delete(second), native(AndroidKeyEvent.KEYCODE_FORWARD_DEL, 0, 0).action)
        val held = native(AndroidKeyEvent.KEYCODE_FORWARD_DEL, 1, 0)
        assertTrue(held.consumed)
        assertNull(held.action)
    }

    @Test fun trayMarksOnlyTheSelectedRowAndKeepsItsTags() {
        var selectedId by mutableStateOf<String?>(null)
        compose.setContent {
            MultipromptTheme(sunlight = false) {
                Surface {
                    QueuedPromptTray(
                        prompts = listOf(first, second),
                        onSendNow = {},
                        onEdit = {},
                        onDelete = {},
                        selectedQueueId = selectedId,
                    )
                }
            }
        }
        val rows = compose.onAllNodesWithTag("queued-item")
        rows.assertCountEquals(2)
        compose.onAllNodes(isSelected()).assertCountEquals(0)
        compose.runOnIdle { selectedId = "q2" }
        rows.assertCountEquals(2)
        rows[0].assertIsNotSelected()
        rows[1].assertIsSelected()
        compose.onAllNodes(isSelected()).assertCountEquals(1)
    }
}
