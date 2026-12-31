package dev.multiprompt.companion.account

import dev.multiprompt.companion.data.ReadStatePlan
import dev.multiprompt.companion.data.StoredReadState
import dev.multiprompt.companion.data.StoredWaiting

object MultibotSyncReads {

    fun plan(stored: StoredReadState, boundary: SyncEntity?, waiting: SyncEntity?): ReadStatePlan =
        withWaiting(withBoundary(ReadStatePlan.NONE, stored, boundary), stored, waiting)

    private fun withBoundary(plan: ReadStatePlan, stored: StoredReadState, boundary: SyncEntity?): ReadStatePlan {
        val value = boundary?.liveObject() ?: return plan
        val lastReadMs = safeClock(value.opt("last_read_ms")) ?: 0L
        val seconds = lastReadMs / 1000
        val manual = value.opt("manual_unread") == true
        val assistantId = value.opt("last_read_assistant_id") as? String
        val newAssistant = assistantId != null && assistantId != stored.lastReadAssistantId
        val forward = stored.seededOnly || !manual && (lastReadMs > stored.readAtMs || (lastReadMs >= stored.readAtMs && newAssistant))
        return plan.copy(
            readAtSeconds = seconds.takeIf { forward },
            readAtMs = lastReadMs.takeIf { forward } ?: 0L,
            lastReadAssistantId = assistantId.takeIf { forward },
            manualUnread = when {
                manual && !stored.manualUnread -> true
                !manual && stored.manualUnread && lastReadMs >= stored.readAtMs -> false
                else -> null
            },
        )
    }

    private fun withWaiting(plan: ReadStatePlan, stored: StoredReadState, waiting: SyncEntity?): ReadStatePlan {
        if (waiting == null) return plan
        val current = stored.waiting
        val value = waiting.liveObject()
        if (value == null) {
            val released = waiting.deleted && current != null && !current.snoozed &&
                current.archivedAtMs <= waiting.effectiveClock
            return if (released) plan.copy(restore = true) else plan
        }
        val archivedAtMs = safeClock(value.opt("archived_at_ms")) ?: return plan
        if (current != null && current.archivedAtMs >= archivedAtMs) return plan
        return plan.copy(
            archive = StoredWaiting(
                archivedAtMs = archivedAtMs,
                lastActivitySeconds = (safeClock(value.opt("last_activity_ms")) ?: 0L) / 1000,
                lastAssistantId = value.opt("last_assistant_id") as? String,
            ),
        )
    }
}
