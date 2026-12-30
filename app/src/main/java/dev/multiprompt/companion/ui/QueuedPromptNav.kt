package dev.multiprompt.companion.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.input.TextFieldValue
import dev.multiprompt.companion.reader.MultibotQueuedPrompt

internal data class QueuedPromptSelection(val queueId: String, val index: Int)

internal data class ReconciledQueuedSelection(val selection: QueuedPromptSelection?, val keptOriginal: Boolean)

internal sealed interface QueuedNavAction {
    val prompt: MultibotQueuedPrompt

    data class Edit(override val prompt: MultibotQueuedPrompt) : QueuedNavAction
    data class SendNow(override val prompt: MultibotQueuedPrompt) : QueuedNavAction
    data class Delete(override val prompt: MultibotQueuedPrompt) : QueuedNavAction
}

internal data class QueuedKeyResult(
    val consumed: Boolean,
    val nextSelection: QueuedPromptSelection?,
    val action: QueuedNavAction? = null,
)

private val modifierKeys = setOf(
    Key.CtrlLeft,
    Key.CtrlRight,
    Key.ShiftLeft,
    Key.ShiftRight,
    Key.AltLeft,
    Key.AltRight,
    Key.MetaLeft,
    Key.MetaRight,
    Key.CapsLock,
    Key.NumLock,
    Key.Function,
)

internal fun reconcileQueuedSelection(
    selection: QueuedPromptSelection?,
    prompts: List<MultibotQueuedPrompt>,
): ReconciledQueuedSelection {
    if (selection == null || prompts.isEmpty()) return ReconciledQueuedSelection(null, false)
    val kept = prompts.indexOfFirst { it.queueId == selection.queueId }
    if (kept >= 0) return ReconciledQueuedSelection(QueuedPromptSelection(selection.queueId, kept), true)
    return ReconciledQueuedSelection(selectionAt(prompts, selection.index.coerceIn(0, prompts.lastIndex)), false)
}

internal fun composerAllowsQueuedNav(field: TextFieldValue): Boolean =
    field.text.isEmpty() || (field.selection.collapsed && field.selection.start == 0)

internal fun reduceQueuedPromptKey(
    selection: QueuedPromptSelection?,
    prompts: List<MultibotQueuedPrompt>,
    field: TextFieldValue,
    pickerOpen: Boolean,
    key: Key,
    type: KeyEventType,
    isCtrlPressed: Boolean = false,
    isAltPressed: Boolean = false,
    isMetaPressed: Boolean = false,
    isShiftPressed: Boolean = false,
    isRepeat: Boolean = false,
): QueuedKeyResult {
    if (type != KeyEventType.KeyDown) return QueuedKeyResult(consumed = false, nextSelection = selection)
    if (pickerOpen || prompts.isEmpty()) return QueuedKeyResult(consumed = false, nextSelection = null)
    val reconciled = reconcileQueuedSelection(selection, prompts)
    val current = reconciled.selection
    val commandFree = !isCtrlPressed && !isAltPressed && !isMetaPressed
    val plain = commandFree && !isShiftPressed
    if (current == null) {
        if (!plain || key != Key.DirectionUp || !composerAllowsQueuedNav(field)) return QueuedKeyResult(false, null)
        return QueuedKeyResult(true, selectionAt(prompts, prompts.lastIndex))
    }
    if (key in modifierKeys) return QueuedKeyResult(false, current)
    val enter = key == Key.Enter || key == Key.NumPadEnter
    val remove = key == Key.Delete || key == Key.Backspace
    val mayAct = reconciled.keptOriginal && !isRepeat
    val prompt = prompts[current.index]
    return when {
        plain && key == Key.DirectionUp -> QueuedKeyResult(true, selectionAt(prompts, (current.index - 1).coerceAtLeast(0)))
        plain && key == Key.DirectionDown ->
            QueuedKeyResult(true, if (current.index < prompts.lastIndex) selectionAt(prompts, current.index + 1) else null)
        plain && key == Key.Escape -> QueuedKeyResult(true, null)
        enter && isCtrlPressed && !isAltPressed && !isMetaPressed ->
            if (mayAct) QueuedKeyResult(true, null, QueuedNavAction.SendNow(prompt)) else QueuedKeyResult(true, current)
        enter && plain ->
            if (mayAct) QueuedKeyResult(true, null, QueuedNavAction.Edit(prompt)) else QueuedKeyResult(true, current)
        remove && commandFree ->
            QueuedKeyResult(true, current, if (mayAct) QueuedNavAction.Delete(prompt) else null)
        else -> QueuedKeyResult(false, null)
    }
}

internal fun reduceQueuedPromptKey(
    event: KeyEvent,
    selection: QueuedPromptSelection?,
    prompts: List<MultibotQueuedPrompt>,
    field: TextFieldValue,
    pickerOpen: Boolean,
): QueuedKeyResult = reduceQueuedPromptKey(
    selection = selection,
    prompts = prompts,
    field = field,
    pickerOpen = pickerOpen,
    key = event.key,
    type = event.type,
    isCtrlPressed = event.isCtrlPressed,
    isAltPressed = event.isAltPressed,
    isMetaPressed = event.isMetaPressed,
    isShiftPressed = event.isShiftPressed,
    isRepeat = event.nativeKeyEvent.repeatCount > 0,
)

private fun selectionAt(prompts: List<MultibotQueuedPrompt>, index: Int): QueuedPromptSelection =
    QueuedPromptSelection(prompts[index].queueId, index)
