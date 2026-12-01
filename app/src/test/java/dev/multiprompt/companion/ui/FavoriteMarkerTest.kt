package dev.multiprompt.companion.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FavoriteMarkerTest {
    @Test
    fun bookmarkMatchesTheCompactInboxSize() {
        assertEquals(14, FavoriteMarker.BOOKMARK_DP)
    }

    @Test
    fun theFavoriteMarkerCarriesNoYellowOrStarGlyph() {
        val source = File("src/main/java/dev/multiprompt/companion/ui/FavoriteMarker.kt").readText()
        assertTrue(source.contains("Icons.Outlined.Bookmark"))
        assertTrue(!source.contains("0xFFF0C44B"))
        assertTrue(!source.contains('\u2605'))
    }

    @Test
    fun mainSourcesContainNoBlackStarGlyph() {
        val files = File("src/main").walkTopDown().filter { it.isFile }.toList()
        assertTrue("Source walk must find MultipromptApp.kt", files.any { it.name == "MultipromptApp.kt" })
        val offenders = files.filter { '\u2605' in it.readText() }
        assertTrue("Black star glyph found in: ${offenders.joinToString { it.path }}", offenders.isEmpty())
    }
}
