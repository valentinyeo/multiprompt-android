package dev.multiprompt.companion.account

import dev.multiprompt.companion.data.RetiredHosts
import dev.multiprompt.companion.data.SessionReadStore
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.TmuxSession
import java.util.UUID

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
)

object MultibotSyncApply {

    fun apply(
        merged: SyncSnapshot,
        profiles: List<HostProfile>,
        layout: AccountLayout?,
        mapping: Map<Int, HostProfile>,
        sessions: List<TmuxSession>,
        nowMs: Long = System.currentTimeMillis(),
    ): SyncApplied {
        val workspaces = merged.workspaces.values.mapNotNull(SyncWorkspaceValue::read)
            .sortedWith(compareBy({ it.position }, { it.name.lowercase() }))
        val groups = merged.groups.values.mapNotNull(SyncGroupValue::read)
            .sortedWith(compareBy({ it.position }, { it.name.lowercase() }))
        val metas = merged.sessionMeta.values.mapNotNull(SyncSessionValue::read)
        val androidByCanonical = canonicalKeys(profiles, mapping, sessions)
        val canonicalByAndroid = androidByCanonical.entries.associate { (canonical, android) -> android to canonical }

        val metaByAndroid = metas.mapNotNull { meta -> androidByCanonical[meta.id]?.let { it to meta } }.toMap()
        val workspaceNamesById = workspaces.associate { it.id to it.name }
        val syncedWorkspaces = workspaces.mapNotNull { it.name.takeIf(::validWorkspaceName) }.distinct()
        val sessionWorkspaces = metaByAndroid.mapNotNull { (android, meta) ->
            val name = meta.workspaceId?.let { workspaceNamesById[it] }?.takeIf(::validWorkspaceName)
                ?: return@mapNotNull null
            android to name
        }.toMap()
        val favicons = LinkedHashMap<String, String>()
        val pins = LinkedHashMap<String, Boolean>()
        metaByAndroid.forEach { (android, meta) ->
            meta.favicon?.let { favicons[android] = it }
            pins[android] = meta.pinned
        }
        return SyncApplied(
            hosts = mergeHosts(profiles, merged.hosts.values.mapNotNull(SyncHostValue::read)),
            layout = layout?.let { current ->
                applyLayout(current, workspaces, groups, metaByAndroid, merged, mapping, canonicalByAndroid)
            },
            favicons = favicons,
            faviconHashes = merged.faviconHashes,
            pins = pins,
            sectionCollapse = SyncSectionCollapse.read(merged.sectionCollapse),
            unreadBoundaries = byAndroid(merged.unreadBoundaries, androidByCanonical),
            waitingSessions = byAndroid(merged.waitingSessions, androidByCanonical),
            hibernatedSessionKeys = metaByAndroid.filterValues { !it.lifecycle().dissolved && it.isHibernatedAt(nowMs) }.keys,
            sessionLifecycle = metaByAndroid.mapValues { (_, meta) -> meta.lifecycle() },
            hiddenWorkspaces = workspaces.filter { it.isHiddenAt(nowMs) }.mapNotNull { it.name.takeIf(::validWorkspaceName) }.toSet(),
            syncedWorkspaceNames = syncedWorkspaces.toSet(),
            syncedWorkspaces = syncedWorkspaces,
            sessionWorkspaces = sessionWorkspaces,
        )
    }

    private fun byAndroid(entities: Map<String, SyncEntity>, androidByCanonical: Map<String, String>): Map<String, SyncEntity> =
        entities.mapNotNull { (canonical, entity) -> androidByCanonical[canonical]?.let { it to entity } }.toMap()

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

    private fun validWorkspaceName(name: String): Boolean =
        name.isNotEmpty() && name.length <= 32 && name.toByteArray(Charsets.UTF_8).size <= 31 &&
            name.none { it.code < 32 || it.code == 127 }

    private fun validGroupName(name: String): Boolean =
        name.isNotEmpty() && name.length <= 64 && name.none { it.code < 32 || it.code == 127 }
}
