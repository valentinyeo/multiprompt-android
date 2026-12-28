package dev.multiprompt.companion.account

sealed interface SyncRun {
    data class Done(val merged: SyncSnapshot, val iconFiles: Map<String, String>) : SyncRun
    data object NotDeployed : SyncRun
    data object SignedOut : SyncRun
    data object Unavailable : SyncRun
    data object Rejected : SyncRun
}

class MultibotSyncEngine(
    private val client: MultibotSyncClient,
    private val journal: MultibotSyncStore,
    private val favicons: MultibotFaviconStore,
    private val now: () -> Long = System::currentTimeMillis,
) {
    fun run(account: String, input: SyncLocalState): SyncRun {
        val loaded = runCatching { journal.load(account) }.getOrNull()
        if (loaded == null && journal.hasJournal(account)) return SyncRun.Unavailable
        val pulled = client.pull()
        val remote = SyncCall.valueOrNull(pulled) ?: return when (pulled) {
            is SyncCall.NotDeployed -> SyncRun.NotDeployed
            is SyncCall.Unauthorized -> SyncRun.SignedOut
            is SyncCall.Rejected -> SyncRun.Rejected
            else -> SyncRun.Unavailable
        }
        if (loaded == null && remote.hasSyncedState()) {
            runCatching { journal.save(account, remote) }
            return SyncRun.Done(remote, syncIcons(remote))
        }
        val last = loaded ?: SyncSnapshot.EMPTY
        val liveFavorites = last.favorites.filterValues { !it.deleted && it.value == true }.keys
        val liveExcluded = last.inboxExcluded.filterValues { !it.deleted && it.value == true }.keys
        val local = input.copy(
            removedFavorites = (liveFavorites intersect input.unfavorited) - input.favorites,
            removedInboxExcluded = (liveExcluded intersect input.inboxIncluded) - input.inboxExcluded,
        )
        val desired = MultibotSyncExport.snapshot(last, local, now())
        val merged = MultibotSyncMerge.merge(desired, remote)
        val needsPush = MultibotSyncMerge.differs(desired, remote)
        val pushed = if (needsPush) client.push(merged) else SyncCall.Ok(remote)
        val accepted = SyncCall.valueOrNull(pushed)
        if (accepted != null) {
            runCatching { journal.save(account, accepted) }
            return SyncRun.Done(accepted, syncIcons(accepted))
        }
        if (pushed is SyncCall.Unauthorized) return SyncRun.SignedOut
        if (loaded != null) runCatching { journal.save(account, merged) }
        return SyncRun.Done(merged, syncIcons(merged))
    }

    fun syncIcons(snapshot: SyncSnapshot): Map<String, String> {
        val referenced = referencedIcons(snapshot)
        referenced.values.toSortedSet().forEach { hash ->
            if (favicons.file(hash) != null) return@forEach
            val bytes = SyncCall.valueOrNull(client.downloadFavicon(hash))
            if (bytes != null) favicons.store(hash, bytes)
        }
        return referenced.mapNotNull { (name, hash) ->
            favicons.path(hash)?.let { name to it }
        }.toMap()
    }

    fun referencedIcons(snapshot: SyncSnapshot): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        snapshot.workspaces.values.forEach { entity ->
            val name = SyncWorkspaceValue.read(entity)?.favicon ?: return@forEach
            snapshot.faviconHashes[name]?.let { out[name] = it }
        }
        snapshot.sessionMeta.values.forEach { entity ->
            val name = SyncSessionValue.read(entity)?.favicon ?: return@forEach
            snapshot.faviconHashes[name]?.let { out[name] = it }
        }
        return out
    }

    private fun SyncSnapshot.hasSyncedState(): Boolean =
        hosts.isNotEmpty() || workspaces.isNotEmpty() || groups.isNotEmpty() || sessionMeta.isNotEmpty() ||
            favorites.isNotEmpty() || inboxSplits != null || sectionCollapse != null ||
            unreadBoundaries.isNotEmpty() || waitingSessions.isNotEmpty() || inboxExcluded.isNotEmpty()
}
