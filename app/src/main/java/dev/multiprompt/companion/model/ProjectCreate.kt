package dev.multiprompt.companion.model

import dev.multiprompt.companion.reader.MultibotGitHubRepoSummary

sealed interface ProjectCreateAction {
    val folder: String
    val label: String

    data class Create(val name: String) : ProjectCreateAction {
        override val folder: String get() = name
        override val label: String get() = "Create $name"
    }

    data class Clone(val name: String, val cloneUrl: String, val subtitle: String? = null) : ProjectCreateAction {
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

    fun githubRepoFolderName(repo: MultibotGitHubRepoSummary): String =
        repo.nameWithOwner.trim().trimEnd('/').substringAfterLast('/').removeSuffix(GIT_SUFFIX)

    fun githubRepoCloneUrl(repo: MultibotGitHubRepoSummary): String {
        val trimmed = repo.url.trim()
        if (trimmed.isEmpty()) return "$GITHUB/${repo.nameWithOwner.trim()}$GIT_SUFFIX"
        return if (trimmed.endsWith(GIT_SUFFIX)) trimmed else "${trimmed.trimEnd('/')}$GIT_SUFFIX"
    }

    fun githubRepoSubtitle(repo: MultibotGitHubRepoSummary): String {
        val description = repo.description.trim()
        if (repo.isPrivate) return if (description.isEmpty()) "Private" else "Private · $description"
        return description.ifEmpty { repo.nameWithOwner.trim() }
    }

    fun mergeGitHubRepos(byHost: Map<String, List<MultibotGitHubRepoSummary>>): List<MultibotGitHubRepoSummary> {
        val merged = linkedMapOf<String, MultibotGitHubRepoSummary>()
        byHost.values.forEach { repos ->
            repos.forEach { repo ->
                val key = repo.nameWithOwner.trim().lowercase()
                if (key.isNotEmpty()) {
                    val existing = merged[key]
                    val newer = existing == null ||
                        (repo.updatedAt != null && (existing.updatedAt == null || repo.updatedAt > existing.updatedAt))
                    if (newer) merged[key] = repo
                }
            }
        }
        return merged.values.sortedWith(
            compareBy<MultibotGitHubRepoSummary> { it.updatedAt == null }
                .thenByDescending { it.updatedAt ?: "" }
                .thenBy { it.nameWithOwner.lowercase() },
        )
    }

    private fun githubRepoMatches(repo: MultibotGitHubRepoSummary, tokens: List<String>): Boolean {
        val name = repo.nameWithOwner.lowercase()
        val description = repo.description.lowercase()
        return tokens.all { token -> name.contains(token) || description.contains(token) }
    }

    fun projectCreateActions(
        query: String,
        existingPaths: Collection<String>,
        otherHostRemotes: Map<String, String> = emptyMap(),
        githubRepos: List<MultibotGitHubRepoSummary> = emptyList(),
    ): List<ProjectCreateAction> {
        val raw = query
        if (raw.isBlank()) return emptyList()
        val taken = existingPaths.map(::folderLeaf).toSet()
        parseCloneQuery(raw)?.let { (url, folder) ->
            return if (folder in taken) emptyList() else listOf(ProjectCreateAction.Clone(folder, url))
        }
        val needle = raw.trim().lowercase()
        val remoteClones = otherHostRemotes.entries
            .map { (path, url) -> folderLeaf(path) to url }
            .filter { (folder, _) -> folder !in taken && isValidNewProjectName(folder) }
            .filter { (folder, url) -> parseCloneQuery(url) != null && folder.lowercase().contains(needle) }
            .distinctBy { it.first }
            .map { (folder, url) -> ProjectCreateAction.Clone(folder, url) }
        val remoteFolders = otherHostRemotes.entries
            .filter { (_, url) -> parseCloneQuery(url) != null }
            .map { (path, _) -> folderLeaf(path) }
            .filter { isValidNewProjectName(it) }
            .toSet()
        val tokens = raw.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val repoClones = githubRepos
            .filter { repo ->
                val folder = githubRepoFolderName(repo)
                isValidNewProjectName(folder) && folder !in taken && folder !in remoteFolders
            }
            .filter { repo -> githubRepoMatches(repo, tokens) }
            .distinctBy { githubRepoFolderName(it) }
            .map { repo ->
                val folder = githubRepoFolderName(repo)
                ProjectCreateAction.Clone(folder, githubRepoCloneUrl(repo), githubRepoSubtitle(repo))
            }
        val clones = remoteClones + repoClones
        val name = normalizeNewProjectName(raw)
        return if (name != null && name !in taken) clones + ProjectCreateAction.Create(name) else clones
    }

    fun unclonedGitHubRepos(
        existingPaths: Collection<String>,
        otherHostRemotes: Map<String, String>,
        githubRepos: List<MultibotGitHubRepoSummary>,
    ): List<ProjectCreateAction.Clone> {
        val taken = existingPaths.map(::folderLeaf).toSet() + otherHostRemotes.keys.map(::folderLeaf)
        return githubRepos
            .filter { repo ->
                val folder = githubRepoFolderName(repo)
                isValidNewProjectName(folder) && folder !in taken
            }
            .distinctBy { githubRepoFolderName(it) }
            .map { repo ->
                val folder = githubRepoFolderName(repo)
                ProjectCreateAction.Clone(folder, githubRepoCloneUrl(repo), githubRepoSubtitle(repo))
            }
    }

    fun folderLeaf(path: String): String = ProjectDirs.folderName(path)}
