package dev.multiprompt.companion.room

import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.TmuxSession
import dev.multiprompt.companion.reader.MultibotProtocol
import dev.multiprompt.companion.reader.RoomMessage
import dev.multiprompt.companion.reader.RoomSummary

data class RoomMemberEntry(
    val id: String,
    val alias: String,
    val displayName: String,
    val agent: String,
)

data class RoomEntry(
    val id: String,
    val name: String,
    val updatedAtMs: Long,
    val members: List<RoomMemberEntry>,
    val lastPreview: String? = null,
    val messageCount: Int = 0,
    val hostId: String = "",
)

data class RoomEvent(
    val seq: Long,
    val type: String,
    val text: String,
    val memberId: String?,
    val id: String? = null,
    val parentEventId: String? = null,
    val senderName: String? = null,
)

data class RoomPage(val events: List<RoomEvent>, val nextAfter: Long)

data class RoomCandidate(
    val sessionId: String,
    val name: String,
    val agent: String,
    val color: Int = 0,
    val hostLabel: String = "",
)

data class RoomEditorTarget(
    val hostId: String,
    val hostLabel: String,
    val roomId: String?,
    val name: String,
    val members: List<String>,
    val candidates: List<RoomCandidate>,
) {
    val editing: Boolean get() = roomId != null
}

object RoomMembers {
    fun hostAndId(roomHostLabel: String, memberSessionId: String): Pair<String, String> {
        val colon = memberSessionId.indexOf(':')
        if (colon >= 0) {
            val host = memberSessionId.substring(0, colon)
            val inner = memberSessionId.substring(colon + 1)
            if (host.trim().isNotEmpty() && host.none { it.isISOControl() } && inner.isNotEmpty()) return host to inner
        }
        return roomHostLabel to memberSessionId
    }

    fun memberSessionId(roomHost: HostProfile, sessionHost: HostProfile, rawSessionId: String): String =
        if (sessionHost.id == roomHost.id || sessionHost.label.equals(roomHost.label, ignoreCase = true)) rawSessionId
        else "${sessionHost.label}:$rawSessionId"

    fun candidates(
        roomHost: HostProfile,
        hosts: List<HostProfile>,
        sessions: List<TmuxSession>,
        existingMembers: List<RoomMemberEntry> = emptyList(),
    ): List<RoomCandidate> {
        val hostsById = hosts.associateBy { it.id }
        val live = sessions.filter { session ->
            session.isMultibot && !session.multibotArchived && session.multibotAgent != "shell" &&
                session.hostId in hostsById && session.multibotSessionId.isNotBlank()
        }
        val memberIds = existingMembers.mapTo(mutableSetOf()) { it.id }
        val rows = ArrayList<Triple<RoomCandidate, Long, Boolean>>()
        val liveIds = HashSet<String>()
        live.forEach { session ->
            val sessionHost = hostsById.getValue(session.hostId)
            val wireId = memberSessionId(roomHost, sessionHost, session.multibotSessionId)
            if (liveIds.add(wireId)) {
                rows += Triple(
                    RoomCandidate(sessionId = wireId, name = session.displayName, agent = session.multibotAgent, hostLabel = sessionHost.label),
                    maxOf(session.multibotUpdatedAtMs, session.lastActivityEpochSeconds * 1000L),
                    wireId in memberIds,
                )
            }
        }
        existingMembers.filterNot { it.id in liveIds }.forEach { member ->
            val (memberHost, _) = hostAndId(roomHost.label, member.id)
            rows += Triple(
                RoomCandidate(
                    sessionId = member.id,
                    name = member.displayName.ifBlank { member.alias },
                    agent = member.agent,
                    hostLabel = memberHost,
                ),
                Long.MIN_VALUE,
                true,
            )
        }
        return rows
            .sortedWith(
                compareByDescending<Triple<RoomCandidate, Long, Boolean>> { it.third }
                    .thenByDescending { it.second }
                    .thenBy { it.first.name.lowercase() },
            )
            .mapIndexed { index, (candidate, _, _) -> candidate.copy(color = index) }
    }
}

object RoomMapping {
    const val HUMAN = "human"
    const val REPLY = "agent_reply"

    fun summary(source: RoomSummary, hostId: String = ""): RoomEntry = RoomEntry(
        id = source.id,
        name = source.name,
        updatedAtMs = source.updatedAtMs,
        members = source.members.map { RoomMemberEntry(it.sessionId, it.alias, it.displayName, it.agent) },
        lastPreview = source.lastPreview,
        messageCount = source.messageCount,
        hostId = hostId,
    )

    fun event(source: RoomMessage): RoomEvent = RoomEvent(
        seq = source.seq,
        type = if (source.fromHuman) HUMAN else REPLY,
        text = source.text,
        memberId = source.senderSessionId,
        id = source.id,
        senderName = source.senderName.takeIf { it.isNotBlank() },
    )

    fun merged(existing: List<RoomEvent>, incoming: List<RoomEvent>): List<RoomEvent> =
        (existing + incoming).distinctBy { it.id ?: "seq:${it.seq}" }.sortedBy { it.seq }

    fun apply(rooms: List<RoomEntry>, event: MultibotProtocol.Event, hostId: String): List<RoomEntry>? = when (event) {
        is MultibotProtocol.Event.Rooms ->
            (rooms.filterNot { it.hostId == hostId } + event.rooms.map { summary(it, hostId) })
                .sortedByDescending { it.updatedAtMs }
        is MultibotProtocol.Event.RoomCreated -> rooms.upsert(summary(event.room, hostId))
        is MultibotProtocol.Event.RoomUpdated -> rooms.upsert(summary(event.room, hostId))
        is MultibotProtocol.Event.RoomDeleted -> rooms.filterNot { it.id == event.roomId }
        is MultibotProtocol.Event.RoomMessageAppend -> rooms.map { room ->
            if (room.id != event.roomId) room else room.copy(
                updatedAtMs = maxOf(room.updatedAtMs, event.message.timestampMs),
                messageCount = room.messageCount + 1,
                lastPreview = event.message.text.trim().take(140).ifBlank { room.lastPreview },
            )
        }.sortedByDescending { it.updatedAtMs }
        else -> null
    }

    private fun List<RoomEntry>.upsert(room: RoomEntry): List<RoomEntry> =
        (filterNot { it.id == room.id && it.hostId == room.hostId } + room).sortedByDescending { it.updatedAtMs }
}

object RoomDraft {
    const val NAME_REQUIRED = "Enter a room name"
    const val MEMBERS_REQUIRED = "Pick at least one chat"

    fun nameError(name: String): String? = if (name.isBlank()) NAME_REQUIRED else null

    fun membersError(selected: Collection<String>): String? = if (selected.isEmpty()) MEMBERS_REQUIRED else null

    fun valid(name: String, selected: Collection<String>): Boolean = name.isNotBlank() && selected.isNotEmpty()

    fun renamed(name: String, members: List<String>): String? = name.trim().takeIf { it.isNotEmpty() && members.isNotEmpty() }
}
