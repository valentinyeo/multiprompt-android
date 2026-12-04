package dev.multiprompt.companion.ui

internal enum class MermaidDirection { TOP_DOWN, BOTTOM_UP, LEFT_RIGHT, RIGHT_LEFT }

internal enum class MermaidShape { RECT, ROUND, DIAMOND, CIRCLE, STADIUM, START, END }

internal enum class MermaidStroke { SOLID, DOTTED, THICK }

internal data class MermaidNode(
    val id: String,
    val label: String,
    val shape: MermaidShape = MermaidShape.RECT,
)

internal data class MermaidEdge(
    val from: String,
    val to: String,
    val label: String = "",
    val stroke: MermaidStroke = MermaidStroke.SOLID,
    val head: Boolean = true,
)

internal data class MermaidActor(val id: String, val label: String, val actor: Boolean = false)

internal data class MermaidStep(val from: String, val to: String, val message: String, val dotted: Boolean = false)

internal sealed interface MermaidDiagram {
    data class Flow(
        val direction: MermaidDirection,
        val nodes: List<MermaidNode>,
        val edges: List<MermaidEdge>,
    ) : MermaidDiagram

    data class Sequence(
        val actors: List<MermaidActor>,
        val steps: List<MermaidStep>,
    ) : MermaidDiagram

    data class States(
        val nodes: List<MermaidNode>,
        val edges: List<MermaidEdge>,
    ) : MermaidDiagram

    companion object {
        fun parse(source: String): MermaidDiagram? = MermaidParser.parse(source)
    }
}

internal object MermaidParser {
    private const val START_ID = "*start"
    private const val END_ID = "*end"

    private val FLOW_SKIP = setOf(
        "subgraph", "end", "direction", "style", "classdef", "class", "linkstyle", "click",
        "acctitle", "accdescr", "title", "callback", "link",
    )

    private val SEQUENCE_SKIP = setOf(
        "autonumber", "activate", "deactivate", "loop", "alt", "opt", "par", "and", "else",
        "end", "critical", "option", "rect", "break", "note", "title", "box", "create", "destroy",
        "links", "link", "properties",
    )

    private val STATE_SKIP = setOf("state", "direction", "classdef", "class", "note", "scale", "hide", "style", "title")

    private val ID = Regex("^[\\p{L}\\p{N}_.]+")
    private val QUOTED = Regex("^\"(.*)\"$")
    private val SEQUENCE_DECL = Regex("^(participant|actor)\\s+([\\p{L}\\p{N}_.]+)(?:\\s+as\\s+(.+))?$")
    private val SEQUENCE_ARROW = Regex("^([\\p{L}\\p{N}_.]+)\\s*(-->>|->>|-->|->)\\s*([\\p{L}\\p{N}_.]+)\\s*:\\s*(.*)$")
    private val STATE_ARROW = Regex("^(\\[\\*\\]|[\\p{L}\\p{N}_.]+)\\s*-->\\s*(\\[\\*\\]|[\\p{L}\\p{N}_.]+)\\s*(?::\\s*(.*))?$")
    private val STATE_LABEL = Regex("^state\\s+\"(.+)\"\\s+as\\s+([\\p{L}\\p{N}_.]+)$")

    private val PLAIN_LINKS = listOf(
        "-.->" to MermaidStroke.DOTTED,
        "==>" to MermaidStroke.THICK,
        "-->" to MermaidStroke.SOLID,
        "---" to MermaidStroke.SOLID,
        "-.-" to MermaidStroke.DOTTED,
        "===" to MermaidStroke.THICK,
        "--" to MermaidStroke.SOLID,
        "==" to MermaidStroke.THICK,
    )

    private val DOTTED_LABEL = Regex("^-\\.\\s*(.+?)\\s*\\.-(>?)")
    private val THICK_LABEL = Regex("^==\\s*(.+?)\\s*==(>?)")
    private val SPACED_LABEL = Regex("^--\\s+(.+?)\\s+--+(>?)")
    private val TIGHT_LABEL = Regex("^--([^->|]+?)-{2,}(>?)")
    private val PIPE_LABEL = Regex("^\\|([^|]*)\\|")

    fun parse(source: String): MermaidDiagram? {
        val lines = source.replace("\r\n", "\n").replace('\r', '\n')
            .split('\n')
            .map(String::trim)
            .filter { it.isNotEmpty() && !it.startsWith("%%") }
        val header = lines.firstOrNull() ?: return null
        val body = lines.drop(1)
        return when (header.substringBefore(' ').lowercase()) {
            "graph", "flowchart" -> flow(header, body)
            "sequencediagram" -> sequence(body)
            "statediagram", "statediagram-v2" -> states(body)
            else -> null
        }
    }

    private fun flow(header: String, body: List<String>): MermaidDiagram.Flow? {
        val direction = direction(header) ?: return null
        val nodes = LinkedHashMap<String, MermaidNode>()
        val edges = ArrayList<MermaidEdge>()
        body.forEach { line ->
            for (statement in line.split(';').map(String::trim)) {
                if (statement.isEmpty() || skipped(statement, FLOW_SKIP)) continue
                if (!flowStatement(statement, nodes, edges)) return null
            }
        }
        if (nodes.isEmpty()) return null
        return MermaidDiagram.Flow(direction, nodes.values.toList(), edges)
    }

    private fun flowStatement(
        statement: String,
        nodes: MutableMap<String, MermaidNode>,
        edges: MutableList<MermaidEdge>,
    ): Boolean {
        val first = readNode(statement, 0) ?: return false
        var previous = declare(first, nodes)
        var cursor = first.end
        while (true) {
            while (cursor < statement.length && statement[cursor].isWhitespace()) cursor++
            if (cursor >= statement.length) return true
            val link = readLink(statement, cursor) ?: return false
            cursor = link.end
            val next = readNode(statement, cursor) ?: return false
            cursor = next.end
            val target = declare(next, nodes)
            edges += MermaidEdge(previous.id, target.id, link.label, link.stroke, link.head)
            previous = target
        }
    }

    private data class NodeRef(val id: String, val label: String, val shape: MermaidShape, val end: Int) {
        val declared: MermaidNode get() = MermaidNode(id, label, shape)
    }

    private data class Link(val label: String, val stroke: MermaidStroke, val head: Boolean, val end: Int)

    private fun declare(ref: NodeRef, nodes: MutableMap<String, MermaidNode>): MermaidNode {
        val existing = nodes[ref.id]
        val merged = if (existing == null || (existing.label == existing.id && ref.label != ref.id)) ref.declared else existing
        nodes[ref.id] = merged
        return merged
    }

    private fun readNode(statement: String, from: Int): NodeRef? {
        var start = from
        while (start < statement.length && statement[start].isWhitespace()) start++
        val match = ID.find(statement.substring(start)) ?: return null
        val id = match.value
        var end = start + match.value.length
        while (end < statement.length && statement[end] == ' ') end++
        val shape = statement.getOrNull(end) ?: return NodeRef(id, id, MermaidShape.RECT, end)
        return when {
            statement.startsWith("((", end) -> wrapped(statement, id, end, "((", "))", MermaidShape.CIRCLE)
            statement.startsWith("([", end) -> wrapped(statement, id, end, "([", "])", MermaidShape.STADIUM)
            shape == '(' -> wrapped(statement, id, end, "(", ")", MermaidShape.ROUND)
            shape == '[' -> wrapped(statement, id, end, "[", "]", MermaidShape.RECT)
            shape == '{' -> wrapped(statement, id, end, "{", "}", MermaidShape.DIAMOND)
            else -> NodeRef(id, id, MermaidShape.RECT, end)
        }
    }

    private fun wrapped(
        statement: String,
        id: String,
        start: Int,
        open: String,
        close: String,
        shape: MermaidShape,
    ): NodeRef? {
        val bodyStart = start + open.length
        val bodyEnd = statement.indexOf(close, bodyStart)
        if (bodyEnd < 0) return null
        val raw = statement.substring(bodyStart, bodyEnd).trim()
        val label = QUOTED.find(raw)?.groupValues?.get(1)?.trim() ?: raw
        return NodeRef(id, label, shape, bodyEnd + close.length)
    }

    private fun readLink(statement: String, from: Int): Link? {
        val rest = statement.substring(from)
        labeled(DOTTED_LABEL, rest)?.let { return Link(it.label, MermaidStroke.DOTTED, it.head, from + it.end) }
        labeled(THICK_LABEL, rest)?.let { return Link(it.label, MermaidStroke.THICK, it.head, from + it.end) }
        labeled(SPACED_LABEL, rest)?.let { return Link(it.label, MermaidStroke.SOLID, it.head, from + it.end) }
        labeled(TIGHT_LABEL, rest)?.let { return Link(it.label, MermaidStroke.SOLID, it.head, from + it.end) }
        val plain = PLAIN_LINKS.firstOrNull { rest.startsWith(it.first) } ?: return null
        val token = plain.first
        var end = from + token.length
        val pipe = PIPE_LABEL.find(statement.substring(end))
        var label = ""
        if (pipe != null) {
            label = pipe.groupValues[1].trim()
            end += pipe.value.length
        }
        return Link(label, plain.second, token.endsWith(">"), end)
    }

    private data class Labeled(val label: String, val head: Boolean, val end: Int)

    private fun labeled(pattern: Regex, rest: String): Labeled? {
        val match = pattern.find(rest) ?: return null
        val label = match.groupValues[1].trim()
        if (label.isEmpty()) return null
        return Labeled(label, match.groupValues.getOrNull(2)?.isNotEmpty() == true, match.value.length)
    }

    private fun direction(header: String): MermaidDirection? {
        val tokens = header.replace(";", " ").split(' ').filter(String::isNotBlank)
        if (tokens.isEmpty() || tokens.first().lowercase() !in setOf("graph", "flowchart")) return null
        val extra = tokens.drop(1)
        if (extra.size > 1) return null
        return when (extra.firstOrNull()?.uppercase() ?: "TD") {
            "TD", "TB" -> MermaidDirection.TOP_DOWN
            "BT" -> MermaidDirection.BOTTOM_UP
            "LR" -> MermaidDirection.LEFT_RIGHT
            "RL" -> MermaidDirection.RIGHT_LEFT
            else -> null
        }
    }

    private fun sequence(body: List<String>): MermaidDiagram.Sequence? {
        val actors = LinkedHashMap<String, MermaidActor>()
        val steps = ArrayList<MermaidStep>()
        fun actor(id: String, label: String = id, isActor: Boolean = false) {
            val existing = actors[id]
            if (existing == null || (existing.label == id && label != id)) {
                actors[id] = MermaidActor(id, label, isActor || existing?.actor == true)
            }
        }
        for (line in body) {
            if (skipped(line, SEQUENCE_SKIP)) continue
            val declaration = SEQUENCE_DECL.find(line)
            if (declaration != null) {
                val id = declaration.groupValues[2]
                actor(id, declaration.groupValues[3].trim().ifEmpty { id }, declaration.groupValues[1] == "actor")
                continue
            }
            val arrow = SEQUENCE_ARROW.find(line) ?: continue
            val from = arrow.groupValues[1]
            val target = arrow.groupValues[3]
            actor(from)
            actor(target)
            steps += MermaidStep(from, target, arrow.groupValues[4].trim(), arrow.groupValues[2].startsWith("--"))
        }
        if (steps.isEmpty() || actors.isEmpty()) return null
        return MermaidDiagram.Sequence(actors.values.toList(), steps)
    }

    private fun states(body: List<String>): MermaidDiagram.States? {
        val nodes = LinkedHashMap<String, MermaidNode>()
        val edges = ArrayList<MermaidEdge>()
        val labels = HashMap<String, String>()
        for (line in body) {
            STATE_LABEL.find(line)?.let { match ->
                labels[match.groupValues[2]] = match.groupValues[1].trim()
                continue
            }
            if (skippedState(line)) continue
            val transition = STATE_ARROW.find(line) ?: continue
            val from = nodeId(transition.groupValues[1], start = true)
            val to = nodeId(transition.groupValues[2], start = false)
            nodes.getOrPut(from) { stateNode(from, labels) }
            nodes.getOrPut(to) { stateNode(to, labels) }
            edges += MermaidEdge(from, to, transition.groupValues[3].trim())
        }
        if (edges.isEmpty()) return null
        return MermaidDiagram.States(nodes.values.toList(), edges)
    }

    private fun nodeId(token: String, start: Boolean): String = when (token) {
        "[*]" -> if (start) START_ID else END_ID
        else -> token
    }

    private fun stateNode(id: String, labels: Map<String, String>): MermaidNode = when (id) {
        START_ID -> MermaidNode(id, "", MermaidShape.START)
        END_ID -> MermaidNode(id, "", MermaidShape.END)
        else -> MermaidNode(id, labels[id] ?: id, MermaidShape.RECT)
    }

    private fun skipped(line: String, keywords: Set<String>): Boolean {
        val first = line.substringBefore(' ').substringBefore('{').trim().lowercase()
        return first in keywords || line.trim() == "state"
    }

    private fun skippedState(line: String): Boolean {
        val trimmed = line.trim()
        val first = trimmed.substringBefore(' ').lowercase()
        return first in STATE_SKIP || trimmed == "}" || trimmed.endsWith("{")
    }
}

internal data class MermaidTextSize(val width: Float, val height: Float)

internal data class MermaidPlacedNode(
    val node: MermaidNode,
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
) {
    val centerX: Float get() = left + width / 2f
    val centerY: Float get() = top + height / 2f
}

internal data class MermaidPlacedEdge(
    val edge: MermaidEdge,
    val startX: Float,
    val startY: Float,
    val endX: Float,
    val endY: Float,
    val labelX: Float,
    val labelY: Float,
)

internal data class MermaidFlowLayout(
    val nodes: List<MermaidPlacedNode>,
    val edges: List<MermaidPlacedEdge>,
    val width: Float,
    val height: Float,
)

internal data class MermaidPlacedActor(val actor: MermaidActor, val centerX: Float, val width: Float)

internal data class MermaidPlacedStep(
    val step: MermaidStep,
    val fromX: Float,
    val toX: Float,
    val y: Float,
    val messageWidth: Float,
)

internal data class MermaidSequenceLayout(
    val actors: List<MermaidPlacedActor>,
    val steps: List<MermaidPlacedStep>,
    val actorHeight: Float,
    val width: Float,
    val height: Float,
)

internal object MermaidLayout {
    const val Padding = 14f
    const val NodeMinWidth = 56f
    const val NodeHeight = 34f
    const val NodeGap = 18f
    const val RankGap = 44f
    const val ActorGap = 24f
    const val ActorHeight = 32f
    const val StepHeight = 38f

    fun flow(diagram: MermaidDiagram.Flow, measure: (String) -> MermaidTextSize): MermaidFlowLayout =
        place(diagram.direction, diagram.nodes, diagram.edges, measure)

    fun states(diagram: MermaidDiagram.States, measure: (String) -> MermaidTextSize): MermaidFlowLayout =
        place(MermaidDirection.TOP_DOWN, diagram.nodes, diagram.edges, measure)

    fun sequence(diagram: MermaidDiagram.Sequence, measure: (String) -> MermaidTextSize): MermaidSequenceLayout {
        val placed = ArrayList<MermaidPlacedActor>(diagram.actors.size)
        var x = Padding
        diagram.actors.forEach { actor ->
            val text = measure(actor.label).width
            val width = maxOf(text + 26f, NodeMinWidth)
            placed += MermaidPlacedActor(actor, x + width / 2f, width)
            x += width + ActorGap
        }
        val across = ((placed.lastOrNull()?.centerX ?: Padding) + (placed.lastOrNull()?.width ?: 0f) / 2f) + Padding
        val steps = diagram.steps.mapIndexed { index, step ->
            MermaidPlacedStep(
                step = step,
                fromX = placed.firstOrNull { it.actor.id == step.from }?.centerX ?: Padding,
                toX = placed.firstOrNull { it.actor.id == step.to }?.centerX ?: Padding,
                y = Padding + ActorHeight + RankGap + index * StepHeight,
                messageWidth = measure(step.message).width,
            )
        }
        val width = maxOf(across, steps.maxOfOrNull { it.messageWidth + 32f } ?: 0f, Padding * 2f)
        val height = Padding + ActorHeight + RankGap + diagram.steps.size * StepHeight + Padding
        return MermaidSequenceLayout(placed, steps, ActorHeight, width, height)
    }

    private fun place(
        direction: MermaidDirection,
        nodes: List<MermaidNode>,
        edges: List<MermaidEdge>,
        measure: (String) -> MermaidTextSize,
    ): MermaidFlowLayout {
        val vertical = direction == MermaidDirection.TOP_DOWN || direction == MermaidDirection.BOTTOM_UP
        val ranks = ranks(nodes, edges)
        val sizes = nodes.associate { node ->
            val text = measure(node.label.takeIf { it.isNotBlank() } ?: " ")
            val base = maxOf(text.width + 26f, NodeMinWidth)
            val size = when (node.shape) {
                MermaidShape.DIAMOND -> (base * 1.5f) to (NodeHeight + 20f)
                MermaidShape.CIRCLE -> {
                    val side = maxOf(NodeHeight, text.width + 22f)
                    side to side
                }
                MermaidShape.START, MermaidShape.END -> 20f to 20f
                else -> base to NodeHeight
            }
            node.id to size
        }
        val rows = nodes.groupBy { ranks[it.id] ?: 0 }
        val reversed = direction == MermaidDirection.BOTTOM_UP || direction == MermaidDirection.RIGHT_LEFT
        val ordered = rows.keys.sorted().let { if (reversed) it.reversed() else it }.map { rank ->
            val row = rows.getValue(rank)
            val rowCross = row.sumOf { (sizes.getValue(it.id).let { size -> if (vertical) size.first else size.second }).toDouble() }
                .toFloat() + NodeGap * (row.size - 1).coerceAtLeast(0)
            Triple(row, rowCross, row.maxOf { val size = sizes.getValue(it.id); if (vertical) size.second else size.first })
        }
        val placed = HashMap<String, MermaidPlacedNode>(nodes.size)
        var primary = Padding
        var cross = 0f
        ordered.forEach { (row, rowCross, rowPrimary) ->
            var offset = Padding
            row.forEach { node ->
                val (width, height) = sizes.getValue(node.id)
                placed[node.id] = MermaidPlacedNode(
                    node = node,
                    left = if (vertical) offset else primary,
                    top = if (vertical) primary else offset,
                    width = width,
                    height = height,
                )
                offset += (if (vertical) width else height) + NodeGap
            }
            primary += rowPrimary + RankGap
            cross = maxOf(cross, rowCross)
        }
        val placedNodes = nodes.mapNotNull { placed[it.id] }
        val width = (if (vertical) cross else primary - RankGap) + Padding
        val height = (if (vertical) primary - RankGap else cross) + Padding
        val placedEdges = edges.mapNotNull { edge ->
            val from = placed[edge.from] ?: return@mapNotNull null
            val to = placed[edge.to] ?: return@mapNotNull null
            if (from === to) {
                val x = from.left + from.width
                return@mapNotNull MermaidPlacedEdge(edge, x, from.centerY, x + 24f, from.centerY, x + 14f, from.centerY - 8f)
            }
            val (startX, startY) = anchor(from, to, vertical)
            val (endX, endY) = anchor(to, from, vertical)
            MermaidPlacedEdge(
                edge = edge,
                startX = startX,
                startY = startY,
                endX = endX,
                endY = endY,
                labelX = (startX + endX) / 2f,
                labelY = (startY + endY) / 2f,
            )
        }
        return MermaidFlowLayout(placedNodes, placedEdges, width, height)
    }

    private fun anchor(from: MermaidPlacedNode, to: MermaidPlacedNode, vertical: Boolean): Pair<Float, Float> {
        if (vertical) {
            val down = to.centerY >= from.centerY
            return from.centerX to if (down) from.top + from.height else from.top
        }
        val right = to.centerX >= from.centerX
        return (if (right) from.left + from.width else from.left) to from.centerY
    }

    private fun ranks(nodes: List<MermaidNode>, edges: List<MermaidEdge>): Map<String, Int> {
        val ids = nodes.mapTo(HashSet()) { it.id }
        val rank = nodes.associate { it.id to 0 }.toMutableMap()
        val live = edges.filter { it.from in ids && it.to in ids && it.from != it.to }
        repeat(nodes.size + 1) {
            var moved = false
            live.forEach { edge ->
                val next = (rank[edge.from] ?: 0) + 1
                if ((rank[edge.to] ?: 0) < next) {
                    rank[edge.to] = next
                    moved = true
                }
            }
            if (!moved) return rank
        }
        return rank
    }
}
