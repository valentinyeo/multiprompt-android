package dev.multiprompt.companion.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.TextUnit
import dev.multiprompt.companion.reader.MentionChat
import dev.multiprompt.companion.skills.NativeSkill
import dev.multiprompt.companion.skills.SkillSpan

internal class SkillPillText(
    private val spans: List<SkillSpan>,
    private val spanColor: Color,
) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        if (spans.isEmpty()) return TransformedText(text, OffsetMapping.Identity)
        val styled = buildAnnotatedString {
            append(text)
            spans.forEach { span ->
                if (span.start in 0 until span.end && span.end <= length) {
                    addStyle(SpanStyle(color = spanColor), span.start, span.end)
                }
            }
        }
        return TransformedText(styled, OffsetMapping.Identity)
    }
}

internal fun TextLayoutResult.scrollsInsideComposer(): Boolean =
    multiParagraph.didExceedMaxLines || lineCount > ReaderComposerMaxLines

@Composable
internal fun SkillMessageText(
    text: String,
    skills: List<NativeSkill>,
    color: Color,
    fontSize: TextUnit,
    lineHeight: TextUnit,
    sunlight: Boolean,
    modifier: Modifier = Modifier,
    linkColor: Color? = null,
    matchBase: Int = 0,
    matchHits: List<ChatFind.Hit> = emptyList(),
    activeHit: ChatFind.Hit? = null,
    colors: KitPalette = kit(),
    mentionChats: List<MentionChat> = emptyList(),
    onSessionLink: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val runs = remember(text) { MarkdownParser.parseInline(text) }
    val link = linkColor ?: terminalBlue(sunlight)
    val rendered = remember(runs, skills, sunlight, link, mentionChats) {
        markdownChatAnnotated(
            runs,
            link,
            if (sunlight) SlateInlineCodeLight else SlateInlineCode,
            if (sunlight) SlateInlineCodeBackgroundLight else SlateInlineCodeBackground,
            FontFamily.Monospace,
            mentionChats,
            onSessionLink,
            skillStyle = if (skills.isEmpty()) null else skillStyle(sunlight, SkillHitPaint.None),
            skills = skills,
            onUrlClick = { openMarkdownUrl(context, it) },
        )
    }
    val marked = remember(rendered, matchBase, matchHits, activeHit, colors) {
        rendered.marked.marking(matchBase, matchHits, activeHit, colors)
    }
    MarkdownLinkedText(
        annotated = marked,
        fontSize = fontSize,
        lineHeight = lineHeight,
        color = color,
        modifier = modifier,
        inlineContent = mentionInlineContent(rendered, fontSize, onSessionLink),
    )
}

internal fun skillAccent(sunlight: Boolean): Color = if (sunlight) SlateAccentBlueLight else SlateAccentBlue

internal fun skillStyle(sunlight: Boolean, hit: SkillHitPaint): SpanStyle = SpanStyle(
    color = when (hit) {
        SkillHitPaint.None -> skillAccent(sunlight)
        SkillHitPaint.Other -> skillAccent(sunlight)
        SkillHitPaint.Current -> if (sunlight) Color(0xFF0B3E7A) else Color(0xFFBFDBFE)
    },
    fontWeight = FontWeight.SemiBold,
    background = when (hit) {
        SkillHitPaint.None -> Color.Unspecified
        SkillHitPaint.Other -> skillAccent(sunlight).copy(alpha = 0.22f)
        SkillHitPaint.Current -> skillAccent(sunlight).copy(alpha = 0.38f)
    },
)
