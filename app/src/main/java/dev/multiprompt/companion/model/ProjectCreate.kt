package dev.multiprompt.companion.model

sealed interface ProjectCreateAction {
    val folder: String
    val label: String

    data class Create(val name: String) : ProjectCreateAction {
        override val folder: String get() = name
        override val label: String get() = "Create $name"
    }

    data class Clone(val name: String, val cloneUrl: String) : ProjectCreateAction {
        override val folder: String get() = name
        override val label: String get() = "Clone $name"
    }
}

object ProjectCreate {
    private const val MAX_NAME = 128
    private const val GITHUB = "https://github.com"
    private const val GIT_SUFFIX = ".git"
    private val SCHEMES = listOf("https://", "http://", "ssh://")

    fun isValidNewProjectName(name: String): Boolean =
        name.length in 1..MAX_NAME &&
            name.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_' || it == '.' } &&
            !name.startsWith(".") &&
            !name.startsWith("-") &&
            !name.contains("..")

    private val ASCII_WHITESPACE = Regex("[ \t\n\r\u000C]+")

    fun normalizeNewProjectName(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("-") || trimmed.startsWith(".") || '/' in trimmed || '\\' in trimmed || ".." in trimmed) return null
        if (isValidNewProjectName(trimmed)) return trimmed
        if (trimmed.none { it == ' ' || it == '\t' || it == '\n' || it == '\r' || it == '\u000C' }) return null
        val slug = trimmed.split(ASCII_WHITESPACE).joinToString("-").lowercase(java.util.Locale.ROOT).trim('-', '.')
        return slug.takeIf(::isValidNewProjectName)
    }

    fun parseCloneQuery(raw: String): Pair<String, String>? {
        val query = raw.trim()
        if (query.isEmpty() || query.startsWith("-") || query.any { it.isWhitespace() || it.isISOControl() }) return null
        val url = when {
            SCHEMES.any { query.startsWith(it) } -> query
            query.startsWith("git@") -> {
                val rest = query.removePrefix("git@")
                val host = rest.substringBefore(':', "")
                val path = rest.substringAfter(':', "")
                if (host.isEmpty() || !path.contains('/')) return null
                query
            }
            else -> {
                val owner = query.substringBefore('/', "")
                val repo = query.substringAfter('/', "").removeSuffix(GIT_SUFFIX)
                if (!isValidNewProjectName(owner) || !isValidNewProjectName(repo)) return null
                "$GITHUB/$owner/$repo$GIT_SUFFIX"
            }
        }
        val trimmed = url.trimEnd('/')
        val tail = when {
            "://" in trimmed -> trimmed.substringAfter("://").substringAfter('/', "")
            else -> trimmed.substringAfter(':', "")
        }
        val folder = (tail.split('/').lastOrNull { it.isNotEmpty() } ?: "").removeSuffix(GIT_SUFFIX)
        return if (isValidNewProjectName(folder)) url to folder else null
    }

    fun projectCreateActions(
        query: String,
        existingPaths: Collection<String>,
        otherHostRemotes: Map<String, String> = emptyMap(),
    ): List<ProjectCreateAction> {
        val raw = query
        if (raw.isBlank()) return emptyList()
        val taken = existingPaths.map(::folderLeaf).toSet()
        parseCloneQuery(raw)?.let { (url, folder) ->
            return if (folder in taken) emptyList() else listOf(ProjectCreateAction.Clone(folder, url))
        }
        val needle = raw.trim().lowercase()
        val clones = otherHostRemotes.entries
            .map { (path, url) -> folderLeaf(path) to url }
            .filter { (folder, _) -> folder !in taken && isValidNewProjectName(folder) }
            .filter { (folder, url) -> parseCloneQuery(url) != null && folder.lowercase().contains(needle) }
            .distinctBy { it.first }
            .map { (folder, url) -> ProjectCreateAction.Clone(folder, url) }
        val name = normalizeNewProjectName(raw)
        return if (name != null && name !in taken) clones + ProjectCreateAction.Create(name) else clones
    }

    fun folderLeaf(path: String): String = ProjectDirs.folderName(path)}
