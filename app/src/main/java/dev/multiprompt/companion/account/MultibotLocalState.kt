package dev.multiprompt.companion.account

import dev.multiprompt.companion.data.RetiredHosts
import dev.multiprompt.companion.data.SessionReadStore
import dev.multiprompt.companion.data.StoredReadState
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.TmuxSession

object MultibotLocalState {

    fun build(
        layout: AccountLayout?,
        profiles: List<HostProfile>,
        mapping: Map<Int, HostProfile>,
        sessions: List<TmuxSession>,
        pinnedKeys: List<String>,
        collapsedSections: Set<String>? = null,
        reads: Map<String, StoredReadState> = emptyMap(),
    ): SyncLocalState {
        val androidToCanonical = MultibotSyncApply.canonicalKeys(mapping, sessions)
            .entries.associate { (canonical, android) -> android to canonical }
        val tabs = layout?.tabs.orEmpty().mapNotNull { tab ->
            val hostId = mapping[tab.host]?.id ?: return@mapNotNull null
            val canonical = androidToCanonical[SessionReadStore.key(hostId, tab.session)] ?: return@mapNotNull null
            tab to canonical
        }
        val pinned = androidToCanonical.filterKeys { it in pinnedKeys }.values.toSet()
        return SyncLocalState(
            hosts = profiles.filterNot { RetiredHosts.isRetired(it.hostname) }
                .distinctBy { it.label }
                .map { SyncHostValue(it.label, it.hostname, it.username, it.port, false) },
            workspaces = layout?.workspaces.orEmpty().withIndex()
                .map { (index, name) -> SyncLocalWorkspace(name, index.toLong()) },
            groups = groups(layout),
            sessions = tabs.map { (tab, canonical) ->
                SyncLocalSession(
                    key = canonical,
                    workspaceName = tab.workspace.takeIf(String::isNotBlank),
                    groupName = tab.group?.takeIf(String::isNotBlank),
                    pinned = canonical in pinned,
                    muted = tab.muted == true,
                    face = tab.face,
                    lastUsedMs = tab.used ?: 0L,
                    lastInputMs = tab.input,
                    visits = tab.visits.orEmpty(),
                )
            }.distinctBy { it.key },
            favorites = tabs.filter { it.first.favorite == true }.mapTo(mutableSetOf()) { it.second },
            unfavorited = tabs.filter { it.first.favorite == false }.mapTo(mutableSetOf()) { it.second },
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
