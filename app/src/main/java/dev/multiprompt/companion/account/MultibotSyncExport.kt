package dev.multiprompt.companion.account

import org.json.JSONArray
import org.json.JSONObject

private const val SPLIT_ORDER = "split_order"

object MultibotSyncExport {

    fun snapshot(previous: SyncSnapshot, local: SyncLocalState, now: Long): SyncSnapshot {
        val hosts = LinkedHashMap(previous.hosts)
        local.hosts.forEach { host ->
            val prior = previous.hosts[host.label]
            val autoDeploy = host.autoDeploy ?: priorAutoDeploy(prior)
            val entity = entity(
                id = host.label,
                previous = prior,
                defaults = host.json(),
                now = now,
            ) { value ->
                value.put("label", host.label).put("hostname", host.hostname).put("user", host.user)
                    .put("port", host.port).put("auto_deploy", autoDeploy)
            }
            hosts[entity.id] = entity
        }

        val workspaceIds = LinkedHashMap<String, String>()
        val workspaces = LinkedHashMap(previous.workspaces)
        local.workspaces.forEach { workspace ->
            val known = previous.workspaces.values.firstOrNull {
                !it.deleted && (it.liveObject()?.opt("name") as? String) == workspace.name
            }
            val id = known?.id ?: workspace.name
            workspaceIds[workspace.name] = id
            val entity = entity(id, previous.workspaces[id], JSONObject().put("id", id).put("name", workspace.name), now) { value ->
                value.put("name", workspace.name).put("position", workspace.position)
                when (workspace.archived) {
                    null -> Unit
                    true -> value.put("archived", true)
                    false -> {
                        value.put("archived", false).put("snoozed", false)
                        if (value.has("snoozed_until_ms")) value.remove("snoozed_until_ms")
                    }
                }
            }
            workspaces[entity.id] = entity
        }

        val groups = LinkedHashMap(previous.groups)
        local.groups.forEach { group ->
            val workspaceId = workspaceIds[group.workspaceName] ?: group.workspaceName
            val known = previous.groups.values.firstOrNull {
                !it.deleted && (it.liveObject()?.opt("name") as? String) == group.name
            }
            val id = known?.id ?: "$workspaceId::${group.name}"
            val defaults = JSONObject().put("id", id).put("name", group.name).put("workspace_id", workspaceId)
            val entity = entity(id, previous.groups[id], defaults, now) { value -> value.put("name", group.name) }
            groups[entity.id] = entity
        }

        val baselined = previous != SyncSnapshot.EMPTY
        val placements = SyncPlacements(workspaces, groups)
        val priorPlacements = SyncPlacements(previous.workspaces, previous.groups)
        val sessionMeta = LinkedHashMap(previous.sessionMeta)
        local.sessions.forEach { session ->
            val defaults = JSONObject()
            val activityOwned = session.lastInputMs != null || session.visits.isNotEmpty()
            val timingsOwned = session.layoutOwned || activityOwned
            val prior = previous.sessionMeta[session.key]
            val entity = entity(session.key, prior, defaults, now) { value ->
                place(value, session, workspaceIds, groups, placements)
                if (session.layoutOwned && session.pinned) value.put("pinned", true)
                if (session.layoutOwned || session.mutedExplicit) value.put("muted", session.muted)
                if (session.layoutOwned) {
                    value.put("last_used_ms", session.lastUsedMs)
                    session.face?.let { value.put("face", it) } ?: value.remove("face")
                }
                if (timingsOwned) {
                    session.lastInputMs?.let { value.put("last_input_ms", it) } ?: value.remove("last_input_ms")
                    if (session.visits.isEmpty()) value.remove("frequent_visits_ms")
                    else value.put("frequent_visits_ms", JSONArray(session.visits))
                }
                if (session.lifecycleOwned) {
                    value.put("hibernated_indefinitely", session.hibernatedIndefinitely)
                    session.hibernatedRemindAtMs?.let { value.put("remind_at_ms", it) } ?: value.remove("remind_at_ms")
                    value.put("hibernate_wake_on_reply", session.hibernateWakeOnReply)
                    session.reminderNote?.takeIf { it.isNotBlank() }?.let { value.put("reminder_note", it) }
                        ?: value.remove("reminder_note")
                    session.dissolvedAtMs?.let { value.put("dissolved_at_ms", it) } ?: value.remove("dissolved_at_ms")
                    session.wokeAtMs?.let { value.put("woke_at_ms", it) } ?: value.remove("woke_at_ms")
                }
                stampMove(value, prior, now, baselined, placements.of(value) != priorPlacements.of(prior?.liveObject()))
            }
            sessionMeta[entity.id] = entity
        }

        val favorites = LinkedHashMap(previous.favorites)
        (local.favorites + local.removedFavorites).sorted().forEach { key ->
            val before = previous.favorites[key]
            favorites[key] = when {
                key in local.removedFavorites -> before?.takeIf { it.deleted } ?: tombstone(key, before, now)
                before != null && !before.deleted && before.value == true -> before
                else -> SyncEntity(key, clock(before, now), null, true, before?.extra ?: JSONObject())
            }
        }

        val inboxExcluded = LinkedHashMap(previous.inboxExcluded)
        (local.inboxExcluded + local.removedInboxExcluded).sorted().forEach { key ->
            val before = previous.inboxExcluded[key]
            inboxExcluded[key] = when {
                key in local.removedInboxExcluded -> before?.takeIf { it.deleted } ?: tombstone(key, before, now)
                before != null && !before.deleted && before.value == true -> before
                else -> SyncEntity(key, clock(before, now), null, true, before?.extra ?: JSONObject())
            }
        }

        val inbox = local.inbox?.let { value ->
            val previousEntity = previous.inboxSplits
            if (previousEntity != null && SyncInboxValue.read(previousEntity) == value) return@let previousEntity
            entity(SyncInboxValue.ID, previousEntity, value.json(), now) { target ->
                value.writeTo(target)
                target.optJSONArray(SPLIT_ORDER)?.let { order ->
                    val ids = (0 until order.length()).map(order::getString)
                    target.put(SPLIT_ORDER, JSONArray(splitOrderWithProactive(ids)))
                }
            }
        } ?: previous.inboxSplits

        val sectionCollapse = local.sectionCollapse
            ?.takeIf { previous.sectionCollapse?.deleted == false || it.pinned || it.recents }
            ?.let { value ->
                entity(SyncSectionCollapse.ID, previous.sectionCollapse, sectionDefaults(), now) { target ->
                    target.put("pinned", value.pinned).put("recents", value.recents)
                }
            } ?: previous.sectionCollapse

        val unreadBoundaries = LinkedHashMap(previous.unreadBoundaries)
        val waitingSessions = LinkedHashMap(previous.waitingSessions)
        local.reads.forEach { read ->
            boundary(read, previous.unreadBoundaries[read.key], now)?.let { unreadBoundaries[read.key] = it }
            waiting(read, previous.waitingSessions[read.key], now)?.let { waitingSessions[read.key] = it }
        }

        return SyncSnapshot(
            hosts = hosts,
            workspaces = workspaces,
            groups = groups,
            sessionMeta = sessionMeta,
            favorites = favorites,
            inboxSplits = inbox,
            sectionCollapse = sectionCollapse,
            unreadBoundaries = unreadBoundaries,
            waitingSessions = waitingSessions,
            inboxExcluded = inboxExcluded,
            faviconHashes = previous.faviconHashes,
            extra = previous.extra,
        )
    }

    private fun place(
        value: JSONObject,
        session: SyncLocalSession,
        workspaceIds: Map<String, String>,
        groups: Map<String, SyncEntity>,
        placements: SyncPlacements,
    ) {
        session.workspaceName?.let { workspaceIds[it] }?.let { target ->
            val priorWorkspaceId = value.opt(WORKSPACE_ID) as? String
            val groupId = value.opt(GROUP_ID) as? String
            val stale = when {
                groupId == null -> false
                placements.knowsGroup(groupId) -> placements.groupWorkspaceId(groupId) != target
                else -> priorWorkspaceId != null && priorWorkspaceId != target
            }
            value.put(WORKSPACE_ID, target)
            if (stale) value.remove(GROUP_ID)
        }
        session.groupName?.let { name ->
            val workspaceId = value.opt(WORKSPACE_ID) as? String
            groups.values.firstOrNull { group ->
                val live = group.liveObject()
                live != null && live.opt("name") == name &&
                    (workspaceId == null || live.opt(WORKSPACE_ID) == workspaceId)
            }?.let { value.put(GROUP_ID, it.id) }
        }
    }

    private fun stampMove(value: JSONObject, prior: SyncEntity?, now: Long, baselined: Boolean, moved: Boolean) {
        val before = prior?.liveObject()
        if (before == null) {
            val placed = value.has(WORKSPACE_ID) || value.has(GROUP_ID)
            value.put(WORKSPACE_UPDATED_AT_MS, if (!placed) 0L else if (baselined) now else 1L)
            return
        }
        val clock = moveClock(prior, before)
        if (moved) {
            value.put(WORKSPACE_UPDATED_AT_MS, maxOf(now, clock + 1))
            if (value.has(WORKSPACE_SOURCE)) value.put(WORKSPACE_SOURCE, MANUAL_SOURCE)
        } else if (!value.has(WORKSPACE_UPDATED_AT_MS) && value.toString() != before.toString()) {
            value.put(WORKSPACE_UPDATED_AT_MS, clock)
        }
    }

    private fun priorAutoDeploy(previous: SyncEntity?): Boolean =
        previous?.liveObject()?.opt("auto_deploy") as? Boolean ?: true

    private fun boundary(read: SyncLocalRead, previous: SyncEntity?, now: Long): SyncEntity? {
        if (read.stored.seededOnly) return null
        val seconds = read.stored.readAtSeconds.coerceAtLeast(0L)
        val readMs = maxOf(read.stored.readAtMs, seconds * 1000L)
        val manual = read.stored.manualUnread
        if (previous == null && seconds == 0L && readMs == 0L && !manual) return null
        val defaults = JSONObject().put("last_read_assistant_id", JSONObject.NULL).put("last_read_ms", 0L)
            .put("manual_unread", JSONObject.NULL)
        val fresh = previous == null || previous.deleted
        val clock = if (fresh && !manual) readMs else now
        return entity(read.key, previous, defaults, clock) { value ->
            val previousMs = safeClock(value.opt("last_read_ms")) ?: 0L
            val forward = readMs > previousMs
            val wasManual = value.opt("manual_unread") == true
            if (forward) {
                value.put("last_read_ms", readMs)
                (read.readAssistantId ?: read.stored.lastReadAssistantId)?.let { value.put("last_read_assistant_id", it) }
            }
            if (manual && !wasManual) value.put("manual_unread", true)
            if (!manual && wasManual && readMs >= previousMs) value.put("manual_unread", false)
        }
    }

    private fun waiting(read: SyncLocalRead, previous: SyncEntity?, now: Long): SyncEntity? {
        val local = read.stored.waiting
        return when {
            local == null -> previous?.takeIf { leftWaiting(read, it) }?.let { tombstone(read.key, it, now) }
            local.snoozed -> null
            else -> {
                val fresh = JSONObject().put("archived_at_ms", local.archivedAtMs)
                    .put("last_activity_ms", local.lastActivitySeconds.coerceAtLeast(0L) * 1000)
                    .put("last_assistant_id", local.lastAssistantId ?: JSONObject.NULL)
                    .put("was_unread", false)
                    .put("quiet_at_archive", false)
                    .put("approval_at_archive", read.waitingForPermission)
                val clock = if (previous == null || previous.deleted) local.archivedAtMs else now
                entity(read.key, previous, fresh, clock) { value ->
                    if (safeClock(value.opt("archived_at_ms")) != local.archivedAtMs) {
                        fresh.keys().forEach { key -> value.put(key, fresh.get(key)) }
                    } else {
                        value.put("approval_at_archive", read.waitingForPermission || value.opt("approval_at_archive") == true)
                    }
                }
            }
        }
    }

    private fun leftWaiting(read: SyncLocalRead, previous: SyncEntity): Boolean {
        val archivedAtMs = safeClock(previous.liveObject()?.opt("archived_at_ms")) ?: return false
        val leftAtMs = read.stored.waitingLeftAtMs ?: return false
        return leftAtMs >= archivedAtMs
    }

    private fun sectionDefaults(): JSONObject =
        JSONObject().put("pinned", false).put("recents", false).put("rooms", false)

    private fun entity(
        id: String,
        previous: SyncEntity?,
        defaults: JSONObject,
        now: Long,
        owned: (JSONObject) -> Unit,
    ): SyncEntity {
        val value = previous?.liveObject()?.let(::copyJson) ?: JSONObject()
        defaults.keys().forEach { key -> if (!value.has(key)) value.put(key, copyAny(defaults.get(key))) }
        owned(value)
        if (previous != null && !previous.deleted && previous.liveObject()?.toString() == value.toString()) return previous
        return SyncEntity(id, clock(previous, now), null, value, previous?.extra ?: JSONObject())
    }

    private fun tombstone(id: String, previous: SyncEntity?, now: Long): SyncEntity =
        SyncEntity(id, clock(previous, now), clock(previous, now), null, previous?.extra ?: JSONObject())

    private fun clock(previous: SyncEntity?, now: Long): Long =
        maxOf(now, (previous?.effectiveClock ?: -1L) + 1)
}
