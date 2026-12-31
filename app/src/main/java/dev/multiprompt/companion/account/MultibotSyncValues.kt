package dev.multiprompt.companion.account

import dev.multiprompt.companion.data.StoredReadState
import dev.multiprompt.companion.ui.SessionGroups
import org.json.JSONArray
import org.json.JSONObject

data class SyncHostValue(
    val label: String,
    val hostname: String,
    val user: String,
    val port: Int,
    val autoDeploy: Boolean? = null,
) {
    fun json(): JSONObject = JSONObject().put("label", label).put("hostname", hostname).put("user", user)
        .put("port", port).apply { autoDeploy?.let { put("auto_deploy", it) } }

    companion object {
        fun read(entity: SyncEntity): SyncHostValue? {
            val value = entity.liveObject() ?: return null
            val label = value.opt("label") as? String ?: return null
            val hostname = value.opt("hostname") as? String ?: return null
            val user = value.opt("user") as? String ?: return null
            val port = safeClock(value.opt("port")) ?: return null
            if (label.isEmpty() || label.length > 128 || hostname.isEmpty() || hostname.length > 253) return null
            if (user.isEmpty() || user.length > 64 || port > 65_535) return null
            val deploy = value.opt("auto_deploy")
            return SyncHostValue(label, hostname, user, port.toInt(), deploy is Boolean && deploy)
        }
    }
}

data class SyncFolder(val host: String?, val path: String)

data class SyncWorkspaceValue(
    val id: String,
    val name: String,
    val favicon: String?,
    val color: String?,
    val position: Long,
    val archived: Boolean,
    val snoozed: Boolean,
    val folders: List<SyncFolder>,
    val lastActiveSession: String?,
    val snoozedUntilMs: Long? = null,
) {
    fun isHiddenAt(nowMs: Long): Boolean = archived || (snoozed && (snoozedUntilMs == null || snoozedUntilMs > nowMs))

    companion object {
        fun read(entity: SyncEntity): SyncWorkspaceValue? {
            val value = entity.liveObject() ?: return null
            val name = value.opt("name") as? String ?: return null
            if (name.isEmpty() || name.length > 128) return null
            val folders = value.opt("folders") as? JSONArray
            val parsedFolders = if (folders == null) emptyList() else (0 until folders.length()).mapNotNull { index ->
                val folder = folders.opt(index) as? JSONObject ?: return@mapNotNull null
                val path = folder.opt("path") as? String ?: return@mapNotNull null
                SyncFolder(folder.opt("host") as? String, path)
            }
            val favicon = value.opt("favicon") as? String
            return SyncWorkspaceValue(
                id = entity.id,
                name = name,
                favicon = favicon?.takeIf(::isSafeBasename),
                color = value.opt("color") as? String,
                position = safeClock(value.opt("position")) ?: 0L,
                archived = value.opt("archived") == true,
                snoozed = value.opt("snoozed") == true,
                folders = parsedFolders,
                lastActiveSession = value.opt("last_active_session") as? String,
                snoozedUntilMs = safeClock(value.opt("snoozed_until_ms")),
            )
        }
    }
}

data class SyncGroupValue(
    val id: String,
    val name: String,
    val workspaceId: String,
    val color: String?,
    val collapsed: Boolean,
    val position: Long,
) {
    companion object {
        fun read(entity: SyncEntity): SyncGroupValue? {
            val value = entity.liveObject() ?: return null
            val name = value.opt("name") as? String ?: return null
            val workspaceId = value.opt("workspace_id") as? String ?: return null
            if (name.isEmpty() || name.length > 64 || workspaceId.isEmpty()) return null
            return SyncGroupValue(
                id = entity.id,
                name = name,
                workspaceId = workspaceId,
                color = value.opt("color") as? String,
                collapsed = value.opt("collapsed") == true,
                position = safeClock(value.opt("position")) ?: 0L,
            )
        }
    }
}

data class SyncSessionValue(
    val id: String,
    val workspaceId: String?,
    val groupId: String?,
    val starredGroupId: String?,
    val pinned: Boolean,
    val starredPinned: Boolean,
    val muted: Boolean,
    val face: Int?,
    val color: String?,
    val favicon: String?,
    val lastUsedMs: Long,
    val lastInputMs: Long?,
    val visits: List<Long>,
    val hibernatedIndefinitely: Boolean = false,
    val remindAtMs: Long? = null,
    val hibernateWakeOnReply: Boolean = false,
    val reminderNote: String? = null,
    val wokeAtMs: Long? = null,
    val dissolvedAtMs: Long? = null,
    val workspaceUpdatedAtMs: Long? = null,
) {
    fun isHibernatedAt(nowMs: Long): Boolean = hibernatedIndefinitely || (remindAtMs != null && remindAtMs > nowMs)

    fun lifecycle(): SyncSessionLifecycle = SyncSessionLifecycle(
        hibernatedIndefinitely = hibernatedIndefinitely,
        remindAtMs = remindAtMs,
        hibernateWakeOnReply = hibernateWakeOnReply,
        reminderNote = reminderNote,
        wokeAtMs = wokeAtMs,
        dissolvedAtMs = dissolvedAtMs,
    )

    companion object {
        fun read(entity: SyncEntity): SyncSessionValue? {
            val value = entity.liveObject() ?: return null
            val face = safeClock(value.opt("face"))?.toInt()
            if (face != null && face > 255) return null
            return SyncSessionValue(
                id = entity.id,
                workspaceId = value.opt("workspace_id") as? String,
                groupId = value.opt("group_id") as? String,
                starredGroupId = value.opt("starred_group_id") as? String,
                pinned = value.opt("pinned") == true,
                starredPinned = value.opt("starred_pinned") == true,
                muted = value.opt("muted") == true,
                face = face,
                color = value.opt("color") as? String,
                favicon = (value.opt("favicon") as? String)?.takeIf(::isSafeBasename),
                lastUsedMs = safeClock(value.opt("last_used_ms")) ?: 0L,
                lastInputMs = safeClock(value.opt("last_input_ms")),
                visits = frequentVisitsMs(value),
                hibernatedIndefinitely = value.opt("hibernated_indefinitely") == true,
                remindAtMs = safeClock(value.opt("remind_at_ms")),
                hibernateWakeOnReply = value.opt("hibernate_wake_on_reply") == true,
                reminderNote = (value.opt("reminder_note") as? String)?.takeIf { it.isNotBlank() },
                wokeAtMs = safeClock(value.opt("woke_at_ms")),
                dissolvedAtMs = safeClock(value.opt("dissolved_at_ms")),
                workspaceUpdatedAtMs = safeClock(value.opt(WORKSPACE_UPDATED_AT_MS)),
            )
        }
    }
}

data class SyncSessionLifecycle(
    val hibernatedIndefinitely: Boolean = false,
    val remindAtMs: Long? = null,
    val hibernateWakeOnReply: Boolean = false,
    val reminderNote: String? = null,
    val wokeAtMs: Long? = null,
    val dissolvedAtMs: Long? = null,
) {
    fun isHibernating(): Boolean = hibernatedIndefinitely || remindAtMs != null

    val dissolved: Boolean get() = dissolvedAtMs != null

    companion object {
        val NONE = SyncSessionLifecycle()
    }
}

data class SyncInboxValue(
    val frequent: Boolean,
    val favorites: Boolean,
    val all: Boolean,
    val frequentFirst: Boolean,
    val proactive: Boolean = true,
) {
    fun json(): JSONObject = JSONObject().also { writeTo(it) }

    fun writeTo(target: JSONObject) {
        target.put("frequent", frequent).put("favorites", favorites)
            .put("all", all).put("frequent_first", frequentFirst)
        if (proactive) target.remove(PROACTIVE_SPLIT_SETTING) else target.put(PROACTIVE_SPLIT_SETTING, false)
    }

    fun with(setting: String, enabled: Boolean): SyncInboxValue = when (setting) {
        "frequent" -> copy(frequent = enabled)
        "favorites" -> copy(favorites = enabled)
        "all" -> copy(all = enabled)
        "frequent_first" -> copy(frequentFirst = enabled)
        PROACTIVE_SPLIT_SETTING -> copy(proactive = enabled)
        else -> throw IllegalArgumentException("Unknown split setting: $setting")
    }

    companion object {
        const val ID = "inbox_splits"

        fun read(entity: SyncEntity?): SyncInboxValue? {
            val value = entity?.liveObject() ?: return null
            return SyncInboxValue(
                frequent = value.opt("frequent") != false,
                favorites = value.opt("favorites") != false,
                all = value.opt("all") != false,
                frequentFirst = value.opt("frequent_first") != false,
                proactive = value.opt(PROACTIVE_SPLIT_SETTING) != false,
            )
        }
    }
}

data class SyncSectionCollapse(val pinned: Boolean, val recents: Boolean) {
    fun applyTo(keys: Set<String>): Set<String> =
        keys - setOf(SessionGroups.PINNED_KEY, SessionGroups.RECENTS_KEY) +
            listOfNotNull(SessionGroups.PINNED_KEY.takeIf { pinned }, SessionGroups.RECENTS_KEY.takeIf { recents })

    companion object {
        const val ID = "section_collapse"

        fun of(keys: Set<String>): SyncSectionCollapse =
            SyncSectionCollapse(SessionGroups.PINNED_KEY in keys, SessionGroups.RECENTS_KEY in keys)

        fun read(entity: SyncEntity?): SyncSectionCollapse? {
            if (entity == null) return null
            if (entity.deleted) return SyncSectionCollapse(pinned = false, recents = false)
            val value = entity.liveObject() ?: return null
            return SyncSectionCollapse(value.opt("pinned") == true, value.opt("recents") == true)
        }
    }
}

data class SyncLocalRead(
    val key: String,
    val stored: StoredReadState,
    val readAssistantId: String?,
    val waitingForPermission: Boolean = false,
)

data class SyncLocalWorkspace(val name: String, val position: Long, val archived: Boolean? = null)

data class SyncLocalGroup(val name: String, val workspaceName: String)

data class SyncLocalSession(
    val key: String,
    val workspaceName: String?,
    val groupName: String?,
    val pinned: Boolean,
    val muted: Boolean,
    val face: Int?,
    val lastUsedMs: Long,
    val lastInputMs: Long?,
    val visits: List<Long>,
    val layoutOwned: Boolean = true,
    val hibernatedIndefinitely: Boolean = false,
    val hibernatedRemindAtMs: Long? = null,
    val reminderNote: String? = null,
    val hibernateWakeOnReply: Boolean = false,
    val wokeAtMs: Long? = null,
    val dissolvedAtMs: Long? = null,
    val lifecycleOwned: Boolean = false,
    val waitingForPermission: Boolean = false,
    val mutedExplicit: Boolean = layoutOwned,
)

data class SyncLocalState(
    val hosts: List<SyncHostValue> = emptyList(),
    val workspaces: List<SyncLocalWorkspace> = emptyList(),
    val groups: List<SyncLocalGroup> = emptyList(),
    val sessions: List<SyncLocalSession> = emptyList(),
    val favorites: Set<String> = emptySet(),
    val unfavorited: Set<String> = emptySet(),
    val removedFavorites: Set<String> = emptySet(),
    val inboxExcluded: Set<String> = emptySet(),
    val inboxIncluded: Set<String> = emptySet(),
    val removedInboxExcluded: Set<String> = emptySet(),
    val inbox: SyncInboxValue? = null,
    val sectionCollapse: SyncSectionCollapse? = null,
    val reads: List<SyncLocalRead> = emptyList(),
)
