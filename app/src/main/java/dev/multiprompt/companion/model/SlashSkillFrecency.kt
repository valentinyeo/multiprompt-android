package dev.multiprompt.companion.model

data class SlashSkillUsage(val count: Int, val lastUsedMs: Long)

object SlashSkillFrecency {
    const val MAX_ENTRIES = 200
    private const val DAY_MS = 24L * 60 * 60 * 1000
    private val sigils = charArrayOf('/', '$')

    fun usageKey(name: String): String =
        name.trim().trimStart(*sigils).trimEnd(':').substringAfterLast(':').lowercase()

    fun score(usage: SlashSkillUsage, nowMs: Long): Long {
        val ageMs = nowMs - usage.lastUsedMs
        val recency = when {
            ageMs <= DAY_MS -> 200L
            ageMs <= 7 * DAY_MS -> 150L
            ageMs <= 30 * DAY_MS -> 115L
            else -> 100L
        }
        return usage.count * recency
    }

    fun record(usage: Map<String, SlashSkillUsage>, name: String, nowMs: Long): Map<String, SlashSkillUsage> {
        val key = usageKey(name)
        if (key.isEmpty()) return usage
        val previous = usage[key]?.count ?: 0
        val count = if (previous == Int.MAX_VALUE) previous else previous + 1
        val updated = usage + (key to SlashSkillUsage(count, nowMs))
        if (updated.size <= MAX_ENTRIES) return updated
        return updated.entries.sortedWith(
            compareByDescending<Map.Entry<String, SlashSkillUsage>> { it.key == key }
                .thenByDescending { score(it.value, nowMs) }
                .thenByDescending { it.value.lastUsedMs }
                .thenByDescending { it.key },
        ).take(MAX_ENTRIES).associate { it.key to it.value }
    }

    fun extractSentSlashCommands(text: String, known: Collection<String>? = null): List<String> {
        val knownKeys = known?.mapTo(HashSet()) { usageKey(it) }
        return sigils.flatMap { sigil -> commandNames(text, sigil) }
            .map(::usageKey)
            .filter { it.isNotEmpty() && (knownKeys == null || it in knownKeys) }
            .distinct()
    }

    private fun commandNames(text: String, sigil: Char): List<String> {
        if (sigil !in text) return emptyList()
        val names = ArrayList<String>()
        var fenceMarker: Char? = null
        var fenceLength = 0
        var ticks = 0
        var brackets = 0
        var destination = 0
        for (line in text.split('\n')) {
            val trimmed = line.trimStart(' ')
            val indent = line.length - trimmed.length
            val marker = trimmed.firstOrNull()
            val markerCount = trimmed.takeWhile { it == marker }.length
            if (indent <= 3 && (marker == '`' || marker == '~') && markerCount >= 3 && ticks == 0) {
                if (fenceMarker == null) {
                    fenceMarker = marker
                    fenceLength = markerCount
                } else if (fenceMarker == marker && markerCount >= fenceLength && trimmed.drop(markerCount).isBlank()) {
                    fenceMarker = null
                }
                continue
            }
            if (fenceMarker != null || indent >= 4 || line.startsWith('\t')) continue
            var index = 0
            while (index < line.length) {
                val character = line[index]
                if (character == '\\') {
                    index += 2
                    continue
                }
                if (character == '`') {
                    var end = index
                    while (end < line.length && line[end] == '`') end++
                    val run = end - index
                    if (ticks == 0) ticks = run else if (ticks == run) ticks = 0
                    index = end
                    continue
                }
                if (ticks == 0) {
                    when {
                        character == '[' -> brackets++
                        character == ']' -> brackets = maxOf(0, brackets - 1)
                        character == '(' && (destination > 0 || (index > 0 && line[index - 1] == ']')) -> destination++
                        character == ')' -> destination = maxOf(0, destination - 1)
                        character == sigil && brackets == 0 && destination == 0 &&
                            (index == 0 || line[index - 1].isWhitespace()) -> {
                            val start = index + 1
                            var end = start
                            while (end < line.length && commandCharacter(line[end])) end++
                            val pathFollows = end < line.length && (line[end] == '/' || line[end] == '\\')
                            if (end > start && asciiAlphanumeric(line[start]) && !pathFollows) {
                                names.add(line.substring(start, end))
                            }
                            index = end
                            continue
                        }
                    }
                }
                index++
            }
        }
        return names
    }

    private fun asciiAlphanumeric(character: Char) =
        character in 'a'..'z' || character in 'A'..'Z' || character in '0'..'9'

    private fun commandCharacter(character: Char) =
        asciiAlphanumeric(character) || character == '-' || character == '_' || character == ':'
}
