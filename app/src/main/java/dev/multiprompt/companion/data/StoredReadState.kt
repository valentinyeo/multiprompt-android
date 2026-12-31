package dev.multiprompt.companion.data

data class StoredWaiting(
    val archivedAtMs: Long,
    val lastActivitySeconds: Long,
    val lastAssistantId: String?,
    val snoozed: Boolean = false,
)

data class StoredReadState(
    val readAtSeconds: Long = 0L,
    val manualUnread: Boolean = false,
    val waiting: StoredWaiting? = null,
    val waitingLeftAtMs: Long? = null,
    val readAtMs: Long = readAtSeconds * 1000L,
    val lastReadAssistantId: String? = null,
    val seededOnly: Boolean = false,
)

data class ReadStatePlan(
    val readAtSeconds: Long? = null,
    val manualUnread: Boolean? = null,
    val archive: StoredWaiting? = null,
    val restore: Boolean = false,
    val readAtMs: Long = (readAtSeconds ?: 0L) * 1000L,
    val lastReadAssistantId: String? = null,
) {
    val empty: Boolean get() = this == NONE

    companion object {
        val NONE = ReadStatePlan()
    }
}
