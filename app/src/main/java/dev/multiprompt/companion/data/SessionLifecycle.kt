package dev.multiprompt.companion.data

import org.json.JSONObject

data class SessionLifecycle(
    val hibernatedIndefinitely: Boolean = false,
    val remindAtMs: Long? = null,
    val hibernateWakeOnReply: Boolean = false,
    val reminderNote: String? = null,
    val wokeAtMs: Long? = null,
    val dissolvedAtMs: Long? = null,
) {
    val dissolved: Boolean get() = dissolvedAtMs != null

    fun isHibernating(nowMs: Long): Boolean =
        hibernatedIndefinitely || (remindAtMs != null && remindAtMs > nowMs)

    fun isDue(nowMs: Long): Boolean = remindAtMs != null && remindAtMs <= nowMs && !dissolved

    fun wake(nowMs: Long): SessionLifecycle = SessionLifecycle(
        hibernatedIndefinitely = false,
        remindAtMs = null,
        hibernateWakeOnReply = false,
        reminderNote = null,
        wokeAtMs = nowMs,
        dissolvedAtMs = null,
    )

    fun toJson(): String = JSONObject()
        .put(INDEFINITE, hibernatedIndefinitely)
        .putOpt(REMIND_AT, remindAtMs)
        .put(WAKE_ON_REPLY, hibernateWakeOnReply)
        .putOpt(NOTE, reminderNote)
        .putOpt(WOKE_AT, wokeAtMs)
        .putOpt(DISSOLVED_AT, dissolvedAtMs)
        .toString()

    fun hasNothingLeft(): Boolean =
        !hibernatedIndefinitely && remindAtMs == null && !hibernateWakeOnReply && reminderNote == null &&
            wokeAtMs == null && dissolvedAtMs == null

    companion object {
        private const val INDEFINITE = "hibernated_indefinitely"
        private const val REMIND_AT = "remind_at_ms"
        private const val WAKE_ON_REPLY = "hibernate_wake_on_reply"
        private const val NOTE = "reminder_note"
        private const val WOKE_AT = "woke_at_ms"
        private const val DISSOLVED_AT = "dissolved_at_ms"
        const val MAX_NOTE = 200

        val NONE = SessionLifecycle()

        fun parse(raw: String?): SessionLifecycle? {
            if (raw.isNullOrBlank()) return null
            val json = runCatching { JSONObject(raw) }.getOrNull() ?: return null
            return SessionLifecycle(
                hibernatedIndefinitely = json.optBoolean(INDEFINITE, false),
                remindAtMs = json.optLong(REMIND_AT, 0L).takeIf { it > 0 },
                hibernateWakeOnReply = json.optBoolean(WAKE_ON_REPLY, false),
                reminderNote = json.optString(NOTE).takeIf { it.isNotBlank() },
                wokeAtMs = json.optLong(WOKE_AT, 0L).takeIf { it > 0 },
                dissolvedAtMs = json.optLong(DISSOLVED_AT, 0L).takeIf { it > 0 },
            )
        }

        fun cleanNote(note: String?): String? =
            note?.trim()?.take(MAX_NOTE)?.takeIf { it.isNotBlank() }
    }
}
