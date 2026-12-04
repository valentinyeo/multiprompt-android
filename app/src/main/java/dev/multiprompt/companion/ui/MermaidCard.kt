package dev.multiprompt.companion.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val MermaidNodeText = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontSize = 11.sp,
    lineHeight = 13.sp,
)

internal object MermaidPalette {
    fun nodeFill(sunlight: Boolean): Color = if (sunlight) Color(0xFFF7F8FA) else Color(0xFF1B1F27)
    fun nodeStroke(sunlight: Boolean): Color = if (sunlight) Color(0xFF5B6472) else Color(0xFF6B7686)
    fun ink(sunlight: Boolean): Color = if (sunlight) Color(0xFF23272E) else Color(0xFFD8E1EE)
    fun edge(sunlight: Boolean): Color = if (sunlight) Color(0xFF6E7A8A) else Color(0xFF8B98AA)
    fun actor(sunlight: Boolean): Color = if (sunlight) Color(0xFFEFF2F6) else Color(0xFF20252E)
}

internal enum class MermaidView(val label: String) { DIAGRAM("Diagram"), CODE("Code") }

@Composable
internal fun MermaidDiagramCard(
    source: String,
    diagram: MermaidDiagram,
    sunlight: Boolean,
    modifier: Modifier = Modifier,
    codeText: @Composable (Modifier) -> Unit,
) {
    var view by remember(source) { mutableStateOf(MermaidView.DIAGRAM) }
    val clipboard = LocalClipboardManager.current
    Column(
        modifier.fillMaxWidth().testTag("mermaid-card"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Kit.ControlGap),
        ) {
            KitOptionPill(
                text = MermaidView.DIAGRAM.label,
                selected = view == MermaidView.DIAGRAM,
                onClick = { view = MermaidView.DIAGRAM },
                modifier = Modifier.testTag("mermaid-view-diagram"),
            )
            KitOptionPill(
                text = MermaidView.CODE.label,
                selected = view == MermaidView.CODE,
                onClick = { view = MermaidView.CODE },
                modifier = Modifier.testTag("mermaid-view-code"),
            )
            Box(Modifier.weight(1f))
            KitRoundButton(
                onClick = { clipboard.setText(AnnotatedString(source)) },
                icon = Icons.Default.ContentCopy,
                description = "Copy diagram source",
            )
        }
        if (view == MermaidView.DIAGRAM) {
            MermaidDiagramBody(diagram, sunlight, Modifier.fillMaxWidth().testTag("mermaid-diagram"))
        } else {
            Box(Modifier.fillMaxWidth().testTag("mermaid-code")) { codeText(Modifier.fillMaxWidth()) }
        }
    }
}

@Composable
internal fun MermaidDiagramBody(diagram: MermaidDiagram, sunlight: Boolean, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val ink = MermaidPalette.ink(sunlight)
    val stroke = MermaidPalette.nodeStroke(sunlight)
    val fill = MermaidPalette.nodeFill(sunlight)
    val edge = MermaidPalette.edge(sunlight)
    val actorFill = MermaidPalette.actor(sunlight)
    val scroll = rememberScrollState()
    val description = remember(diagram) { MermaidDescription.of(diagram) }
    val measure: (String) -> MermaidTextSize = { label ->
        val size = measurer.measure(AnnotatedString(label), style = MermaidNodeText, maxLines = 1).size
        with(density) { MermaidTextSize(size.width.toDp().value, size.height.toDp().value) }
    }
    Box(modifier.semantics { contentDescription = description }.horizontalScroll(scroll)) {
        when (diagram) {
            is MermaidDiagram.Flow -> {
                val layout = remember(diagram, density) { MermaidLayout.flow(diagram, measure) }
                MermaidFlowCanvas(layout, ink, stroke, fill, edge)
            }
            is MermaidDiagram.States -> {
                val layout = remember(diagram, density) { MermaidLayout.states(diagram, measure) }
                MermaidFlowCanvas(layout, ink, stroke, fill, edge)
            }
            is MermaidDiagram.Sequence -> {
                val layout = remember(diagram, density) { MermaidLayout.sequence(diagram, measure) }
                MermaidSequenceCanvas(layout, ink, actorFill, stroke, edge)
            }
        }
    }
}

@Composable
private fun MermaidFlowCanvas(
    layout: MermaidFlowLayout,
    ink: Color,
    stroke: Color,
    fill: Color,
    edge: Color,
) {
    val measurer = rememberTextMeasurer()
    Canvas(Modifier.size(layout.width.dp, layout.height.dp).testTag("mermaid-canvas")) {
        val unit = density
        layout.edges.forEach { placed ->
            val path = Path().apply {
                moveTo(placed.startX * unit, placed.startY * unit)
                lineTo(placed.endX * unit, placed.endY * unit)
            }
            drawPath(
                path,
                edge,
                style = Stroke(
                    width = if (placed.edge.stroke == MermaidStroke.THICK) 2.2f * unit else 1.3f * unit,
                    pathEffect = if (placed.edge.stroke == MermaidStroke.DOTTED) dots(unit) else null,
                ),
            )
            if (placed.edge.head) arrowHead(placed.startX, placed.startY, placed.endX, placed.endY, edge)
            if (placed.edge.label.isNotBlank()) {
                labelPill(measurer, placed.edge.label, placed.labelX, placed.labelY, ink, fill)
            }
        }
        layout.nodes.forEach { placed ->
            drawNode(measurer, placed, fill, stroke, ink)
        }
    }
}

@Composable
private fun MermaidSequenceCanvas(
    layout: MermaidSequenceLayout,
    ink: Color,
    actorFill: Color,
    actorStroke: Color,
    edge: Color,
) {
    val measurer = rememberTextMeasurer()
    Canvas(Modifier.size(layout.width.dp, layout.height.dp).testTag("mermaid-canvas")) {
        val unit = density
        val top = MermaidLayout.Padding * unit
        val bottom = (layout.height - MermaidLayout.Padding) * unit
        layout.actors.forEach { placed ->
            val center = placed.centerX * unit
            val width = placed.width * unit
            val height = layout.actorHeight * unit
            drawLine(edge, Offset(center, top + height), Offset(center, bottom), strokeWidth = 1.1f * unit)
            drawRoundRect(actorFill, Offset(center - width / 2f, top), Size(width, height), CornerRadius(6f * unit))
            drawRoundRect(actorStroke, Offset(center - width / 2f, top), Size(width, height), CornerRadius(6f * unit), style = Stroke(1.2f * unit))
            centered(measurer, placed.actor.label, placed.centerX, MermaidLayout.Padding + layout.actorHeight / 2f, ink)
        }
        layout.steps.forEach { step ->
            val y = step.y * unit
            drawLine(
                edge,
                Offset(step.fromX * unit, y),
                Offset(step.toX * unit, y),
                strokeWidth = 1.3f * unit,
                pathEffect = if (step.step.dotted) dots(unit) else null,
            )
            arrowHead(step.fromX, step.y, step.toX, step.y, edge)
            centered(measurer, step.step.message, (step.fromX + step.toX) / 2f, step.y - 8f, ink)
        }
    }
}

private fun dots(unit: Float): PathEffect = PathEffect.dashPathEffect(floatArrayOf(5f * unit, 4f * unit))

private fun DrawScope.centered(measurer: TextMeasurer, label: String, centerX: Float, centerY: Float, ink: Color) {
    val layout = measurer.measure(
        AnnotatedString(label),
        style = MermaidNodeText.copy(color = ink),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    val unit = density
    drawText(layout, topLeft = Offset(centerX * unit - layout.size.width / 2f, centerY * unit - layout.size.height / 2f))
}

private fun DrawScope.labelPill(measurer: TextMeasurer, label: String, centerX: Float, centerY: Float, ink: Color, fill: Color) {
    val layout = measurer.measure(
        AnnotatedString(label),
        style = MermaidNodeText.copy(color = ink),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    val unit = density
    val width = layout.size.width.toFloat()
    val height = layout.size.height.toFloat()
    val left = centerX * unit - width / 2f
    val top = centerY * unit - height / 2f
    drawRoundRect(fill, Offset(left - 3f * unit, top - unit), Size(width + 6f * unit, height + 2f * unit), CornerRadius(4f * unit))
    clipRect(left, top, left + width, top + height) { drawText(layout, topLeft = Offset(left, top)) }
}

private fun DrawScope.drawNode(measurer: TextMeasurer, placed: MermaidPlacedNode, fill: Color, stroke: Color, ink: Color) {
    val unit = density
    val left = placed.left * unit
    val top = placed.top * unit
    val width = placed.width * unit
    val height = placed.height * unit
    val line = Stroke(1.2f * unit)
    val center = Offset(left + width / 2f, top + height / 2f)
    when (placed.node.shape) {
        MermaidShape.RECT -> {
            drawRoundRect(fill, Offset(left, top), Size(width, height), CornerRadius(6f * unit))
            drawRoundRect(stroke, Offset(left, top), Size(width, height), CornerRadius(6f * unit), style = line)
        }
        MermaidShape.ROUND, MermaidShape.STADIUM -> {
            val radius = if (placed.node.shape == MermaidShape.ROUND) height / 2f else height / 2.6f
            drawRoundRect(fill, Offset(left, top), Size(width, height), CornerRadius(radius, radius))
            drawRoundRect(stroke, Offset(left, top), Size(width, height), CornerRadius(radius, radius), style = line)
        }
        MermaidShape.DIAMOND -> {
            drawPath(diamond(left, top, width, height), fill)
            drawPath(diamond(left, top, width, height), stroke, style = line)
        }
        MermaidShape.CIRCLE -> {
            val radius = minOf(width, height) / 2f
            drawCircle(fill, radius = radius, center = center)
            drawCircle(stroke, radius = radius, center = center, style = line)
        }
        MermaidShape.START -> {
            drawCircle(ink, radius = minOf(width, height) / 2f * 0.62f, center = center)
            return
        }
        MermaidShape.END -> {
            drawCircle(ink, radius = minOf(width, height) / 2f * 0.62f, center = center)
            drawCircle(fill, radius = minOf(width, height) / 2f * 0.42f, center = center)
            return
        }
    }
    if (placed.node.label.isNotBlank()) {
        centered(measurer, placed.node.label, placed.centerX, placed.centerY, ink)
    }
}

private fun diamond(left: Float, top: Float, width: Float, height: Float): Path = Path().apply {
    moveTo(left + width / 2f, top)
    lineTo(left + width, top + height / 2f)
    lineTo(left + width / 2f, top + height)
    lineTo(left, top + height / 2f)
    close()
}

private fun DrawScope.arrowHead(fromX: Float, fromY: Float, toX: Float, toY: Float, color: Color) {
    val unit = density
    val angle = kotlin.math.atan2(toY - fromY, toX - fromX)
    if (angle.isNaN()) return
    val size = 6f * unit
    val tip = Offset(toX * unit, toY * unit)
    val spread = 0.42f
    val left = Offset(tip.x - size * kotlin.math.cos(angle - spread), tip.y - size * kotlin.math.sin(angle - spread))
    val right = Offset(tip.x - size * kotlin.math.cos(angle + spread), tip.y - size * kotlin.math.sin(angle + spread))
    drawPath(
        Path().apply {
            moveTo(tip.x, tip.y)
            lineTo(left.x, left.y)
            lineTo(right.x, right.y)
            close()
        },
        color,
    )
}

internal object MermaidDescription {
    fun of(diagram: MermaidDiagram): String = when (diagram) {
        is MermaidDiagram.Flow -> "Mermaid flowchart with ${diagram.nodes.size} steps and ${diagram.edges.size} links"
        is MermaidDiagram.States -> "Mermaid state diagram with ${diagram.nodes.size} states and ${diagram.edges.size} transitions"
        is MermaidDiagram.Sequence -> "Mermaid sequence diagram with ${diagram.actors.size} participants and ${diagram.steps.size} messages"
    }
}
