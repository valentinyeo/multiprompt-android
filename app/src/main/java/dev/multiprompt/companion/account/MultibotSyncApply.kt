package dev.multiprompt.companion.account

import dev.multiprompt.companion.data.RetiredHosts
import dev.multiprompt.companion.data.SessionReadStore
import dev.multiprompt.companion.model.HostBackend
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.LauncherFolderRule
import dev.multiprompt.companion.model.TmuxSession
import java.util.UUID

data class SyncFrequentActivity(val lastInputMs: Long? = null, val visits: List<Long> = emptyList())

data class SyncApplied(
    val hosts: List<HostProfile> = emptyList(),
    val layout: AccountLayout? = null,
    val favicons: Map<String, String> = emptyMap(),
    val faviconHashes: Map<String, String> = emptyMap(),
    val pins: Map<String, Boolean> = emptyMap(),
    val sectionCollapse: SyncSectionCollapse? = null,
    val unreadBoundaries: Map<String, SyncEntity> = emptyMap(),
    val waitingSessions: Map<String, SyncEntity> = emptyMap(),
    val hibernatedSessionKeys: Set<String> = emptySet(),
    val sessionLifecycle: Map<String, SyncSessionLifecycle> = emptyMap(),
    val hiddenWorkspaces: Set<String> = emptySet(),
    val syncedWorkspaceNames: Set<String> = emptySet(),
    val syncedWorkspaces: List<String> = emptyList(),
    val sessionWorkspaces: Map<String, String> = emptyMap(),
    val explicitSessionWorkspaces: Map<String, String> = emptyMap(),
    val workspaceFavicons: Map<String, String> = emptyMap(),
    val favoriteSessionKeys: Set<String> = emptySet(),
    val unfavoritedSessionKeys: Set<String> = emptySet(),
    val mutedSessionKeys: Set<String> = emptySet(),
    val unmutedSessionKeys: Set<String> = emptySet(),
    val inboxExcludedSessionKeys: Set<String> = emptySet(),
    val inboxIncludedSessionKeys: Set<String> = emptySet(),
    val frequentActivity: Map<String, SyncFrequentActivity> = emptyMap(),
    val inboxSplits: SyncInboxValue? = null,
)

object MultibotSyncApply {

    const val GENERAL_WORKSPACE_ID = "general"

    fun apply(
        merged: SyncSnapshot,
        profiles: List<HostProfile>,
        layout: AccountLayout?,
        mapping: Map<Int, HostProfile>,
        sessions: List<TmuxSession>,
        nowMs: Long = System.currentTimeMillis(),
    ): SyncApplied {
        val remoteHosts = merged.hosts.values.mapNotNull(SyncHostValue::read)
        val mergedHosts = mergeHosts(profiles.filterNot { it.isBridged }, remoteHosts)
        val workspaces = merged.workspaces.values.mapNotNull(SyncWorkspaceValue::read)
            .sortedWith(compareBy({ it.position }, { it.name.lowercase() }))
        val groups = merged.groups.values.mapNotNull(SyncGroupValue::read)
            .sortedWith(compareBy({ it.position }, { it.name.lowercase() }))
        val placements = SyncPlacements(merged.workspaces, merged.groups)
        val metas = merged.sessionMeta.values.mapNotNull(SyncSessionValue::read)
            .map { it.copy(workspaceId = placements.healedWorkspaceId(it.workspaceId, it.groupId)) }
        val androidByCanonical = canonicalIndex(mergedHosts, profiles, remoteHosts, mapping, sessions)
        val canonicalByAndroid = androidByCanonical.entries.associate { (canonical, android) -> android to canonical }
        val metaByAndroid = resolveMeta(metas, androidByCanonical, sessions)
        val liveWorkspaces = workspaces.filter { validSyncWorkspaceName(it.name) }
        val workspaceNamesById = liveWorkspaces.associate { it.id to it.name }
        val syncedWorkspaces = liveWorkspaces.map { it.name }.distinct()
        val generalName = liveWorkspaces.firstOrNull { it.id == GENERAL_WORKSPACE_ID }?.name
            ?: liveWorkspaces.firstOrNull { it.name.equals("General", ignoreCase = true) }?.name
        val favoriteSessionKeys = resolveKeys(
            merged.favorites.filterValues { !it.deleted && it.liveValue() == true }.keys,
            androidByCanonical,
            sessions,
        )
        val unfavoritedSessionKeys = resolveKeys(
            merged.favorites.filterValues { it.deleted }.keys,
            androidByCanonical,
            sessions,
        ) - favoriteSessionKeys
        val explicitSessionWorkspaces = explicitWorkspaceAssignments(
            sessions = sessions,
            metaByAndroid = metaByAndroid,
            workspaceNamesById = workspaceNamesById,
            syncedWorkspaceSet = syncedWorkspaces.toSet(),
        )
        val sessionWorkspaces = sessionWorkspaces(
            sessions = sessions,
            hosts = mergedHosts + profiles,
            explicit = explicitSessionWorkspaces,
            workspaces = liveWorkspaces,
            syncedWorkspaceSet = syncedWorkspaces.toSet(),
            generalName = generalName,
            remoteHosts = remoteHosts,
        )
        val workspaceFavicons = liveWorkspaces.mapNotNull { workspace ->
            workspace.favicon?.let { workspace.name to it }
        }.toMap()
        val inboxExcludedSessionKeys = resolveKeys(
            merged.inboxExcluded.filterValues { !it.deleted && it.liveValue() == true }.keys,
            androidByCanonical,
            sessions,
        )
        val inboxIncludedSessionKeys = resolveKeys(
            merged.inboxExcluded.filterValues { it.deleted }.keys,
            androidByCanonical,
            sessions,
        ) - inboxExcludedSessionKeys
        val favicons = LinkedHashMap<String, String>()
        val pins = LinkedHashMap<String, Boolean>()
        metaByAndroid.forEach { (android, meta) ->
            meta.favicon?.let { favicons[android] = it }
            pins[android] = meta.pinned
        }
        sessionWorkspaces.forEach { (android, workspaceName) ->
            if (android in favicons) return@forEach
            workspaceFavicons[workspaceName]?.let { favicons[android] = it }
        }
        return SyncApplied(
            hosts = mergedHosts,
            layout = layout?.let { current ->
                applyLayout(current, workspaces, groups, metaByAndroid, merged, mapping, canonicalByAndroid)
            },
            favicons = favicons,
            faviconHashes = merged.faviconHashes,
            pins = pins,
            sectionCollapse = SyncSectionCollapse.read(merged.sectionCollapse),
            unreadBoundaries = entitiesByAndroid(merged.unreadBoundaries, androidByCanonical, sessions),
            waitingSessions = entitiesByAndroid(merged.waitingSessions, androidByCanonical, sessions),
            hibernatedSessionKeys = metaByAndroid.filterValues { !it.lifecycle().dissolved && it.isHibernatedAt(nowMs) }.keys,
            sessionLifecycle = metaByAndroid.mapValues { (_, meta) -> meta.lifecycle() },
            hiddenWorkspaces = liveWorkspaces.filter { it.isHiddenAt(nowMs) }.map { it.name }.toSet(),
            syncedWorkspaceNames = syncedWorkspaces.toSet(),
            syncedWorkspaces = syncedWorkspaces,
            sessionWorkspaces = sessionWorkspaces,
            explicitSessionWorkspaces = explicitSessionWorkspaces,
            workspaceFavicons = workspaceFavicons,
            favoriteSessionKeys = favoriteSessionKeys,
            unfavoritedSessionKeys = unfavoritedSessionKeys,
            mutedSessionKeys = metaByAndroid.filterValues { it.muted }.keys,
            unmutedSessionKeys = metaByAndroid.filterValues { !it.muted }.keys,
            inboxExcludedSessionKeys = inboxExcludedSessionKeys,
            inboxIncludedSessionKeys = inboxIncludedSessionKeys,
            frequentActivity = metaByAndroid.mapNotNull { (android, meta) ->
                if (meta.lastInputMs != null || meta.visits.isNotEmpty()) {
                    android to SyncFrequentActivity(meta.lastInputMs, meta.visits)
                } else null
            }.toMap(),
            inboxSplits = SyncInboxValue.read(merged.inboxSplits),
        )
    }

    fun generalWorkspaceName(snapshot: SyncSnapshot): String? =
        snapshot.workspaces.values.mapNotNull(SyncWorkspaceValue::read).firstOrNull { it.id == GENERAL_WORKSPACE_ID }?.name

    fun launcherFolderRules(snapshot: SyncSnapshot, profiles: List<HostProfile>): List<LauncherFolderRule> {
        val remoteHosts = snapshot.hosts.values.mapNotNull(SyncHostValue::read)
        val aliases = profiles.map { profile -> profile.id to hostLabels(profile, remoteHosts).map { it.lowercase() } }
        return snapshot.workspaces.values.mapNotNull(SyncWorkspaceValue::read)
            .filter { it.id != GENERAL_WORKSPACE_ID && validSyncWorkspaceName(it.name) }
            .sortedWith(compareBy({ it.position }, { it.name.lowercase() }))
            .flatMap { workspace ->
                workspace.folders.flatMap { folder ->
                    val host = folder.host?.trim()?.lowercase()
                    aliases.filter { (_, labels) -> host == null || host in labels }
                        .map { (hostId, _) -> LauncherFolderRule(workspace.name, hostId, folder.path, host != null) }
                }
            }
    }

    private fun explicitWorkspaceAssignments(
        sessions: List<TmuxSession>,
        metaByAndroid: Map<String, SyncSessionValue>,
        workspaceNamesById: Map<String, String>,
        syncedWorkspaceSet: Set<String>,
    ): Map<String, String> = sessions.mapNotNull { session ->
        val android = SessionReadStore.key(session.hostId, session.name)
        val synced = metaByAndroid[android]?.workspaceId?.let { workspaceNamesById[it] }
            ?.takeIf { it in syncedWorkspaceSet }
            ?: return@mapNotNull null
        android to synced
    }.toMap()

    private fun sessionWorkspaces(
        sessions: List<TmuxSession>,
        hosts: List<HostProfile>,
        explicit: Map<String, String>,
        workspaces: List<SyncWorkspaceValue>,
        syncedWorkspaceSet: Set<String>,
        generalName: String?,
        remoteHosts: List<SyncHostValue>,
    ): Map<String, String> {
        val labels = hosts.groupBy { it.id }.mapValues { (_, group) ->
            group.flatMap { hostLabels(it, remoteHosts) }.mapTo(HashSet()) { it.lowercase() }
        }
        val multibotHosts = hosts.filter { it.backend == HostBackend.MULTIBOT }.mapTo(HashSet()) { it.id }
        return sessions.mapNotNull { session ->
            val android = SessionReadStore.key(session.hostId, session.name)
            val direct = explicit[android]
            if (direct != null) return@mapNotNull android to direct
            if (!session.isMultibot && session.hostId !in multibotHosts) return@mapNotNull null
            val routed = folderWorkspace(session, workspaces, syncedWorkspaceSet, labels[session.hostId].orEmpty())
                ?: session.workspaceName.trim().takeIf { it in syncedWorkspaceSet }
                ?: generalName
            routed?.let { android to it }
        }.toMap()
    }

    private fun folderWorkspace(
        session: TmuxSession,
        workspaces: List<SyncWorkspaceValue>,
        syncedWorkspaceSet: Set<String>,
        hostAliases: Set<String>,
    ): String? {
        val cwd = normalizeDirectory(session.workingDirectory) ?: return null
        return workspaces
            .filter { it.id != GENERAL_WORKSPACE_ID && it.name in syncedWorkspaceSet }
            .flatMap { workspace -> workspace.folders.map { folder -> workspace to folder } }
            .mapNotNull { (workspace, folder) ->
                val path = normalizeDirectory(folder.path) ?: return@mapNotNull null
                val hostMatches = folder.host == null || folder.host.trim().lowercase() in hostAliases
                if (!hostMatches) return@mapNotNull null
                val pathMatches = path == "/" || cwd == path || cwd.startsWith("$path/")
                if (!pathMatches) return@mapNotNull null
                Triple(workspace, folder, path)
            }
            .maxWithOrNull(
                compareBy({ it.third.length }, { it.second.host != null }, { -it.first.position }),
            )?.first?.name
    }

    private fun normalizeDirectory(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed == "/") return "/"
        return trimmed.trimEnd('/').ifEmpty { "/" }
    }

    private fun resolveKeys(
        canonicalKeys: Collection<String>,
        androidByCanonical: Map<String, String>,
        sessions: List<TmuxSession>,
    ): Set<String> {
        val out = LinkedHashSet<String>()
        canonicalKeys.forEach { key -> androidByCanonical[key]?.let(out::add) }
        canonicalKeys.forEach { key -> resolveSessionKey(key, androidByCanonical, sessions)?.let(out::add) }
        return out
    }

    private fun resolveSessionKey(
        canonicalKey: String,
        androidByCanonical: Map<String, String>,
        sessions: List<TmuxSession>,
    ): String? {
        androidByCanonical[canonicalKey]?.let { return it }
        val parts = canonicalKey.split(":", limit = 3)
        if (parts.size < 3) return null
        val agent = parts[1]
        val sid = parts[2]
        if (sid.isBlank()) return null
        val match = sessions.filter { it.isMultibot }
            .filter { MultibotSyncKeys.agent(it).equals(agent, ignoreCase = true) }
            .filter { it.name == sid || it.multibotSessionId == sid }
            .singleOrNull() ?: return null
        return SessionReadStore.key(match.hostId, match.name)
    }

    private fun resolveMeta(
        metas: List<SyncSessionValue>,
        androidByCanonical: Map<String, String>,
        sessions: List<TmuxSession>,
    ): Map<String, SyncSessionValue> {
        val out = LinkedHashMap<String, SyncSessionValue>()
        metas.forEach { meta -> androidByCanonical[meta.id]?.let { out.putIfAbsent(it, meta) } }
        metas.forEach { meta -> resolveSessionKey(meta.id, androidByCanonical, sessions)?.let { out.putIfAbsent(it, meta) } }
        return out
    }

    private fun entitiesByAndroid(
        entities: Map<String, SyncEntity>,
        androidByCanonical: Map<String, String>,
        sessions: List<TmuxSession>,
    ): Map<String, SyncEntity> {
        val out = LinkedHashMap<String, SyncEntity>()
        entities.forEach { (canonical, entity) -> androidByCanonical[canonical]?.let { out.putIfAbsent(it, entity) } }
        entities.forEach { (canonical, entity) ->
            resolveSessionKey(canonical, androidByCanonical, sessions)?.let { out.putIfAbsent(it, entity) }
        }
        return out
    }

    private fun canonicalIndex(
        mergedHosts: List<HostProfile>,
        profiles: List<HostProfile>,
        remoteHosts: List<SyncHostValue>,
        mapping: Map<Int, HostProfile>,
        sessions: List<TmuxSession>,
    ): Map<String, String> = buildMap {
        (mergedHosts + profiles + mapping.values).groupBy { it.id }.forEach { (hostId, group) ->
            val labels = group.flatMap { hostLabels(it, remoteHosts) }.distinct()
            sessions.filter { it.hostId == hostId }.forEach { session ->
                labels.forEach { label ->
                    put(MultibotSyncKeys.canonical(label, session), SessionReadStore.key(session.hostId, session.name))
                }
            }
        }
    }

    private fun hostLabels(host: HostProfile, remoteHosts: List<SyncHostValue>): List<String> =
        (listOfNotNull(host.label) + remoteHosts.filter {
            !host.isBridged && it.hostname.equals(host.hostname, ignoreCase = true) && it.user == host.username
        }.map { it.label })
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

    fun mergeHosts(profiles: List<HostProfile>, remote: List<SyncHostValue>): List<HostProfile> {
        if (remote.isEmpty()) return profiles
        val next = profiles.toMutableList()
        remote.filterNot { RetiredHosts.isRetired(it.hostname) }.forEach { host ->
            val index = next.indexOfFirst { it.label.equals(host.label, ignoreCase = true) }
                .takeIf { it >= 0 }
                ?: next.indexOfFirst {
                    it.hostname.equals(host.hostname, ignoreCase = true) && it.username == host.user
                }
            if (index < 0) {
                next += HostProfile(
                    id = UUID.randomUUID().toString(),
                    label = host.label,
                    hostname = host.hostname,
                    port = host.port.coerceIn(1, 65_535),
                    username = host.user,
                )
                return@forEach
            }
            val current = next[index]
            val endpointMoved = !current.hostname.equals(host.hostname, ignoreCase = true) ||
                current.port != host.port || current.username != host.user
            val updated = current.copy(
                label = host.label,
                hostname = host.hostname,
                port = host.port.coerceIn(1, 65_535),
                username = host.user,
                hostKeyType = if (endpointMoved) null else current.hostKeyType,
                hostKeyFingerprint = if (endpointMoved) null else current.hostKeyFingerprint,
                hostKeys = if (endpointMoved) emptyList() else current.hostKeys,
                dismissedHostKeyFingerprint = if (endpointMoved) null else current.dismissedHostKeyFingerprint,
            )
            if (updated == current) return@forEach
            next[index] = updated
        }
        return next
    }

    fun canonicalKeys(mapping: Map<Int, HostProfile>, sessions: List<TmuxSession>): Map<String, String> =
        canonicalKeys(emptyList(), mapping, sessions)

    fun canonicalKeys(
        profiles: List<HostProfile>,
        mapping: Map<Int, HostProfile>,
        sessions: List<TmuxSession>,
    ): Map<String, String> = buildMap {
        (profiles + mapping.values).distinctBy { it.id }.forEach { host ->
            sessions.filter { it.hostId == host.id }.forEach { session ->
                put(MultibotSyncKeys.canonical(host.label, session), SessionReadStore.key(session.hostId, session.name))
            }
        }
    }

    fun canonicalKey(tab: AccountTab, mapping: Map<Int, HostProfile>, sessions: List<TmuxSession>): String? {
        val host = mapping[tab.host] ?: return null
        val session = sessions.firstOrNull { it.hostId == host.id && it.name.equals(tab.session, ignoreCase = true) }
            ?: return null
        return MultibotSyncKeys.canonical(host.label, session)
    }

    private fun applyLayout(
        layout: AccountLayout,
        workspaces: List<SyncWorkspaceValue>,
        groups: List<SyncGroupValue>,
        metaByAndroid: Map<String, SyncSessionValue>,
        merged: SyncSnapshot,
        mapping: Map<Int, HostProfile>,
        canonicalByAndroid: Map<String, String>,
    ): AccountLayout? {
        val workspaceNamesById = workspaces.associate { it.id to it.name }
        val groupNamesById = groups.associate { it.id to it.name }
        val liveFavorites = merged.favorites.filterValues { !it.deleted && it.liveValue() == true }.keys
        val tombstonedFavorites = merged.favorites.filterValues { it.deleted }.keys
        val tabs = layout.tabs.map { tab ->
            val androidKey = mapping[tab.host]?.let { SessionReadStore.key(it.id, tab.session) }
            val meta = androidKey?.let { metaByAndroid[it] } ?: return@map tab
            val canonical = androidKey?.let { canonicalByAndroid[it] }
            tab.copy(
                workspace = meta.workspaceId?.let { workspaceNamesById[it] }?.takeIf(::validWorkspaceName) ?: tab.workspace,
                group = meta.groupId?.let { groupNamesById[it] }?.takeIf(::validGroupName) ?: tab.group,
                starredGroup = meta.starredGroupId?.let { groupNamesById[it] }?.takeIf(::validGroupName) ?: tab.starredGroup,
                muted = meta.muted,
                face = meta.face?.takeIf { it in 0..19 } ?: tab.face,
                input = listOfNotNull(tab.input, meta.lastInputMs).maxOrNull(),
                used = listOfNotNull(tab.used, meta.lastUsedMs).maxOrNull(),
                visits = mergeVisits(tab.visits, meta.visits),
                favorite = when {
                    canonical == null -> tab.favorite
                    canonical in liveFavorites -> true
                    canonical in tombstonedFavorites -> false
                    else -> tab.favorite
                },
            )
        }
        val syncedNames = workspaces.mapNotNull { it.name.takeIf(::validWorkspaceName) }.distinct()
        val ordered = syncedNames.ifEmpty {
            (layout.workspaces + tabs.map { it.workspace }).filter(::validWorkspaceName).distinct()
        }
        if (ordered.isEmpty()) return null
        val kept = ordered.take(9)
        val fallbackWorkspace = kept.firstOrNull { it.equals("General", ignoreCase = true) } ?: kept.first()
        val groupOrder = (groups.map { it.name } + layout.groupOrder.orEmpty())
            .filter(::validGroupName).distinct().take(MAX_GROUPS).takeIf { it.isNotEmpty() }
        val settings = SyncInboxValue.read(merged.inboxSplits)?.let { inbox ->
            layout.settings.orEmpty() + mapOf(
                "frequent" to inbox.frequent,
                "favorites" to inbox.favorites,
                "all" to inbox.all,
                "frequent_first" to inbox.frequentFirst,
            )
        } ?: layout.settings
        return runCatching {
            layout.copy(
                workspaces = kept,
                workspaceColors = layout.workspaceColors.filterKeys { it in kept },
                tabs = tabs.map { tab -> if (tab.workspace in kept) tab else tab.copy(workspace = fallbackWorkspace) },
                settings = settings,
                groupOrder = groupOrder,
            ).validate()
        }.getOrNull()
    }

    private fun validSyncWorkspaceName(name: String): Boolean =
        name.isNotEmpty() && name.length <= 128 && name.none { it.code < 32 || it.code == 127 }

    private fun validWorkspaceName(name: String): Boolean =
        name.isNotEmpty() && name.length <= 32 && name.toByteArray(Charsets.UTF_8).size <= 31 &&
            name.none { it.code < 32 || it.code == 127 }

    private fun validGroupName(name: String): Boolean =
        name.isNotEmpty() && name.length <= 64 && name.none { it.code < 32 || it.code == 127 }
}
