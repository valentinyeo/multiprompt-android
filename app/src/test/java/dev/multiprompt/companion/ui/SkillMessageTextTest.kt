package dev.multiprompt.companion.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import dev.multiprompt.companion.skills.NativeSkill
import dev.multiprompt.companion.skills.NativeSkills
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SkillMessageTextTest {
    private val skills = listOf(NativeSkill("poteto-mode", "Poteto mode"), NativeSkill("ship", "Ship"))

    private fun rendered(
        text: String,
        sunlight: Boolean = false,
        style: SpanStyle? = skillStyle(sunlight, SkillHitPaint.None),
    ) = markdownChatAnnotated(
        MarkdownParser.parseInline(text),
        SlateAccentBlue,
        SlateInlineCode,
        SlateInlineCodeBackground,
        FontFamily.Monospace,
        emptyList(),
        null,
        null,
        style,
        skills,
    )

    @Test fun sentSkillsPaintBorderlessBlueSemiboldInsteadOfAPill() {
        val annotated = rendered("run /poteto-mode now").marked
        val style = annotated.spanStyles.single { it.start == 4 && it.item.fontWeight == FontWeight.SemiBold }
        assertEquals(4, style.start)
        assertEquals(16, style.end)
        assertEquals(SlateAccentBlue, style.item.color)
        assertEquals(FontWeight.SemiBold, style.item.fontWeight)
        assertEquals(Color.Unspecified, style.item.background)
        assertTrue(annotated.text.contains("/poteto-mode"))
    }

    @Test fun sunlightSkillsUseTheCrispBlue() {
        val annotated = rendered("/ship it", sunlight = true).marked
        val accented = annotated.spanStyles.filter { it.item.color == SlateAccentBlueLight }
        assertEquals(1, accented.size)
        assertEquals(0, accented.single().start)
        assertEquals(5, accented.single().end)
    }

    @Test fun aFindHitTintsTheSkillWithoutBoxingIt() {
        val hit = ChatFind.Hit(0, 4, 16)
        val style = skillStyle(false, skillHitPaint(4, 16, 0, listOf(hit), hit))
        val annotated = rendered("run /poteto-mode now", style = style).marked
        val spanStyle = annotated.spanStyles.single { it.start == 4 && it.item.fontWeight == FontWeight.SemiBold }.item
        assertEquals(FontWeight.SemiBold, spanStyle.fontWeight)
        assertEquals(SlateAccentBlue.copy(alpha = 0.38f), spanStyle.background)
    }

    @Test fun composerSkillTextIsBorderlessAccentInsteadOfAPill() {
        val text = "Please /review-native this"
        val spans = NativeSkills.spans(text, listOf(NativeSkill("review-native", "Review")))
        val transformed = SkillPillText(spans, SlateAccentBlueLight).filter(AnnotatedString(text))
        val style = transformed.text.spanStyles.single { it.start == 7 }
        assertEquals(7, style.start)
        assertEquals(21, style.end)
        assertEquals(SlateAccentBlueLight, style.item.color)
        assertEquals(Color.Unspecified, style.item.background)
    }

    @Test fun userBubbleInlineCodeKeepsTheSlateMonospaceAfterSkills() {
        val annotated = rendered("see `config.json` now").marked
        val code = annotated.spanStyles.single { it.start == 4 && it.item.fontFamily == FontFamily.Monospace }
        assertEquals(15, code.end)
        assertEquals(SlateInlineCode, code.item.color)
        assertEquals(SlateInlineCodeBackground, code.item.background)
    }

    @Test fun aSkillInsideInlineCodeIsNeverAccented() {
        val annotated = rendered("run `/poteto-mode` raw").marked
        assertTrue(annotated.spanStyles.none { it.item.fontWeight == FontWeight.SemiBold })
    }

    @Test fun textWithoutSkillsHasNoSkillSpans() {
        assertTrue(NativeSkills.spans("plain message", skills).isEmpty())
        assertTrue(NativeSkills.spans("/unknown-command", skills).isEmpty())
    }
}
