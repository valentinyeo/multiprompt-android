package dev.multiprompt.companion.model

import dev.multiprompt.companion.reader.MultibotGitHubRepoSummary

sealed interface LauncherScope {
    data object All : LauncherScope
    data class Host(val hostId: String) : LauncherScope
    data object GitHub : LauncherScope
}

data class ResolvedLauncherFilter(val scope: LauncherScope, val query: String, val tokens: List<String>)

data class MergedGitHubRepo(val repo: MultibotGitHubRepoSummary, val clonedOn: List<Pair<HostProfile, String>>)

data class LauncherFolderEntry(
    val hostId: String,
    val hostLabel: String,
    val path: String,
    val name: String,
    val isRecent: Boolean,
    val recentScore: Int,
)

data class LauncherDestination(val host: HostProfile, val checkoutPath: String?)

private val WHITESPACE = Regex("\\s+")
private val GITHUB_PREFIXES = listOf("gh:", "github:")
private val URL_SCHEMES = listOf("https://", "http://", "ssh://")

private fun multibotHosts(hosts: List<HostProfile>): List<HostProfile> =
    hosts.filter { it.backend == HostBackend.MULTIBOT }

private fun matchesAll(haystack: String, tokens: List<String>): Boolean {
    val lowered = haystack.lowercase()
    return tokens.all { it in lowered }
}

fun availableScopes(hosts: List<HostProfile>, hasGitHubRepos: Boolean): List<LauncherScope> = buildList {
    add(LauncherScope.All)
    hosts.forEach { add(LauncherScope.Host(it.id)) }
    if (hasGitHubRepos) add(LauncherScope.GitHub)
}

fun cycleScope(current: LauncherScope, scopes: List<LauncherScope>, backwards: Boolean = false): LauncherScope {
    if (scopes.isEmpty()) return current
    val index = scopes.indexOf(current).coerceAtLeast(0)
    return scopes[(index + if (backwards) scopes.size - 1 else 1) % scopes.size]
}

private fun launcherFilter(scope: LauncherScope, rawQuery: String): ResolvedLauncherFilter {
    val query = rawQuery.trim()
    return ResolvedLauncherFilter(scope, query, query.lowercase().split(WHITESPACE).filter { it.isNotEmpty() })
}

private fun hostForPrefix(token: String, hosts: List<HostProfile>): HostProfile? {
    val needle = token.lowercase()
    if (needle.isEmpty()) return null
    fun key(host: HostProfile) = host.label.trim().lowercase().replace(WHITESPACE, "-")
    return hosts.firstOrNull { key(it) == needle } ?: hosts.firstOrNull { key(it).startsWith(needle) }
}

fun resolveFilter(activeScope: LauncherScope, rawQuery: String, hosts: List<HostProfile>): ResolvedLauncherFilter {
    val query = rawQuery.trim()
    GITHUB_PREFIXES.firstOrNull { query.startsWith(it, ignoreCase = true) }?.let { prefix ->
        return launcherFilter(LauncherScope.GitHub, query.drop(prefix.length))
    }
    if (query.startsWith("@")) {
        val token = query.drop(1).split(WHITESPACE, limit = 2)
        hostForPrefix(token.first(), hosts)?.let { host ->
            return launcherFilter(LauncherScope.Host(host.id), token.getOrElse(1) { "" })
        }
    }
    hosts.filter { it.label.isNotBlank() && query.startsWith("${it.label.trim()}:", ignoreCase = true) }
        .maxByOrNull { it.label.length }
        ?.let { host -> return launcherFilter(LauncherScope.Host(host.id), query.drop(host.label.trim().length + 1)) }
    return launcherFilter(activeScope, query)
}

fun normalizeGitHubRemoteSlug(raw: String): String? {
    val trimmed = raw.trim().trimEnd('/')
    val scheme = URL_SCHEMES.firstOrNull { trimmed.startsWith(it) }
    val host: String
    val path: String
    if (scheme != null) {
        val rest = trimmed.removePrefix(scheme)
        host = rest.substringBefore('/').substringAfterLast('@').substringBefore(':')
        path = rest.substringAfter('/', "")
    } else {
        if (!trimmed.startsWith("git@")) return null
        val rest = trimmed.removePrefix("git@")
        host = rest.substringBefore(':')
        path = rest.substringAfter(':', "")
    }
    if (!host.equals("github.com", ignoreCase = true)) return null
    val parts = path.trim('/').split('/')
    if (parts.size != 2) return null
    val owner = parts[0]
    val repo = parts[1].removeSuffix(".git")
    if (owner.isEmpty() || repo.isEmpty()) return null
    return "$owner/$repo".lowercase()
}

fun mergeGitHubReposWithCheckouts(
    hosts: List<HostProfile>,
    repos: List<MultibotGitHubRepoSummary>,
    gitRemotesByHost: Map<String, Map<String, String>>,
    projectDirsByHost: Map<String, List<String>>,
): List<MergedGitHubRepo> {
    val checkouts = multibotHosts(hosts).map { host ->
        val slugs = gitRemotesByHost[host.id].orEmpty().entries
            .associate { (path, url) -> path.trimEnd('/') to normalizeGitHubRemoteSlug(url) }
        val paths = (projectDirsByHost[host.id].orEmpty().map { it.trimEnd('/') } + slugs.keys).distinct().sorted()
        host to paths.map { path -> path to slugs[path] }
    }
    return repos.map { repo ->
        val slug = repo.nameWithOwner.trim().lowercase()
        val folder = ProjectCreate.githubRepoFolderName(repo)
        MergedGitHubRepo(
            repo,
            checkouts.flatMap { (host, paths) ->
                paths
                    .filter { (path, remote) -> if (remote != null) remote == slug else ProjectCreate.folderLeaf(path) == folder }
                    .sortedBy { (path, _) -> if (ProjectCreate.folderLeaf(path) == folder) 0 else 1 }
                    .map { (path, _) -> host to path }
            },
        )
    }
}

fun formatGitHubRepoDetail(entry: MergedGitHubRepo): String {
    val summary = ProjectCreate.githubRepoSubtitle(entry.repo)
    if (entry.clonedOn.isEmpty()) return summary
    val labels = entry.clonedOn.distinctBy { it.first.id }.joinToString(", ") { it.first.label }
    return if (summary == entry.repo.nameWithOwner.trim()) "On $labels" else "On $labels · $summary"
}

fun collectFolders(
    hosts: List<HostProfile>,
    recentFolders: List<RecentFolder>,
    projectDirsByHost: Map<String, List<String>>,
    filter: ResolvedLauncherFilter,
    signals: LauncherFolderSignals = LauncherFolderSignals(),
): List<LauncherFolderEntry> {
    val included = when (val scope = filter.scope) {
        LauncherScope.All -> hosts
        LauncherScope.GitHub -> emptyList()
        is LauncherScope.Host -> hosts.filter { it.id == scope.hostId }
    }
    val hostIds = included.map { it.id }.toSet()
    val recents = recentFolders.filter { it.hostId in hostIds }
    val recent = recents.mapIndexed { index, folder ->
        LauncherFolderEntry(folder.hostId, folder.hostLabel, folder.path, folder.name, true, recents.size - index)
    }
    val cached = included.flatMap { host ->
        projectDirsByHost[host.id].orEmpty()
            .map { it.trim().trimEnd('/') }
            .filter { it.isNotEmpty() }
            .map { path -> LauncherFolderEntry(host.id, host.label, path, ProjectDirs.folderName(path), false, 0) }
    }
    val ranked = rankLauncherFolders(recent + cached, included, signals)
    if (filter.tokens.isEmpty()) return ranked
    return ranked
        .filter { matchesAll("${it.name} ${it.path} ${it.hostLabel}", filter.tokens) }
        .sortedBy { launcherTextMatch(it.path, filter.tokens) }
}

fun filterGitHubRepos(entries: List<MergedGitHubRepo>, filter: ResolvedLauncherFilter): List<MergedGitHubRepo> {
    val scope = filter.scope
    return entries.filter { entry ->
        val browsable = scope !is LauncherScope.Host || filter.tokens.isNotEmpty() ||
            entry.clonedOn.none { it.first.id == scope.hostId }
        browsable && matchesAll(
            "${entry.repo.nameWithOwner} ${entry.repo.description} ${entry.clonedOn.joinToString(" ") { it.first.label }}",
            filter.tokens,
        )
    }
}

private fun createHosts(filter: ResolvedLauncherFilter, hosts: List<HostProfile>): List<HostProfile> {
    val scope = filter.scope
    return multibotHosts(hosts).filter { scope !is LauncherScope.Host || it.id == scope.hostId }
}

fun createActions(
    filter: ResolvedLauncherFilter,
    hosts: List<HostProfile>,
    projectDirsByHost: Map<String, List<String>>,
    gitRemotesByHost: Map<String, Map<String, String>>,
): List<ProjectCreateAction> {
    val targets = createHosts(filter, hosts)
    if (filter.query.isBlank() || targets.isEmpty()) return emptyList()
    val taken = targets
        .map { host -> projectDirsByHost[host.id].orEmpty().map(ProjectCreate::folderLeaf).toSet() }
        .reduce { shared, leaves -> shared intersect leaves }
    val scope = filter.scope
    val otherRemotes = if (scope is LauncherScope.Host) {
        gitRemotesByHost.filterKeys { it != scope.hostId }.values
            .fold(emptyMap<String, String>()) { merged, remotes -> merged + remotes }
    } else {
        emptyMap()
    }
    return ProjectCreate.projectCreateActions(filter.query, taken, otherRemotes)
}

fun createDestinations(
    action: ProjectCreateAction,
    filter: ResolvedLauncherFilter,
    hosts: List<HostProfile>,
    projectDirsByHost: Map<String, List<String>>,
): List<LauncherDestination> = createHosts(filter, hosts)
    .filter { host -> projectDirsByHost[host.id].orEmpty().none { ProjectCreate.folderLeaf(it) == action.folder } }
    .map { LauncherDestination(it, null) }

fun repoDestinations(
    entry: MergedGitHubRepo,
    filter: ResolvedLauncherFilter,
    hosts: List<HostProfile>,
): List<LauncherDestination> {
    val checkouts = entry.clonedOn.distinctBy { it.first.id }.map { (host, path) -> LauncherDestination(host, path) }
    val scope = filter.scope
    if (scope is LauncherScope.Host) {
        val existing = checkouts.filter { it.host.id == scope.hostId }
        return existing.ifEmpty { createHosts(filter, hosts).map { LauncherDestination(it, null) } }
    }
    if (scope == LauncherScope.All && checkouts.size == 1) return checkouts
    val clonedIds = checkouts.map { it.host.id }.toSet()
    return checkouts + multibotHosts(hosts).filter { it.id !in clonedIds }.map { LauncherDestination(it, null) }
}
