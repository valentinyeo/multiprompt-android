package dev.multiprompt.companion.reader

object ChatReactions {
    enum class Emoji(val text: String) {
        LIKE("👍"), DISLIKE("👎"), HEART("❤️"),
    }

    data class Reaction(val emoji: Emoji, val reference: String?, val quote: String)
    data class Presentation(
        val messages: List<ChatHistoryMessage>,
        val badges: Map<String, Set<Emoji>>,
    )

    private const val QUOTE_MAX_UTF16 = 80
    private const val QUOTE_ROOM = QUOTE_MAX_UTF16 - 1
    private const val ELLIPSIS = "…"
    private const val NO_REFERENCE = "0000000000000000"
    private const val TAG_MARKER = " [mp:"
    private const val TO = " to: "
    private val TAG = Regex("[0-9a-f]{16}")

    fun reference(id: String): String {
        if (id.isEmpty()) return NO_REFERENCE
        var hash = -3750763034362895579L
        for (byte in id.toByteArray(Charsets.UTF_8)) hash = (hash xor (byte.toLong() and 255)) * 1099511628211L
        return hash.toULong().toString(16).padStart(16, '0')
    }

    private fun isUnicodeWhitespace(ch: Char): Boolean = when (ch.code) {
        in 0x09..0x0D, in 0x1C..0x20, 0xA0, 0x1680, in 0x2000..0x200A, 0x2028, 0x2029, 0x202F, 0x205F, 0x3000 -> true
        else -> false
    }

    private fun collapsed(text: String): String {
        val out = StringBuilder(text.length)
        var pendingSpace = false
        for (ch in text) {
            if (isUnicodeWhitespace(ch)) {
                if (out.isNotEmpty()) pendingSpace = true
            } else {
                if (pendingSpace) {
                    out.append(' ')
                    pendingSpace = false
                }
                out.append(ch)
            }
        }
        return out.toString()
    }

    private fun truncateQuote(raw: String): String? {
        val body = collapsed(raw)
        if (body.isEmpty()) return null
        if (body.length <= QUOTE_ROOM) return body
        var units = 0
        var lastFit = 0
        var lastSpace = 0
        var index = 0
        while (index < body.length) {
            val wide = body[index].isHighSurrogate() && index + 1 < body.length
            val width = if (wide) 2 else 1
            if (units + width > QUOTE_ROOM) {
                val cut = if (lastSpace > 0) lastSpace else lastFit
                return body.substring(0, cut).trimEnd(' ') + ELLIPSIS
            }
            if (body[index] == ' ') lastSpace = index
            units += width
            index += width
            lastFit = index
        }
        return body
    }

    private fun isCleanQuote(quote: String): Boolean {
        if (quote.isEmpty() || quote.startsWith(" ") || quote.endsWith(" ") || quote.contains("  ")) return false
        if (quote.length > QUOTE_MAX_UTF16) return false
        return quote.none { it != ' ' && isUnicodeWhitespace(it) }
    }

    private fun prefixMatches(target: String, quote: String, needle: String): Boolean {
        if (!target.startsWith(needle)) return false
        if (quote.endsWith(ELLIPSIS) || target.length == needle.length) return true
        return !target[needle.length].isLetterOrDigit()
    }

    fun format(emoji: Emoji, requestId: String, text: String): String? {
        val quote = truncateQuote(text) ?: return null
        val ref = reference(requestId)
        return if (ref == NO_REFERENCE) "${emoji.text}$TO$quote" else "${emoji.text}$TO$quote$TAG_MARKER$ref]"
    }

    fun parse(text: String): Reaction? {
        if (text.contains('\n') || text.contains('\r')) return null
        val emoji = Emoji.entries.firstOrNull { text.startsWith(it.text) } ?: return null
        val rest = text.removePrefix(emoji.text)
        if (!rest.startsWith(TO)) return null
        val body = rest.removePrefix(TO)
        val tagAt = body.lastIndexOf(TAG_MARKER)
        if (tagAt < 0) {
            if (!isCleanQuote(body)) return null
            return Reaction(emoji, null, body)
        }
        val quote = body.substring(0, tagAt)
        val tag = body.substring(tagAt + TAG_MARKER.length)
        if (!tag.endsWith("]")) return null
        val hex = tag.dropLast(1)
        if (!TAG.matches(hex) || hex == NO_REFERENCE) return null
        if (!isCleanQuote(quote)) return null
        return Reaction(emoji, hex, quote)
    }

    private class Targets(val messages: List<ChatHistoryMessage>, val hidden: BooleanArray) {
        fun match(index: Int, reaction: Reaction): Int? {
            val needle = reaction.quote.removeSuffix(ELLIPSIS)
            if (needle.isEmpty()) return null
            for (candidate in index - 1 downTo 0) {
                if (hidden[candidate]) continue
                val target = messages[candidate]
                val text = collapsed(target.text)
                val tagged = reaction.reference
                if (tagged == null) {
                    if (target.role != "assistant") continue
                    if (prefixMatches(text, reaction.quote, needle)) return candidate
                } else {
                    if (reference(target.requestId) != tagged) continue
                    if (prefixMatches(text, reaction.quote, needle) || text.contains(needle)) return candidate
                }
            }
            return null
        }
    }

    fun present(
        messages: List<ChatHistoryMessage>,
        collapsePending: Boolean = true,
        localAdds: Map<String, Set<Emoji>> = emptyMap(),
        localRemovals: Map<String, Set<Emoji>> = emptyMap(),
    ): Presentation {
        val hidden = BooleanArray(messages.size)
        val targets = Targets(messages, hidden)
        val badges = linkedMapOf<Int, MutableSet<Emoji>>()
        val matchedLines = HashMap<Int, Set<Int>>()
        val reactionOnly = linkedSetOf<Int>()
        for (index in messages.indices) {
            val message = messages[index]
            if (message.role != "user" || message.unknownId != null || (message.pending && !collapsePending)) continue
            val lines = message.text.lines()
            val matched = linkedSetOf<Int>()
            for (position in lines.indices) {
                val reaction = parse(lines[position]) ?: continue
                val target = targets.match(index, reaction) ?: continue
                matched.add(position)
                val applied = badges.getOrPut(target) { linkedSetOf() }
                if (!applied.add(reaction.emoji)) applied.remove(reaction.emoji)
            }
            if (matched.isEmpty()) continue
            matchedLines[index] = matched
            if (lines.indices.all { it in matched || lines[it].isBlank() }) {
                hidden[index] = true
                reactionOnly.add(index)
            }
        }
        val silent = hideReplies(messages, reactionOnly)
        val shown = messages.mapIndexed { index, message ->
            val matched = matchedLines[index] ?: return@mapIndexed message
            val lines = message.text.lines()
            val kept = lines.filterIndexed { position, _ -> position !in matched }
            message.copy(text = kept.joinToString("\n").trim('\n'))
        }
        val merged = linkedMapOf<String, Set<Emoji>>()
        for (index in messages.indices) {
            if (hidden[index] || index in silent) continue
            val message = messages[index]
            val has = badges[index].orEmpty()
            val requestId = message.requestId
            val adds = localAdds[message.key].orEmpty() + if (requestId.isEmpty()) emptySet() else localAdds[requestId].orEmpty()
            val removals = localRemovals[message.key].orEmpty() + if (requestId.isEmpty()) emptySet() else localRemovals[requestId].orEmpty()
            val applied = (has - removals) + adds
            if (applied.isNotEmpty()) merged[message.key] = applied
        }
        val visible = shown.filterIndexed { index, _ -> !hidden[index] && index !in silent }
        return Presentation(visible, merged)
    }

    fun toggle(
        currentShown: Set<Emoji>,
        serverHas: Set<Emoji>,
        localAdds: Set<Emoji>,
        localRemovals: Set<Emoji>,
        emoji: Emoji,
    ): Pair<Set<Emoji>, Set<Emoji>> {
        val adds = localAdds.toMutableSet()
        val removals = localRemovals.toMutableSet()
        if (emoji in currentShown) {
            adds.remove(emoji)
            if (emoji in serverHas) removals.add(emoji)
        } else {
            removals.remove(emoji)
            if (emoji !in serverHas) adds.add(emoji)
        }
        return adds to removals
    }

    private fun hideReplies(messages: List<ChatHistoryMessage>, reactions: Set<Int>): Set<Int> {
        val hidden = mutableSetOf<Int>()
        for (reaction in reactions) {
            val replies = mutableListOf<Int>()
            var index = reaction + 1
            while (index < messages.size && messages[index].role != "user") {
                if (messages[index].role == "assistant") replies.add(index)
                index++
            }
            if (replies.size == 1) hidden.add(replies.single())
        }
        return hidden
    }
}
