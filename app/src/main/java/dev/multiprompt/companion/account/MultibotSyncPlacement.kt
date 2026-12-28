package dev.multiprompt.companion.account

import org.json.JSONArray
import org.json.JSONObject

internal const val WORKSPACE_ID = "workspace_id"
internal const val WORKSPACE_SOURCE = "workspace_source"
internal const val GROUP_ID = "group_id"
internal const val WORKSPACE_UPDATED_AT_MS = "workspace_updated_at_ms"
internal const val MANUAL_SOURCE = "manual"

private const val STARRED_WORKSPACE_ID = "__starred__"

internal data class SyncPlacement(val workspaceId: String?, val groupId: String?)

internal class SyncPlacements(
    private val workspaces: Map<String, SyncEntity>,
    private val groups: Map<String, SyncEntity>,
) {
    fun knowsGroup(groupId: String): Boolean = groupId in groups

    fun groupWorkspaceId(groupId: String): String? = groups[groupId]?.liveObject()?.opt(WORKSPACE_ID) as? String

    fun healedWorkspaceId(workspaceId: String?, groupId: String?): String? {
        if (workspaceId != null && workspaceId != MultibotSyncApply.GENERAL_WORKSPACE_ID) return workspaceId
        return groupId?.let(::groupWorkspaceId)?.takeIf(::isHealTarget) ?: workspaceId
    }

    fun of(value: JSONObject?): SyncPlacement {
        val groupId = value?.opt(GROUP_ID) as? String
        val workspaceId = healedWorkspaceId(value?.opt(WORKSPACE_ID) as? String, groupId)
        return SyncPlacement(workspaceId, groupId?.takeIf { groupWorkspaceId(it) == workspaceId })
    }

    private fun isHealTarget(workspaceId: String): Boolean {
        if (workspaceId.isBlank()) return false
        if (workspaceId == MultibotSyncApply.GENERAL_WORKSPACE_ID || workspaceId == STARRED_WORKSPACE_ID) return false
        val workspace = workspaces[workspaceId] ?: return true
        return !workspace.deleted && workspace.liveObject()?.opt("archived") != true
    }
}

internal fun moveClock(entity: SyncEntity, value: JSONObject): Long =
    safeClock(value.opt(WORKSPACE_UPDATED_AT_MS)) ?: entity.updatedAtMs

internal fun placementText(value: JSONObject): String = JSONArray()
    .put(value.opt(WORKSPACE_ID) as? String ?: JSONObject.NULL)
    .put(value.opt(WORKSPACE_SOURCE) as? String ?: MANUAL_SOURCE)
    .put(value.opt(GROUP_ID) as? String ?: JSONObject.NULL)
    .toString()

internal fun SyncSnapshot.withoutMoveClocks(): SyncSnapshot? {
    if (sessionMeta.values.none { it.liveObject()?.has(WORKSPACE_UPDATED_AT_MS) == true }) return null
    return copy(
        sessionMeta = sessionMeta.mapValues { (_, entity) ->
            val value = entity.liveObject()?.takeIf { it.has(WORKSPACE_UPDATED_AT_MS) } ?: return@mapValues entity
            entity.copy(value = copyJson(value).apply { remove(WORKSPACE_UPDATED_AT_MS) })
        },
    )
}
