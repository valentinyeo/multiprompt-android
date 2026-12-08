package dev.multiprompt.companion.ui

import dev.multiprompt.companion.SessionBucket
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

    fun interleaveRooms(sessions: List<TmuxSession>, rooms: List<RoomEntry>, reversed: Boolean): List<InboxRow> =
        interleave(sessions.map(InboxRow::Session), rooms.map { InboxRow.Room(it, roomSummary(it)) }, reversed)

    fun interleaveGroups(
        groups: List<SessionGroup<TmuxSession>>,
        rooms: List<RoomEntry>,
        reversed: Boolean,
    ): List<SessionGroup<InboxRow>> {
        val sessionRows = groups.map { group -> SessionGroup(group.name, group.items.map(InboxRow::Session), group.pinned) }
        if (rooms.isEmpty()) return sessionRows
        val roomRows = rooms.map { InboxRow.Room(it, roomSummary(it)) }
        val home = sessionRows.indexOfFirst { it.name == null && !it.pinned }
        if (home < 0) return sessionRows + SessionGroup<InboxRow>(null, interleave(emptyList(), roomRows, reversed))
        return sessionRows.mapIndexed { index, group ->
            if (index != home) group else {
                val sessions = group.items.map { it as InboxRow.Session }
                SessionGroup(group.name, interleave(sessions, roomRows, reversed), group.pinned)
            }
        }
    }

    private fun interleave(sessions: List<InboxRow.Session>, rooms: List<InboxRow.Room>, reversed: Boolean): List<InboxRow> {
        val keyed = (sessions + rooms).map { row -> row to epochMs(row) }
        val ordered = if (reversed) keyed.sortedBy { it.second } else keyed.sortedByDescending { it.second }
        return ordered.map { it.first }
    }

    private fun epochMs(row: InboxRow): Long = when (row) {
        is InboxRow.Session -> sessionActivityMs(row.session)
        is InboxRow.Room -> row.entry.updatedAtMs
    }
}
