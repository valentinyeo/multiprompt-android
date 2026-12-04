package dev.multiprompt.companion.room

import org.json.JSONArray
import org.json.JSONObject

data class LegacyRoom(val id: String, val name: String, val revision: Int, val members: List<LegacyMember>)

data class LegacyMember(val id: String, val alias: String, val displayName: String, val sessionIdentity: String)

data class LegacyEvent(
    val seq: Long,
    val type: String,
    val text: String,
    val memberId: String?,
    val id: String? = null,
    val parentEventId: String? = null,
)

data class LegacyCapabilities(val hostUuid: String, val liveSend: Boolean)

data class LegacyPage(val events: List<LegacyEvent>, val nextAfter: Long)

class LegacyRoomClient(private val wire: RoomWire) : AutoCloseable {
    private var host: String? = null

    suspend fun capabilities(): LegacyCapabilities {
        val result = call(JSONObject().put("op", "capabilities").put("room_messages", 1))
        val uuid = result.optString("host_uuid").takeIf { it.isNotBlank() }
            ?: throw RoomFailure("missing_host_uuid")
        host = uuid
        val live = result.optBoolean("live_send", false) && result.optInt("room_reply_protocol", 0) == 1
        return LegacyCapabilities(uuid, live)
    }

    suspend fun hostUuid(): String = capabilities().hostUuid

    suspend fun rooms(limit: Int = 100): List<LegacyRoom> {
        val result = call(JSONObject().put("op", "list").put("after", 0).put("through", JSONObject.NULL).put("limit", limit))
        val rows = result.optJSONArray("rooms") ?: throw RoomFailure("missing_rooms")
        return (0 until rows.length()).mapNotNull { index ->
            val row = rows.optJSONObject(index) ?: return@mapNotNull null
            val id = row.optString("id").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val name = row.optString("name").takeIf { it.isNotBlank() } ?: id
            LegacyRoom(id, name, row.optInt("revision"), emptyList())
        }
    }

    suspend fun members(roomId: String): LegacyRoom {
        val result = call(JSONObject().put("op", "snapshot").put("room_id", roomId))
        val room = result.optJSONObject("room") ?: result
        val rows = room.optJSONArray("members")
        val members = (0 until (rows?.length() ?: 0)).mapNotNull { index ->
            val member = rows?.optJSONObject(index) ?: return@mapNotNull null
            val alias = member.optString("alias").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val name = member.optString("display_name").takeIf { it.isNotBlank() } ?: alias
            LegacyMember(member.optString("id"), alias, name, member.optString("session_identity"))
        }
        return LegacyRoom(
            room.optString("id", roomId),
            room.optString("name", roomId),
            room.optInt("revision"),
            members,
        )
    }

    suspend fun events(roomId: String, after: Long = 0L, limit: Int = 40): LegacyPage {
        val result = call(JSONObject().put("op", "events").put("room_id", roomId).put("after", after).put("limit", limit))
        val rows = result.optJSONArray("events") ?: throw RoomFailure("missing_events")
        val events = (0 until rows.length()).mapNotNull { index ->
            val row = rows.optJSONObject(index) ?: return@mapNotNull null
            val type = row.optString("type").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            LegacyEvent(
                seq = row.optLong("seq"),
                type = type,
                text = row.optString("text"),
                memberId = row.optString("member_id").takeIf { it.isNotBlank() },
                id = row.optString("id").takeIf { it.isNotBlank() },
                parentEventId = row.optString("parent_event_id").takeIf { it.isNotBlank() },
            )
        }
        return LegacyPage(events, result.optLong("next_after", after))
    }

    suspend fun revision(roomId: String): Int = members(roomId).revision

    suspend fun postHuman(roomId: String, expectedRevision: Int, text: String, recipients: List<String>, commandId: String): Long {
        val result = call(
            JSONObject()
                .put("op", "post_human")
                .put("command_id", commandId)
                .put("room_id", roomId)
                .put("expected_revision", expectedRevision)
                .put("text", text)
                .put("recipients", JSONArray(recipients)),
        )
        return result.optJSONObject("event")?.optLong("seq") ?: 0L
    }

    private suspend fun call(request: JSONObject): JSONObject {
        host?.let { if (request.optString("op") != "capabilities") request.put("host_uuid", it) }
        val response = wire.call(request)
        if (!response.optBoolean("ok", false)) {
            throw RoomFailure(response.optString("error").ifBlank { "unknown" })
        }
        return response.optJSONObject("result") ?: JSONObject()
    }

    override fun close() = wire.close()
}

fun LegacyRoom.toEntry(hostId: String, updatedAtMs: Long = revision.toLong()) = RoomEntry(
    id = id,
    name = name,
    updatedAtMs = updatedAtMs,
    members = members.map { RoomMemberEntry(it.id, it.alias, it.displayName, "claude") },
    hostId = hostId,
)

fun LegacyEvent.toEvent() = RoomEvent(seq, type, text, memberId, id, parentEventId)
