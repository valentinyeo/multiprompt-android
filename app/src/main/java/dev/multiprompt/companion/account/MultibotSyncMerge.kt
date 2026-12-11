package dev.multiprompt.companion.account

import org.json.JSONArray
import org.json.JSONObject

object MultibotSyncMerge {

    fun merge(local: SyncSnapshot, remote: SyncSnapshot): SyncSnapshot = SyncSnapshot(
        hosts = mergeEntities(local.hosts, remote.hosts),
        workspaces = mergeEntities(local.workspaces, remote.workspaces),
        groups = mergeEntities(local.groups, remote.groups),
        sessionMeta = mergeSessionMetaEntities(local.sessionMeta, remote.sessionMeta),
        favorites = mergeEntities(local.favorites, remote.favorites),
        inboxSplits = mergeEntity(local.inboxSplits, remote.inboxSplits),
        sectionCollapse = mergeEntity(local.sectionCollapse, remote.sectionCollapse),
        unreadBoundaries = mergeEntities(local.unreadBoundaries, remote.unreadBoundaries),
        waitingSessions = mergeEntities(local.waitingSessions, remote.waitingSessions),
        inboxExcluded = mergeEntities(local.inboxExcluded, remote.inboxExcluded),
        faviconHashes = mergeHashes(local.faviconHashes, remote.faviconHashes),
        extra = mergeExtras(local.extra, remote.extra),
    )

    fun mergeEntities(local: Map<String, SyncEntity>, remote: Map<String, SyncEntity>): Map<String, SyncEntity> {
        val out = LinkedHashMap<String, SyncEntity>()
        (local.keys + remote.keys).forEach { id ->
            mergeEntity(local[id], remote[id])?.let { out[it.id] = it }
        }
        return out
    }

    fun mergeSessionMetaEntities(local: Map<String, SyncEntity>, remote: Map<String, SyncEntity>): Map<String, SyncEntity> {
        val out = LinkedHashMap<String, SyncEntity>()
        (local.keys + remote.keys).forEach { id ->
            mergeSessionMetaEntity(local[id], remote[id])?.let { out[it.id] = it }
        }
        return out
    }

    private fun mergeSessionMetaEntity(local: SyncEntity?, remote: SyncEntity?): SyncEntity? {
        val winner = mergeEntity(local, remote) ?: return null
        if (winner.deleted) return winner
        val localObj = local?.liveObject() ?: return winner
        val remoteObj = remote?.liveObject() ?: return winner
        val winnerObj = winner.liveObject() ?: return winner
        val merged = copyJson(winnerObj)
        listOfNotNull(safeClock(localObj.opt("last_input_ms")), safeClock(remoteObj.opt("last_input_ms")))
            .maxOrNull()?.let { merged.put("last_input_ms", it) }
        val lastUsed = maxOf(safeClock(localObj.opt("last_used_ms")) ?: 0L, safeClock(remoteObj.opt("last_used_ms")) ?: 0L)
        if (lastUsed > 0L || merged.has("last_used_ms")) merged.put("last_used_ms", lastUsed)
        val visits = mergeFrequentVisits(frequentVisitsMs(localObj), frequentVisitsMs(remoteObj))
        if (visits.isNotEmpty()) merged.put("frequent_visits_ms", JSONArray(visits))
        return winner.copy(value = merged)
    }

    fun mergeEntity(local: SyncEntity?, remote: SyncEntity?): SyncEntity? = when {
        local == null -> remote
        remote == null -> local
        local.effectiveClock > remote.effectiveClock -> local
        remote.effectiveClock > local.effectiveClock -> remote
        local.deleted != remote.deleted -> if (local.deleted) local else remote
        winnerBytes(local, remote) >= 0 -> local
        else -> remote
    }

    fun mergeHashes(local: Map<String, String>, remote: Map<String, String>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        (local.keys + remote.keys).sorted().forEach { name ->
            val left = local[name]
            val right = remote[name]
            out[name] = when {
                left == null -> right!!
                right == null -> left
                left >= right -> left
                else -> right
            }
        }
        return out
    }

    private fun mergeExtras(local: JSONObject, remote: JSONObject): JSONObject {
        val out = copyJson(remote)
        local.keys().forEach { key -> out.put(key, copyAny(local.get(key))) }
        return out
    }

    fun differs(local: SyncSnapshot, remote: SyncSnapshot): Boolean = !merge(local, remote).sameContent(remote)

    internal fun winnerBytes(left: SyncEntity, right: SyncEntity): Int {
        val a = left.json().toString().toByteArray(Charsets.UTF_8)
        val b = right.json().toString().toByteArray(Charsets.UTF_8)
        val limit = minOf(a.size, b.size)
        for (index in 0 until limit) {
            val diff = (a[index].toInt() and 0xFF) - (b[index].toInt() and 0xFF)
            if (diff != 0) return diff
        }
        return a.size - b.size
    }
}
