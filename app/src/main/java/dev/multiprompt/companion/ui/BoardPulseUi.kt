package dev.multiprompt.companion.ui

import dev.multiprompt.companion.model.BoardPulse

internal fun boardPulseLabel(pulse: BoardPulse): String =
    "Open ${pulse.open} · Done ${pulse.done1h}/${pulse.done3h}/${pulse.done12h} · Loop ${if (pulse.loopArmed) "on" else "off"}"

internal fun boardPulseIsWarning(pulse: BoardPulse): Boolean = !pulse.loopArmed && pulse.open > 0

internal fun boardPulseTitle(pulse: BoardPulse): String = if (pulse.board.isBlank()) "Board pulse" else "Board ${pulse.board}"

internal fun boardPulseOpenLine(pulse: BoardPulse): String =
    "Open: ${pulse.open} (Todo ${pulse.todo}, Doing ${pulse.doing}, Review ${pulse.review}, Other ${pulse.other})"

internal fun boardPulseDoneLine(pulse: BoardPulse): String =
    "Done (1h / 3h / 12h): ${pulse.done1h} / ${pulse.done3h} / ${pulse.done12h}"

internal fun boardPulseLoopLine(pulse: BoardPulse): String = when {
    !pulse.loopArmed -> "Loop: off"
    pulse.loopName.isBlank() && pulse.loopEvery.isBlank() -> "Loop: armed"
    pulse.loopName.isBlank() -> "Loop: every ${pulse.loopEvery} (armed)"
    pulse.loopEvery.isBlank() -> "Loop: ${pulse.loopName} (armed)"
    else -> "Loop: ${pulse.loopName} every ${pulse.loopEvery} (armed)"
}
