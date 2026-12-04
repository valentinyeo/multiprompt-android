package dev.multiprompt.companion.room

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoomStoreRoundTripTest {
    private val store = startStore()

    @After
    fun stopStore() {
        store.process.destroy()
        store.process.waitFor(10, TimeUnit.SECONDS)
    }

    @Test
    fun aPhoneSendReachesTheStoreAndItsRepliesComeBack() = runBlocking {
        val client = LegacyRoomClient(store.wire)
        val host = client.hostUuid()
        val roomId = createRoom(client, host)
        val room = client.members(roomId)
        assertEquals(2, room.members.size)
        assertTrue(room.revision >= 1)

        client.postHuman(roomId, client.revision(roomId), "ship it @sf-design-lead", listOf("sf-design-lead"), java.util.UUID.randomUUID().toString())

        val page = client.events(roomId)
        val human = page.events.single { it.type == "human" }
        assertEquals("ship it @sf-design-lead", human.text)
        assertNull(human.memberId)

        val deliveries = deliveries(roomId)
        assertEquals(1, deliveries.size)
        val (_, eventId, memberId) = deliveries.single()
        postAgentReply(roomId, eventId, memberId, java.util.UUID.randomUUID().toString(), "on it")

        val after = client.events(roomId)
        assertEquals(3, after.events.size)
        val reply = after.events.single { it.type == "agent_reply" }
        assertEquals("on it", reply.text)
        assertEquals(memberId, reply.memberId)

        val lines = dev.multiprompt.companion.ui.roomLines(
            after.events.map { it.toEvent() },
            client.members(roomId).members.map { dev.multiprompt.companion.ui.RoomMember(it.id, it.alias, it.displayName, 0) },
        )
        assertEquals(2, lines.size)
        assertNull(lines[0].author)
        assertEquals("SF Design Lead", lines[1].author?.name)
        assertEquals(listOf(2L, 3L), lines.map { it.seq })
    }

    @Test
    fun readingAgainNeverStoresTheSameMessageTwice() = runBlocking {
        val client = LegacyRoomClient(store.wire)
        val host = client.hostUuid()
        val roomId = createRoom(client, host)
        client.postHuman(roomId, client.revision(roomId), "hello room", emptyList(), java.util.UUID.randomUUID().toString())

        val first = client.events(roomId)
        val second = client.events(roomId, after = first.nextAfter)
        assertTrue(first.events.isNotEmpty())
        assertTrue(second.events.isEmpty())
        val merged = (first.events + second.events).distinctBy { it.seq }
        assertEquals(first.events.size, merged.size)
    }

    private suspend fun createRoom(client: LegacyRoomClient, host: String): String {
        val members = JSONArray()
            .put(member(host, "ht-product-lead", "HT Product Lead", "sid-1"))
            .put(member(host, "sf-design-lead", "SF Design Lead", "sid-2"))
        val result = store.wire.call(
            JSONObject()
                .put("op", "create")
                .put("command_id", java.util.UUID.randomUUID().toString())
                .put("name", "Launch room")
                .put("members", members),
        )
        assertTrue("create failed: $result", result.optBoolean("ok"))
        return result.getJSONObject("result").getJSONObject("event").getString("room_id")
    }

    private fun member(host: String, alias: String, name: String, sid: String) = JSONObject()
        .put("alias", alias)
        .put("display_name", name)
        .put("host_uuid", host)
        .put("provider", "claude")
        .put("provider_sid", sid)
        .put("session_identity", sid)

    private suspend fun postAgentReply(roomId: String, parentEventId: String, memberId: String, responseId: String, text: String) {
        val result = store.wire.call(
            JSONObject()
                .put("op", "agent_reply")
                .put("command_id", java.util.UUID.randomUUID().toString())
                .put("room_id", roomId)
                .put("parent_event_id", parentEventId)
                .put("member_id", memberId)
                .put("response_id", responseId)
                .put("text", text),
        )
        assertTrue("agent_reply failed: $result", result.optBoolean("ok"))
    }

    private suspend fun deliveries(roomId: String): List<Triple<Long, String, String>> {
        val result = store.wire.call(
            JSONObject().put("op", "deliveries").put("room_id", roomId)
                .put("after", 0).put("through", JSONObject.NULL).put("limit", 40),
        )
        val rows = result.getJSONObject("result").getJSONArray("deliveries")
        return (0 until rows.length()).map { index ->
            val row = rows.getJSONObject(index)
            Triple(row.getLong("delivery_seq"), row.getString("event_id"), row.getString("member_id"))
        }
    }

    private class Store(val process: Process, val wire: RoomWire)

    private fun startStore(): Store {
        val script = File("src/main/assets/rooms/room_service.py")
        assertTrue("room service script missing at $script", script.isFile)
        val state = Files.createTempDirectory("room-store").toFile()
        val process = ProcessBuilder("python3", "-u", script.absolutePath, "--serve", "--state-dir", state.absolutePath)
            .redirectErrorStream(false)
            .start()
        return Store(process, ProcessWire(process))
    }

    private class ProcessWire(private val process: Process) : RoomWire {
        override suspend fun call(request: JSONObject): JSONObject {
            request.remove("host_uuid")
            request.remove("room_messages")
            val out = process.outputStream
            out.write((request.toString() + "\n").toByteArray())
            out.flush()
            val line = process.inputStream.bufferedReader().readLine()
            return JSONObject(line)
        }

        override fun close() {
            process.destroy()
        }
    }
}
