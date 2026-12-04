package dev.multiprompt.companion.reader

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MultibotRoomProtocolTest {
    private val room = JSONObject()
        .put("id", "r-1")
        .put("name", "Launch")
        .put("updated_at_ms", 1_700_000_000_000L)
        .put("last_preview", "Shipping today")
        .put("message_count", 3)
        .put(
            "members",
            JSONArray()
                .put(JSONObject().put("session_id", "s-1").put("alias", "poteto").put("display_name", "HT Product Lead").put("agent", "claude"))
                .put(JSONObject().put("session_id", "s-2").put("alias", "design").put("display_name", "SF Design Lead").put("agent", "codex")),
        )

    private val message = JSONObject()
        .put("id", "m-1")
        .put("room_id", "r-1")
        .put("seq", 4)
        .put("sender_kind", "human")
        .put("sender_session_id", JSONObject.NULL)
        .put("sender_name", "You")
        .put("sender_agent", JSONObject.NULL)
        .put("text", "Hello @poteto")
        .put("targets", JSONArray().put("s-1"))
        .put("timestamp_ms", 1_700_000_000_500L)

    private fun encoded(request: MultibotProtocol.Request) =
        JSONObject(MultibotProtocol.encodeRequest(request).trim())

    @Test fun listRoomsIsTheBareOperation() {
        assertEquals("{\"op\":\"list_rooms\"}", MultibotProtocol.encodeRequest(MultibotProtocol.Request.ListRooms).trim())
    }

    @Test fun createRoomCarriesItsNameAndMemberIds() {
        val wire = encoded(MultibotProtocol.Request.CreateRoom("Launch", listOf("s-1", "s-2")))
        assertEquals("create_room", wire.getString("op"))
        assertEquals("Launch", wire.getString("name"))
        assertEquals(listOf("s-1", "s-2"), wire.getJSONArray("member_session_ids").let { a -> (0 until a.length()).map { a.getString(it) } })
    }

    @Test fun updateRoomMembersOmitsAnAbsentNameAndKeepsOneWhenGiven() {
        val renamed = encoded(MultibotProtocol.Request.UpdateRoomMembers("r-1", "Money", listOf("s-1")))
        assertEquals("update_room_members", renamed.getString("op"))
        assertEquals("r-1", renamed.getString("room_id"))
        assertEquals("Money", renamed.getString("name"))
        assertEquals(1, renamed.getJSONArray("member_session_ids").length())

        val membersOnly = encoded(MultibotProtocol.Request.UpdateRoomMembers("r-1", null, listOf("s-2")))
        assertTrue("name must be omitted, not null", !membersOnly.has("name"))
        assertEquals("r-1", membersOnly.getString("room_id"))
    }

    @Test fun deleteRoomSendsOnlyTheId() {
        val wire = encoded(MultibotProtocol.Request.DeleteRoom("r-1"))
        assertEquals("delete_room", wire.getString("op"))
        assertEquals("r-1", wire.getString("room_id"))
        assertEquals(2, wire.length())
    }

    @Test fun getRoomHistoryOmitsAnAbsentLimit() {
        assertEquals(200, encoded(MultibotProtocol.Request.GetRoomHistory("r-1", 200)).getInt("limit"))
        assertTrue(!encoded(MultibotProtocol.Request.GetRoomHistory("r-1", null)).has("limit"))
    }

    @Test fun sendRoomMessageCarriesRoomAndText() {
        val wire = encoded(MultibotProtocol.Request.SendRoomMessage("r-1", "Ship it"))
        assertEquals("send_room_message", wire.getString("op"))
        assertEquals("r-1", wire.getString("room_id"))
        assertEquals("Ship it", wire.getString("text"))
    }

    @Test fun roomsDecodesEverySummaryField() {
        val event = MultibotProtocol.decodeEvent(
            JSONObject().put("event", "rooms").put("rooms", JSONArray().put(room)).toString(),
        ) as MultibotProtocol.Event.Rooms
        val summary = event.rooms.single()
        assertEquals("r-1", summary.id)
        assertEquals("Launch", summary.name)
        assertEquals(1_700_000_000_000L, summary.updatedAtMs)
        assertEquals("Shipping today", summary.lastPreview)
        assertEquals(3, summary.messageCount)
        assertEquals(listOf("s-1", "s-2"), summary.members.map { it.sessionId })
        assertEquals(listOf("poteto", "design"), summary.members.map { it.alias })
        assertEquals(listOf("HT Product Lead", "SF Design Lead"), summary.members.map { it.displayName })
        assertEquals(listOf("claude", "codex"), summary.members.map { it.agent })
    }

    @Test fun aRoomWithoutPreviewsDecodesToNull() {
        val bare = JSONObject(room.toString()).put("last_preview", JSONObject.NULL).put("message_count", 0)
        val event = MultibotProtocol.decodeEvent(
            JSONObject().put("event", "room_updated").put("room", bare).toString(),
        ) as MultibotProtocol.Event.RoomUpdated
        assertNull(event.room.lastPreview)
        assertEquals(0, event.room.messageCount)
    }

    @Test fun createdUpdatedAndDeletedRoomsDecode() {
        val created = MultibotProtocol.decodeEvent(
            JSONObject().put("event", "room_created").put("room", room).toString(),
        ) as MultibotProtocol.Event.RoomCreated
        assertEquals("r-1", created.room.id)

        val updated = MultibotProtocol.decodeEvent(
            JSONObject().put("event", "room_updated").put("room", room).toString(),
        ) as MultibotProtocol.Event.RoomUpdated
        assertEquals("Launch", updated.room.name)

        val deleted = MultibotProtocol.decodeEvent(
            JSONObject().put("event", "room_deleted").put("room_id", "r-1").toString(),
        ) as MultibotProtocol.Event.RoomDeleted
        assertEquals("r-1", deleted.roomId)
    }

    @Test fun aHumanMessageDecodesWithItsTargets() {
        val event = MultibotProtocol.decodeEvent(
            JSONObject().put("event", "room_history").put("room_id", "r-1").put("messages", JSONArray().put(message)).toString(),
        ) as MultibotProtocol.Event.RoomHistory
        assertEquals("r-1", event.roomId)
        val only = event.messages.single()
        assertEquals("m-1", only.id)
        assertEquals(4L, only.seq)
        assertEquals("human", only.senderKind)
        assertTrue(only.fromHuman)
        assertNull(only.senderSessionId)
        assertNull(only.senderAgent)
        assertEquals("You", only.senderName)
        assertEquals(listOf("s-1"), only.targets)
        assertEquals(1_700_000_000_500L, only.timestampMs)
    }

    @Test fun anAgentReplyDecodesAsAnAgentWithItsSession() {
        val reply = JSONObject(message.toString())
            .put("id", "m-2")
            .put("seq", 5)
            .put("sender_kind", "agent")
            .put("sender_session_id", "s-1")
            .put("sender_name", "HT Product Lead")
            .put("sender_agent", "claude")
            .put("targets", JSONArray())
        val event = MultibotProtocol.decodeEvent(
            JSONObject().put("event", "room_message_append").put("room_id", "r-1").put("message", reply).toString(),
        ) as MultibotProtocol.Event.RoomMessageAppend
        assertEquals("r-1", event.roomId)
        assertEquals("agent", event.message.senderKind)
        assertTrue(!event.message.fromHuman)
        assertEquals("s-1", event.message.senderSessionId)
        assertEquals("claude", event.message.senderAgent)
        assertTrue(event.message.targets.isEmpty())
    }

    @Test fun unknownRoomShapedEventsStayUnknown() {
        assertTrue(MultibotProtocol.decodeEvent("""{"event":"room_renamed"}""") is MultibotProtocol.Event.Unknown)
    }
}
