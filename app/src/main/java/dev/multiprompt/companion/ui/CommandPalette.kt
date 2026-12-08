package dev.multiprompt.companion.ui

enum class PaletteContext { INBOX, CHAT, ROOM, COMPUTER }

enum class PaletteCategory(val label: String) {
    LAST_USED("Last used"),
    THIS_VIEW("This view"),
    SESSIONS("Sessions"),
    CHAT("Chat"),
    WORKSPACES("Workspaces"),
    SETTINGS("Look & Settings"),
    ACCOUNT("Account & Usage"),
}

data class PaletteCommand(
    val id: String,
    val label: String,
    val category: PaletteCategory,
    val contexts: Set<PaletteContext> = emptySet(),
    val keywords: List<String> = emptyList(),
    val detail: String? = null,
    val destructive: Boolean = false,
    val enabled: Boolean = true,
    val onRun: () -> Unit,
)

data class PaletteUsage(val count: Int = 0, val lastUsedAtMs: Long = 0L)

data class PaletteSection(val title: String, val commands: List<PaletteCommand>)

object CommandPaletteRanking {
    const val EXACT_PREFIX = 1_000
    const val WORD_PREFIX = 800
    const val SUBSTRING = 500
    const val FUZZY = 200
    const val MATCHES_TITLE = "Matches"

    private val WHITESPACE = Regex("\\s+")
    private val WORD = Regex("[a-z0-9]+")

    fun tokens(query: String): List<String> =
        query.trim().lowercase().split(WHITESPACE).filter { it.isNotBlank() }

    fun score(command: PaletteCommand, query: String): Int? {
        val tokens = tokens(query)
        if (tokens.isEmpty()) return 0
        val fields = fields(command)
        var total = 0
        for (token in tokens) {
            val best = fields.maxOfOrNull { fieldScore(it, token) } ?: 0
            if (best <= 0) return null
            total += best
        }
        val label = command.label.lowercase()
        if (label == tokens.joinToString(" ")) total += EXACT_PREFIX
        return total
    }

    fun frecency(usage: Map<String, PaletteUsage>, id: String): PaletteUsage = usage[id] ?: PaletteUsage()

    fun sections(
        commands: List<PaletteCommand>,
        activeContext: PaletteContext,
        query: String,
        lastUsedId: String?,
        usage: Map<String, PaletteUsage>,
    ): List<PaletteSection> {
        if (query.isBlank()) return browseSections(commands, activeContext, lastUsedId, usage)
        val indexed = commands.mapIndexed { index, command -> Triple(index, command, score(command, query)) }
            .mapNotNull { (index, command, score) -> if (score == null) null else Triple(index, command, score) }
        val ranked = indexed.sortedWith(
            compareByDescending<Triple<Int, PaletteCommand, Int>> { it.third }
                .thenByDescending { activeContext in it.second.contexts }
                .thenByDescending { it.second.id == lastUsedId }
                .thenByDescending { frecency(usage, it.second.id).count }
                .thenByDescending { frecency(usage, it.second.id).lastUsedAtMs }
                .thenBy { it.first },
        ).map { it.second }
        return if (ranked.isEmpty()) emptyList() else listOf(PaletteSection(MATCHES_TITLE, ranked))
    }

    private fun browseSections(
        commands: List<PaletteCommand>,
        activeContext: PaletteContext,
        lastUsedId: String?,
        usage: Map<String, PaletteUsage>,
    ): List<PaletteSection> {
        val sections = mutableListOf<PaletteSection>()
        val pinned = lastUsedId?.let { id -> commands.firstOrNull { it.id == id && it.enabled } }
        if (pinned != null) sections += PaletteSection(PaletteCategory.LAST_USED.label, listOf(pinned))
        val remaining = commands.filterNot { it.id == pinned?.id }
        val own = remaining.filter { activeContext in it.contexts }
        if (own.isNotEmpty()) {
            sections += PaletteSection(PaletteCategory.THIS_VIEW.label, byFrecency(own, usage))
        }
        val global = remaining.filter { activeContext !in it.contexts }
        val order = PaletteCategory.entries.filter { it != PaletteCategory.LAST_USED && it != PaletteCategory.THIS_VIEW }
        order.forEach { category ->
            val commandsInCategory = global.filter { it.category == category }
            if (commandsInCategory.isNotEmpty()) {
                sections += PaletteSection(category.label, byFrecency(commandsInCategory, usage))
            }
        }
        return sections
    }

    private fun byFrecency(commands: List<PaletteCommand>, usage: Map<String, PaletteUsage>): List<PaletteCommand> =
        commands.withIndex().sortedWith(
            compareByDescending<IndexedValue<PaletteCommand>> { frecency(usage, it.value.id).count }
                .thenByDescending { frecency(usage, it.value.id).lastUsedAtMs }
                .thenBy { it.index },
        ).map { it.value }

    private fun fields(command: PaletteCommand): List<String> = buildList {
        add(command.label.lowercase())
        add(command.category.label.lowercase())
        command.detail?.takeIf { it.isNotBlank() }?.let { add(it.lowercase()) }
        command.keywords.forEach { add(it.lowercase()) }
    }

    private fun fieldScore(field: String, token: String): Int = when {
        field.isEmpty() -> 0
        field == token -> EXACT_PREFIX
        field.startsWith(token) -> EXACT_PREFIX
        field.split(WHITESPACE).any { it.startsWith(token) } -> WORD_PREFIX
        WORD.findAll(field).any { it.value.startsWith(token) } -> WORD_PREFIX
        field.contains(token) -> SUBSTRING
        subsequence(field, token) -> FUZZY
        else -> 0
    }

    private fun subsequence(field: String, token: String): Boolean {
        var cursor = 0
        token.forEach { character ->
            val found = field.indexOf(character, cursor)
            if (found < 0) return false
            cursor = found + 1
        }
        return true
    }
}

object LatestCodeBlock {
    private const val FENCE = "```"

    fun latest(messages: List<String>): String? {
        messages.asReversed().forEach { text ->
            block(text)?.let { return it }
        }
        return null
    }

    fun block(text: String): String? {
        val lines = text.lines()
        var end = -1
        for (index in lines.indices.reversed()) {
            if (lines[index].trimStart().startsWith(FENCE)) {
                end = index
                break
            }
        }
        if (end < 0) return null
        var start = -1
        for (index in end - 1 downTo 0) {
            if (lines[index].trimStart().startsWith(FENCE)) {
                start = index
                break
            }
        }
        if (start < 0 || end - start < 2) return null
        val body = lines.subList(start + 1, end).joinToString("\n")
        return body.takeIf { it.isNotBlank() }
    }
}
