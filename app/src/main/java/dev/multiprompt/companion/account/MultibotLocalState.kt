package dev.multiprompt.companion.account

import dev.multiprompt.companion.data.RetiredHosts
import dev.multiprompt.companion.data.SessionReadStore
import dev.multiprompt.companion.data.StoredReadState
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.TmuxSession

data class LocalHibernation(
    val indefinitely: Boolean = false,
    val remindAtMs: Long? = null,
    val note: String? = null,
    val wakeOnReply: Boolean = false,
    val dissolvedAtMs: Long? = null,
    val wokeAtMs: Long? = null,
)

object MultibotLocalState {

    fun build(
        layout: AccountLayout?,
        profiles: List<HostProfile>,
        mapping: Map<Int, HostProfile>,
        sessions: List<TmuxSession>,
        pinnedKeys: List<String>,
        collapsedSections: Set<String>? = null,
        reads: Map<String, StoredReadState> = emptyMap(),
        syncedWorkspaces: List<String> = emptyList(),
        syncedSessionWorkspaces: Map<String, String> = emptyMap(),
        hibernations: Map<String, LocalHibernation> = emptyMap(),
        syncedFavorites: Set<String> = emptySet(),
        syncedUnfavorited: Set<String> = emptySet(),
        syncedMuted: Set<String> = emptySet(),
        syncedUnmuted: Set<String> = emptySet(),
        syncedFrequentActivity: Map<String, SyncFrequentActivity> = emptyMap(),
        syncedInboxSplits: SyncInboxValue? = null,
        workspaceArchiveChoices: Map<String, Boolean> = emptyMap(),
        syncedInboxExcluded: Set<String> = emptySet(),
        syncedInboxIncluded: Set<String> = emptySet(),
        multibotSynced: Boolean = false,
    ): SyncLocalState {
        val effectiveLayout = if (multibotSynced) null else layout
        val androidToCanonical = MultibotSyncApply.canonicalKeys(profiles, mapping, sessions)
            .entries.associate { (canonical, android) -> android to canonical }
        val layoutOrEmpty = effectiveLayout?.workspaces.orEmpty()
        val orderedWorkspaces = syncedWorkspaces.ifEmpty { layoutOrEmpty }.distinct()
        val assigned = syncedSessionWorkspaces.filterValues { it in orderedWorkspaces }
        val tabs = effectiveLayout?.tabs.orEmpty().mapNotNull { tab ->
            val hostId = mapping[tab.host]?.id ?: return@mapNotNull null
            val androidKey = SessionReadStore.key(hostId, tab.session)
            val canonical = androidToCanonical[androidKey] ?: return@mapNotNull null
            Triple(tab, androidKey, canonical)
        }
        val pinned = androidToCanonical.filterKeys { it in pinnedKeys }.values.toSet()
        val local = sessions.mapNotNull { session ->
            val android = SessionReadStore.key(session.hostId, session.name)
            val canonical = androidToCanonical[android] ?: return@mapNotNull null
            val tab = effectiveLayout?.let { AccountHostMap.tabFor(session, it, mapping) }
            val workspaceName = (assigned[android] ?: tab?.workspace).takeIf { it in orderedWorkspaces }
            val mutedExplicit = tab != null || android in syncedMuted || android in syncedUnmuted
            val activity = syncedFrequentActivity[android]
            val hasExportable = tab != null || workspaceName != null || mutedExplicit || activity != null || canonical in pinned
            if (!hasExportable) return@mapNotNull null
            android to SyncLocalSession(
                key = canonical,
                workspaceName = workspaceName,
                groupName = tab?.group?.takeIf(String::isNotBlank),
                pinned = canonical in pinned,
                muted = when {
                    android in syncedMuted -> true
                    android in syncedUnmuted -> false
                    else -> tab?.muted == true
                },
                face = tab?.face,
                lastUsedMs = tab?.used ?: 0L,
                lastInputMs = listOfNotNull(tab?.input, activity?.lastInputMs).maxOrNull(),
                visits = mergeFrequentVisits(tab?.visits, activity?.visits),
                layoutOwned = tab != null,
                mutedExplicit = mutedExplicit,
            )
        }
        val sessionFavorites = sessions.mapNotNull { session ->
            val android = SessionReadStore.key(session.hostId, session.name)
            val canonical = androidToCanonical[android] ?: return@mapNotNull null
            android to canonical
        }
        val moved = assigned.keys.filter { android -> local.none { it.first == android } }
            .filterNot { android -> sessions.any { SessionReadStore.key(it.hostId, it.name) == android } }
            .mapNotNull { android ->
                val canonical = androidToCanonical[android] ?: return@mapNotNull null
                SyncLocalSession(
                    key = canonical,
                    workspaceName = assigned[android]?.takeIf(String::isNotBlank),
                    groupName = null,
                    pinned = canonical in pinned,
                    muted = android in syncedMuted,
                    face = null,
                    lastUsedMs = 0L,
                    lastInputMs = syncedFrequentActivity[android]?.lastInputMs,
                    visits = syncedFrequentActivity[android]?.visits.orEmpty(),
                    layoutOwned = false,
                    mutedExplicit = android in syncedMuted || android in syncedUnmuted,
                )
            }
        return SyncLocalState(
            hosts = profiles.filterNot { it.isBridged || RetiredHosts.isRetired(it.hostname) }
                .distinctBy { it.label }
                .map { SyncHostValue(it.label, it.hostname, it.username, it.port) },
            workspaces = orderedWorkspaces.withIndex()
                .map { (index, name) ->
                    SyncLocalWorkspace(name, index.toLong(), workspaceArchiveChoices[name])
                },
            groups = groups(effectiveLayout),
            sessions = (local.map { (androidKey, exportable) ->
                val hibernation = hibernations[androidKey]
                exportable.copy(
                    hibernatedIndefinitely = hibernation?.indefinitely == true,
                    hibernatedRemindAtMs = hibernation?.remindAtMs,
                    reminderNote = hibernation?.note,
                    hibernateWakeOnReply = hibernation?.wakeOnReply == true,
                    wokeAtMs = hibernation?.wokeAtMs,
                    dissolvedAtMs = hibernation?.dissolvedAtMs,
                    lifecycleOwned = hibernation != null,
                )
            } + moved).distinctBy { it.key },
            favorites = sessionFavorites.filter { (android, _) ->
                if (android in syncedUnfavorited) false else android in syncedFavorites || hasLegacyFavorite(tabs, android)
            }.mapTo(mutableSetOf()) { it.second },
            unfavorited = sessionFavorites.filter { (android, _) ->
                if (android in syncedFavorites) false else android in syncedUnfavorited || hasLegacyUnfavorite(tabs, android)
            }.mapTo(mutableSetOf()) { it.second },
            inboxExcluded = sessionFavorites.filter { (android, _) ->
                android !in syncedInboxIncluded && android in syncedInboxExcluded
            }.mapTo(mutableSetOf()) { it.second },
            inboxIncluded = sessionFavorites.filter { (android, _) ->
                android !in syncedInboxExcluded && android in syncedInboxIncluded
            }.mapTo(mutableSetOf()) { it.second },
            inbox = syncedInboxSplits ?: effectiveLayout?.settings?.let { settings ->
                SyncInboxValue(
                    frequent = settings["frequent"] ?: true,
                    favorites = settings["favorites"] ?: true,
                    all = settings["all"] ?: true,
                    frequentFirst = settings["frequent_first"] ?: true,
                    proactive = settings[PROACTIVE_SPLIT_SETTING] ?: true,
                )
            },
            sectionCollapse = collapsedSections?.let(SyncSectionCollapse::of),
            reads = sessions.mapNotNull { session ->
                val android = SessionReadStore.key(session.hostId, session.name)
                val canonical = androidToCanonical[android] ?: return@mapNotNull null
                val stored = reads[android] ?: return@mapNotNull null
                SyncLocalRead(
                    key = canonical,
                    stored = stored,
                    readAssistantId = stored.lastReadAssistantId ?: session.multibotLastAssistantId
                        ?.takeIf { session.replyActivityEpochSeconds <= stored.readAtSeconds },
                    waitingForPermission = session.multibotWaitingForPermission,
                )
            }.distinctBy { it.key },
        )
    }

    private fun hasLegacyFavorite(tabs: List<Triple<AccountTab, String, String>>, android: String): Boolean =
        tabs.any { (tab, androidKey, _) -> androidKey == android && tab.favorite == true }

    private fun hasLegacyUnfavorite(tabs: List<Triple<AccountTab, String, String>>, android: String): Boolean =
        tabs.any { (tab, androidKey, _) -> androidKey == android && tab.favorite == false }

    private fun groups(layout: AccountLayout?): List<SyncLocalGroup> {
        if (layout == null) return emptyList()
        val named = layout.tabs.flatMap { tab ->
            listOfNotNull(
                tab.group?.takeIf(String::isNotBlank)?.let { it to tab.workspace },
                tab.starredGroup?.takeIf(String::isNotBlank)?.let { it to tab.workspace },
            )
        }
        return named.distinctBy { it.first }.map { (name, workspace) -> SyncLocalGroup(name, workspace) }
    }
}
