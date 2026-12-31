package dev.multiprompt.companion.ui

import dev.multiprompt.companion.SessionBucket
import dev.multiprompt.companion.data.SessionReadStore
import dev.multiprompt.companion.model.TmuxSession
import dev.multiprompt.companion.room.RoomEntry
import java.util.Locale

internal sealed interface InboxRow {
    data class Session(val session: TmuxSession) : InboxRow

    data class Room(val entry: RoomEntry, val summary: RoomSummary) : InboxRow
}

internal fun inboxRowKey(row: InboxRow): String = when (row) {
    is InboxRow.Session -> SessionReadStore.key(row.session.hostId, row.session.name)
    is InboxRow.Room -> "room:${row.entry.hostId}:${row.entry.id}"
}

internal object InboxTimeline {
    fun sessionActivityMs(session: TmuxSession): Long = maxOf(
        session.lastActivityEpochSeconds * 1000L,
        session.outputActivityEpochSeconds * 1000L,
        session.multibotUpdatedAtMs,
        session.multibotLastAssistantMs ?: 0L,
    )

    fun showsRooms(bucket: SessionBucket, selectedWorkspaceId: String?, unreadOnly: Boolean, searching: Boolean): Boolean =
        bucket == SessionBucket.OPEN && !unreadOnly && (searching || selectedWorkspaceId == null)

    fun matchesQuery(entry: RoomEntry, query: String): Boolean {
        val needle = query.trim().lowercase(Locale.ROOT)
        if (needle.isEmpty()) return true
        val haystack = listOfNotNull(entry.name, entry.lastPreview) + entry.members.flatMap { listOf(it.displayName, it.alias) }
        return haystack.any { it.lowercase(Locale.ROOT).contains(needle) }
    }

    fun visibleRooms(
        rooms: List<RoomEntry>,
        bucket: SessionBucket,
        selectedWorkspaceId: String?,
        unreadOnly: Boolean,
        searching: Boolean,
        query: String,
    ): List<RoomEntry> {
        if (rooms.isEmpty() || !showsRooms(bucket, selectedWorkspaceId, unreadOnly, searching)) return emptyList()
        return if (searching) rooms.filter { matchesQuery(it, query) } else rooms
    }

    @Suppress("UNUSED_PARAMETER")
    fun interleaveRooms(sessions: List<TmuxSession>, rooms: List<RoomEntry>, reversed: Boolean): List<InboxRow> =
        interleave(sessions.map(InboxRow::Session), rooms.map { InboxRow.Room(it, roomSummary(it)) })

    fun interleaveGroups(
        groups: List<SessionGroup<TmuxSession>>,
        rooms: List<RoomEntry>,
        reversed: Boolean,
    ): List<SessionGroup<InboxRow>> {
        val sessionRows: List<SessionGroup<InboxRow>> = groups.map { group ->
            SessionGroup<InboxRow>(group.name, group.items.map(InboxRow::Session), group.pinned, group.smart)
        }
        if (rooms.isEmpty()) return sessionRows
        val roomRows = rooms.map { InboxRow.Room(it, roomSummary(it)) }
        if (sessionRows.any { it.smart != null }) return withRoomsInActive(sessionRows, roomRows, reversed)
        val home = sessionRows.indexOfFirst { it.name == null && !it.pinned }
            .takeIf { it >= 0 }
            ?: sessionRows.indexOfFirst { !it.pinned }
        if (home < 0) {
            val roomGroup = listOf(SessionGroup<InboxRow>(null, interleave(emptyList(), roomRows)))
            return if (reversed) roomGroup + sessionRows else sessionRows + roomGroup
        }
        return sessionRows.mapIndexed { index, group ->
            if (index != home) group else {
                val sessions = group.items.map { it as InboxRow.Session }
                SessionGroup<InboxRow>(group.name, interleave(sessions, roomRows), group.pinned)
            }
        }
    }

    private fun withRoomsInActive(
        groups: List<SessionGroup<InboxRow>>,
        rooms: List<InboxRow.Room>,
        reversed: Boolean,
    ): List<SessionGroup<InboxRow>> {
        val sessions = groups.firstOrNull { it.smart == SmartSection.ACTIVE }?.items.orEmpty().filterIsInstance<InboxRow.Session>()
        val active = SessionGroup<InboxRow>(SmartSection.ACTIVE.label, interleave(sessions, rooms), smart = SmartSection.ACTIVE)
        val ordered = (groups.filterNot { it.smart == SmartSection.ACTIVE } + active).sortedBy { if (it.pinned) -1 else it.smart?.ordinal ?: Int.MAX_VALUE }
        return if (reversed) ordered.asReversed() else ordered
    }

    private fun interleave(sessions: List<InboxRow.Session>, rooms: List<InboxRow.Room>): List<InboxRow> {
        if (rooms.isEmpty()) return sessions
        val orderedRooms = rooms.sortedByDescending { it.entry.updatedAtMs }
        val out = ArrayList<InboxRow>(sessions.size + orderedRooms.size)
        var roomIndex = 0
        sessions.forEach { session ->
            val sessionMs = sessionActivityMs(session.session)
            while (roomIndex < orderedRooms.size && orderedRooms[roomIndex].entry.updatedAtMs >= sessionMs) {
                out += orderedRooms[roomIndex++]
            }
            out += session
        }
        while (roomIndex < orderedRooms.size) out += orderedRooms[roomIndex++]
        return out
    }
}
