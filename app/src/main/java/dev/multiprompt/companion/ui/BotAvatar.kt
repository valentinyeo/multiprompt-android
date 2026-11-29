package dev.multiprompt.companion.ui

import androidx.compose.ui.graphics.Color

internal const val BOT_COLORS = 8

private val botColors = longArrayOf(0xFF8FCB6B, 0xFFE9875A, 0xFFE8C65A, 0xFF6F9FE0, 0xFFA77FE0, 0xFFE77B98, 0xFF5CCFC0, 0xFFEDEDED)

internal fun botColor(index: Int): Color = Color(botColors[index.mod(BOT_COLORS)])

internal fun botPaletteColor(index: Int?): Int? = index?.takeIf { it in 0 until BOT_COLORS }
