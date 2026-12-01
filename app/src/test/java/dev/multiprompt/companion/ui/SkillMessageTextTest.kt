package dev.multiprompt.companion.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import dev.multiprompt.companion.skills.NativeSkill
import dev.multiprompt.companion.skills.NativeSkills
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SkillMessageTextTest {
    private val skills = listOf(NativeSkill("poteto-mode", "Poteto mode"), NativeSkill("ship", "Ship"))

    @Test fun sentSkillsPaintBorderlessBlueSemiboldInsteadOfAPill() {
        val text = "run /poteto-mode now"
        val spans = NativeSkills.spans(text, skills)
        val annotated = skillAnnotated(text, spans, sunlight = false, linkColor = null)
        val style = annotated.spanStyles.single { it.start == 4 }
        assertEquals(4, style.start)
        assertEquals(16, style.end)
        assertEquals(SlateAccentBlue, style.item.color)
        assertEquals(FontWeight.SemiBold, style.item.fontWeight)
        assertEquals(Color.Unspecified, style.item.background)
        assertTrue(annotated.text.contains("/poteto-mode"))
    }

    @Test fun sunlightSkillsUseTheCrispBlue() {
        val text = "/ship it"
        val spans = NativeSkills.spans(text, skills)
        val annotated = skillAnnotated(text, spans, sunlight = true, linkColor = null)
        assertEquals(SlateAccentBlueLight, annotated.spanStyles.single().item.color)
    }

    @Test fun aFindHitTintsTheSkillWithoutBoxingIt() {
        val text = "run /poteto-mode now"
        val spans = NativeSkills.spans(text, skills)
        val hit = ChatFind.Hit(0, 4, 16)
        val annotated = skillAnnotated(text, spans, sunlight = false, linkColor = null) { start, end ->
            skillStyle(false, skillHitPaint(start, end, 0, listOf(hit), hit))
        }
        val style = annotated.spanStyles.single().item
        assertEquals(FontWeight.SemiBold, style.fontWeight)
        assertEquals(SlateAccentBlue.copy(alpha = 0.38f), style.background)
    }

    @Test fun textWithoutSkillsHasNoSkillSpans() {
        assertTrue(NativeSkills.spans("plain message", skills).isEmpty())
        assertTrue(NativeSkills.spans("/unknown-command", skills).isEmpty())
    }
}
