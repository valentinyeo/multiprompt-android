package dev.multiprompt.companion.model

import dev.multiprompt.companion.account.FAVORITES_SPLIT_ID
import dev.multiprompt.companion.account.FREQUENT_SPLIT_ID
import dev.multiprompt.companion.data.SessionReadStore
import dev.multiprompt.companion.data.WorkspaceStore

data class LauncherSessionSignal(
    val hostId: String,
    val workingDirectory: String,
    val inActiveWorkspace: Boolean,
    val activityMs: Long,
)

data class LauncherFolderRule(
    val workspace: String,
    val hostId: String,
    val path: String,
    val hostSpecific: Boolean,
)

data class LauncherFolderSignals(
    val activeWorkspaceName: String? = null,
    val folderRules: List<LauncherFolderRule> = emptyList(),
    val sessions: List<LauncherSessionSignal> = emptyList(),
    val currentHostId: String? = null,
    val currentCwd: String? = null,
)

internal enum class LauncherNameMatch { EXACT, PREFIX, NONE }

internal enum class LauncherTextMatch { EXACT, LEAF_PREFIX, IN_LEAF, ELSEWHERE }

private enum class FolderTier { WORKSPACE, HOME_HOST, OTHER_HOST }

private data class FolderUsage(val sessions: Int = 0, val activityMs: Long = 0L) {
    fun record(activity: Long) = FolderUsage(sessions + 1, maxOf(activityMs, activity))
}

private data class FolderRank(
    val tier: FolderTier,
    val usage: FolderUsage,
    val current: Boolean,
    val workspaceUsage: FolderUsage = FolderUsage(),
    val exactRule: Boolean = false,
    val nameMatch: LauncherNameMatch = LauncherNameMatch.NONE,
)

private val PSEUDO_WORKSPACES = setOf("all", "favorites", "general")
private val REPEATED_SLASHES = Regex("/+")

private val WORKSPACE_ORDER = compareByDescending<FolderRank> { it.workspaceUsage.sessions }
    .thenByDescending { it.exactRule }
    .thenByDescending { it.current }
    .thenBy { it.nameMatch }
    .thenByDescending { it.workspaceUsage.activityMs }
    .thenByDescending { it.usage.sessions }

private val HOST_ORDER = compareByDescending<FolderRank> { it.usage.sessions }
    .thenByDescending { it.usage.activityMs }
    .thenByDescending { it.current }

private val RANK_ORDER = Comparator<FolderRank> { left, right ->
    when {
        left.tier != right.tier -> left.tier.compareTo(right.tier)
        left.tier == FolderTier.WORKSPACE -> WORKSPACE_ORDER.compare(left, right)
        else -> HOST_ORDER.compare(left, right)
    }
}

private val ENTRY_ORDER = compareBy<LauncherFolderEntry>({ it.name.lowercase() }, { it.hostLabel.lowercase() }, { it.path })

internal fun normalizeLauncherPath(raw: String, username: String = ""): String? {
    val path = raw.trim().replace('\\', '/').replace(REPEATED_SLASHES, "/")
    if (path.isEmpty()) return null
    val inHome = username.isNotBlank() && (path == "~" || path.startsWith("~/"))
    val home = if (username == "root") "/root" else "/home/$username"
    val absolute = if (inHome) home + path.drop(1) else path
    return absolute.trimEnd('/').ifEmpty { "/" }
}

private fun words(text: String): List<String> =
    text.map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("").lowercase().split(' ').filter { it.isNotEmpty() }

internal fun launcherNameMatch(workspaceName: String, leaf: String): LauncherNameMatch {
    val name = words(workspaceName).joinToString("")
    val leafWords = words(leaf)
    return when {
        name.isEmpty() -> LauncherNameMatch.NONE
        leafWords.joinToString("") == name -> LauncherNameMatch.EXACT
        (1 until leafWords.size).any { leafWords.take(it).joinToString("") == name } -> LauncherNameMatch.PREFIX
        else -> LauncherNameMatch.NONE
    }
}

internal fun launcherTextMatch(path: String, tokens: List<String>): LauncherTextMatch {
    val query = tokens.joinToString(" ").lowercase()
    val leaf = ProjectDirs.folderName(path).lowercase()
    return when {
        leaf == query || normalizeLauncherPath(path.lowercase()) == normalizeLauncherPath(query) -> LauncherTextMatch.EXACT
        leaf.startsWith(query) -> LauncherTextMatch.LEAF_PREFIX
        tokens.all { it.lowercase() in leaf } -> LauncherTextMatch.IN_LEAF
        else -> LauncherTextMatch.ELSEWHERE
    }
}

internal fun rankLauncherFolders(
    entries: List<LauncherFolderEntry>,
    hosts: List<HostProfile>,
    signals: LauncherFolderSignals,
): List<LauncherFolderEntry> {
    val usernames = hosts.associate { it.id to it.username }
    fun keyOf(hostId: String, path: String): Pair<String, String>? =
        normalizeLauncherPath(path, usernames[hostId].orEmpty())?.let { hostId to it }

    val rows = entries.mapNotNull { entry -> keyOf(entry.hostId, entry.path)?.let { it to entry } }.distinctBy { it.first }
    val rowKeys = rows.map { it.first }.toSet()
    fun rowOf(hostId: String, cwd: String): Pair<String, String>? {
        val key = keyOf(hostId, cwd) ?: return null
        return if (key in rowKeys) key else hostId to (WorkspaceStore.projectRoot(key.second) ?: key.second)
    }

    val workspace = signals.activeWorkspaceName?.takeUnless { it.isBlank() || it.trim().lowercase() in PSEUDO_WORKSPACES }
    val rules = signals.folderRules.mapNotNull { rule -> keyOf(rule.hostId, rule.path)?.let { rule.copy(path = it.second) } }
    val workspaceSessions = signals.sessions.filter { workspace != null && it.inActiveWorkspace }
    fun usageOf(sessions: List<LauncherSessionSignal>): Map<Pair<String, String>, FolderUsage> = buildMap {
        sessions.forEach { session ->
            rowOf(session.hostId, session.workingDirectory)?.let { put(it, (get(it) ?: FolderUsage()).record(session.activityMs)) }
        }
    }
    val usage = usageOf(signals.sessions)
    val workspaceUsage = usageOf(workspaceSessions)
    val workspaceHosts = workspaceSessions.map { it.hostId } +
        rules.filter { it.hostSpecific && it.workspace == workspace }.map { it.hostId }
    val homeHosts = workspaceHosts.ifEmpty { listOfNotNull(signals.currentHostId) }.toSet()
    val currentRow = signals.currentHostId?.let { rowOf(it, signals.currentCwd.orEmpty()) }

    fun rank(key: Pair<String, String>, entry: LauncherFolderEntry): FolderRank {
        val (hostId, path) = key
        val rowUsage = usage[key] ?: FolderUsage()
        val current = key == currentRow
        if (workspace != null) {
            val matching = rules.filter { it.hostId == hostId && (it.path == "/" || path == it.path || path.startsWith("${it.path}/")) }
            val exactRule = matching.any { it.workspace == workspace && it.path == path }
            val routed = matching.maxWithOrNull(compareBy({ it.path.length }, { it.hostSpecific }))?.workspace == workspace
            val inWorkspace = workspaceUsage[key] ?: FolderUsage()
            val nameMatch = launcherNameMatch(workspace, entry.name)
            if (inWorkspace.sessions > 0 || exactRule || routed || nameMatch != LauncherNameMatch.NONE) {
                return FolderRank(FolderTier.WORKSPACE, rowUsage, current, inWorkspace, exactRule, nameMatch)
            }
        }
        return if (hostId in homeHosts) {
            FolderRank(FolderTier.HOME_HOST, rowUsage, current)
        } else {
            FolderRank(FolderTier.OTHER_HOST, rowUsage, current = false)
        }
    }

    return rows.map { (key, entry) -> rank(key, entry) to entry }
        .sortedWith { (leftRank, left), (rightRank, right) ->
            val byRank = RANK_ORDER.compare(leftRank, rightRank)
            val byRecent = if (leftRank.tier == FolderTier.WORKSPACE) 0 else right.recentScore.compareTo(left.recentScore)
            when {
                byRank != 0 -> byRank
                byRecent != 0 -> byRecent
                else -> ENTRY_ORDER.compare(left, right)
            }
        }
        .map { it.second }
}

internal fun launcherFolderSignals(
    selectedWorkspace: String?,
    generalWorkspace: String?,
    sessions: List<TmuxSession>,
    sessionWorkspaces: Map<String, String>,
    dissolvedKeys: Set<String>,
    currentChat: TmuxSession?,
    folderRules: List<LauncherFolderRule>,
): LauncherFolderSignals {
    val active = selectedWorkspace?.takeUnless { it == FAVORITES_SPLIT_ID || it == FREQUENT_SPLIT_ID || it == generalWorkspace }
    return LauncherFolderSignals(
        activeWorkspaceName = active,
        folderRules = folderRules,
        sessions = sessions.mapNotNull { session ->
            val key = SessionReadStore.key(session.hostId, session.name)
            if (session.multibotArchived || key in dissolvedKeys) return@mapNotNull null
            LauncherSessionSignal(
                hostId = session.hostId,
                workingDirectory = session.workingDirectory,
                inActiveWorkspace = active != null && sessionWorkspaces[key] == active,
                activityMs = session.multibotLastAssistantMs
                    ?: session.multibotUpdatedAtMs.takeIf { it > 0L }
                    ?: (session.lastActivityEpochSeconds * 1000L),
            )
        },
        currentHostId = currentChat?.hostId,
        currentCwd = currentChat?.workingDirectory,
    )
}
