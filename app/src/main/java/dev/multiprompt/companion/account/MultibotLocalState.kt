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
    ): SyncLocalState {
        val androidToCanonical = MultibotSyncApply.canonicalKeys(profiles, mapping, sessions)
            .entries.associate { (canonical, android) -> android to canonical }
        val layoutOrEmpty = layout?.workspaces.orEmpty()
        val orderedWorkspaces = syncedWorkspaces.ifEmpty { layoutOrEmpty }.distinct()
        val assigned = syncedSessionWorkspaces.filterValues { it in orderedWorkspaces }
        val tabs = layout?.tabs.orEmpty().mapNotNull { tab ->
            val hostId = mapping[tab.host]?.id ?: return@mapNotNull null
            val androidKey = SessionReadStore.key(hostId, tab.session)
            val canonical = androidToCanonical[androidKey] ?: return@mapNotNull null
            Triple(tab, androidKey, canonical)
        }
        val pinned = androidToCanonical.filterKeys { it in pinnedKeys }.values.toSet()
        val moved = assigned.filterKeys { android -> tabs.none { it.second == android } }
            .mapNotNull { (android, workspace) ->
                val canonical = androidToCanonical[android] ?: return@mapNotNull null
                SyncLocalSession(
                    key = canonical,
                    workspaceName = workspace.takeIf(String::isNotBlank),
                    groupName = null,
                    pinned = canonical in pinned,
                    muted = false,
                    face = null,
                    lastUsedMs = 0L,
                    lastInputMs = null,
                    visits = emptyList(),
                    layoutOwned = false,
                )
            }
        return SyncLocalState(
            hosts = profiles.filterNot { RetiredHosts.isRetired(it.hostname) }
                .distinctBy { it.label }
                .map { SyncHostValue(it.label, it.hostname, it.username, it.port, false) },
            workspaces = orderedWorkspaces.withIndex()
                .map { (index, name) -> SyncLocalWorkspace(name, index.toLong()) },
            groups = groups(layout),
            sessions = (tabs.map { (tab, androidKey, canonical) ->
                val hibernation = hibernations[androidKey]
                SyncLocalSession(
                    key = canonical,
                    workspaceName = (assigned[androidKey] ?: tab.workspace).takeIf { it in orderedWorkspaces },
                    groupName = tab.group?.takeIf(String::isNotBlank),
                    pinned = canonical in pinned,
                    muted = tab.muted == true,
                    face = tab.face,
                    lastUsedMs = tab.used ?: 0L,
                    lastInputMs = tab.input,
                    visits = tab.visits.orEmpty(),
                    hibernatedIndefinitely = hibernation?.indefinitely == true,
                    hibernatedRemindAtMs = hibernation?.remindAtMs,
                    reminderNote = hibernation?.note,
                    hibernateWakeOnReply = hibernation?.wakeOnReply == true,
                    wokeAtMs = hibernation?.wokeAtMs,
                    dissolvedAtMs = hibernation?.dissolvedAtMs,
                    lifecycleOwned = hibernation != null,
                )
            } + moved).distinctBy { it.key },
            favorites = tabs.filter { it.first.favorite == true }.mapTo(mutableSetOf()) { it.third },
            unfavorited = tabs.filter { it.first.favorite == false }.mapTo(mutableSetOf()) { it.third },
            inbox = layout?.settings?.let { settings ->
                SyncInboxValue(
                    frequent = settings["frequent"] ?: true,
                    favorites = settings["favorites"] ?: true,
                    all = settings["all"] ?: true,
                    frequentFirst = settings["frequent_first"] ?: true,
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
                    readAssistantId = session.multibotLastAssistantId
                        ?.takeIf { session.replyActivityEpochSeconds <= stored.readAtSeconds },
                    waitingForPermission = session.multibotWaitingForPermission,
                )
            }.distinctBy { it.key },
        )
    }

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
