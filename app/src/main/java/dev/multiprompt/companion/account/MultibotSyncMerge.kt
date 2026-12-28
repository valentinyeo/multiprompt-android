package dev.multiprompt.companion.account

import org.json.JSONArray
import org.json.JSONObject

object MultibotSyncMerge {

    private val PLACEMENT_FIELDS = listOf(WORKSPACE_ID, WORKSPACE_SOURCE, GROUP_ID)
    private val SEPARATELY_MERGED_FIELDS =
        PLACEMENT_FIELDS + listOf(WORKSPACE_UPDATED_AT_MS, "last_used_ms", "last_input_ms", "frequent_visits_ms")

    fun merge(local: SyncSnapshot, remote: SyncSnapshot): SyncSnapshot {
        val workspaces = mergeEntities(local.workspaces, remote.workspaces)
        val groups = mergeEntities(local.groups, remote.groups)
        val placements = SyncPlacements(workspaces, groups)
        return SyncSnapshot(
            hosts = mergeEntities(local.hosts, remote.hosts),
            workspaces = workspaces,
            groups = groups,
            sessionMeta = mergeSessionMetaEntities(local.sessionMeta, remote.sessionMeta)
                .mapValues { (_, entity) -> healed(entity, placements) },
            favorites = mergeEntities(local.favorites, remote.favorites),
            inboxSplits = mergeEntity(local.inboxSplits, remote.inboxSplits),
            sectionCollapse = mergeEntity(local.sectionCollapse, remote.sectionCollapse),
            unreadBoundaries = mergeEntities(local.unreadBoundaries, remote.unreadBoundaries),
            waitingSessions = mergeEntities(local.waitingSessions, remote.waitingSessions),
            inboxExcluded = mergeEntities(local.inboxExcluded, remote.inboxExcluded),
            faviconHashes = mergeHashes(local.faviconHashes, remote.faviconHashes),
            extra = mergeExtras(local.extra, remote.extra),
        )
    }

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
        if (local == null || remote == null) return mergeEntity(local, remote)
        val localObj = local.liveObject() ?: return mergeEntity(local, remote)
        val remoteObj = remote.liveObject() ?: return mergeEntity(local, remote)
        val winner = if (configOrder(local, localObj, remote, remoteObj) >= 0) local else remote
        val merged = copyJson(if (winner === local) localObj else remoteObj)
        mergePlacement(merged, local, localObj, remote, remoteObj)
        listOfNotNull(safeClock(localObj.opt("last_input_ms")), safeClock(remoteObj.opt("last_input_ms")))
            .maxOrNull()?.let { merged.put("last_input_ms", it) }
        val lastUsed = maxOf(safeClock(localObj.opt("last_used_ms")) ?: 0L, safeClock(remoteObj.opt("last_used_ms")) ?: 0L)
        if (lastUsed > 0L || merged.has("last_used_ms")) merged.put("last_used_ms", lastUsed)
        val visits = mergeFrequentVisits(frequentVisitsMs(localObj), frequentVisitsMs(remoteObj))
        if (visits.isNotEmpty()) merged.put("frequent_visits_ms", JSONArray(visits))
        return winner.copy(value = merged)
    }

    private fun configOrder(local: SyncEntity, localObj: JSONObject, remote: SyncEntity, remoteObj: JSONObject): Int {
        val clocks = local.updatedAtMs.compareTo(remote.updatedAtMs)
        return if (clocks != 0) clocks else winnerBytes(configOnly(local, localObj), configOnly(remote, remoteObj))
    }

    private fun configOnly(entity: SyncEntity, value: JSONObject): SyncEntity =
        entity.copy(value = copyJson(value).apply { SEPARATELY_MERGED_FIELDS.forEach { remove(it) } })

    private fun mergePlacement(
        merged: JSONObject,
        local: SyncEntity,
        localObj: JSONObject,
        remote: SyncEntity,
        remoteObj: JSONObject,
    ) {
        val localClock = moveClock(local, localObj)
        val remoteClock = moveClock(remote, remoteObj)
        val order = localClock.compareTo(remoteClock)
            .let { if (it != 0) it else placementText(localObj).compareTo(placementText(remoteObj)) }
        val placed = if (order >= 0) localObj else remoteObj
        PLACEMENT_FIELDS.forEach { key ->
            if (placed.has(key)) merged.put(key, placed.get(key)) else merged.remove(key)
        }
        if (localObj.has(WORKSPACE_UPDATED_AT_MS) || remoteObj.has(WORKSPACE_UPDATED_AT_MS)) {
            merged.put(WORKSPACE_UPDATED_AT_MS, maxOf(localClock, remoteClock))
        }
    }

    private fun healed(entity: SyncEntity, placements: SyncPlacements): SyncEntity {
        val value = entity.liveObject() ?: return entity
        val workspaceId = value.opt(WORKSPACE_ID) as? String
        val healedId = placements.healedWorkspaceId(workspaceId, value.opt(GROUP_ID) as? String)
        if (healedId == workspaceId) return entity
        return entity.copy(value = copyJson(value).put(WORKSPACE_ID, healedId))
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
