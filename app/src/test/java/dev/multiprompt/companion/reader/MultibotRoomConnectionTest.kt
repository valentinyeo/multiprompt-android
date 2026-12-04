package dev.multiprompt.companion.reader

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MultibotRoomConnectionTest {
    private class Transport : MultibotTransport {
        override val stdout = Channel<ByteArray>(32)
        override val stderr = Channel<ByteArray>(32)
        private val requests = Channel<JSONObject>(64)
        val sent = mutableListOf<String>()
        override suspend fun write(bytes: ByteArray) {
            val request = JSONObject(bytes.toString(Charsets.UTF_8))
            sent += request.getString("op")
            requests.send(request)
            if (request.getString("op") == "hello") {
                emit("""{"event":"hello_ack","protocol_version":1,"daemon_version":"test","hostname":"test","pid":1}""")
            }
        }
        suspend fun emit(line: String) { stdout.send((line + "\n").toByteArray()) }
        override suspend fun exitDescription(): String = "exit 0"
        override suspend fun close() { stdout.close(); stderr.close() }
        suspend fun next(op: String): JSONObject = withTimeout(5_000) {
            var request = requests.receive()
            while (request.getString("op") != op) request = requests.receive()
            request
        }
    }

    private val room = """{"id":"r-1","name":"Launch","updated_at_ms":1700000000000,"last_preview":"Shipping","message_count":2,"members":[{"session_id":"s-1","alias":"poteto","display_name":"HT Product Lead","agent":"claude"},{"session_id":"s-2","alias":"design","display_name":"SF Design Lead","agent":"codex"}]}"""
    private val message = """{"id":"m-1","room_id":"r-1","seq":1,"sender_kind":"human","sender_session_id":null,"sender_name":"You","sender_agent":null,"text":"Ship it @poteto","targets":["s-1"],"timestamp_ms":1700000000500}"""

    @Test fun listRoomsRoundTripsAndNamesItsMembers() = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        try {
            val listing = async { connection.listRooms() }
            transport.next("list_rooms")
            transport.emit("""{"event":"rooms","rooms":[$room]}""")
            val rooms = listing.await()
            assertEquals(1, rooms.size)
            assertEquals("Launch", rooms.first().name)
            assertEquals("poteto", rooms.first().members.first().alias)
            assertEquals(2, rooms.first().messageCount)
        } finally { connection.close() }
    }

    @Test fun createRoomSendsItsNameAndMembers() = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        try {
            val creating = async { connection.createRoom("Launch", listOf("s-1", "s-2")) }
            val request = transport.next("create_room")
            assertEquals("Launch", request.getString("name"))
            assertEquals(listOf("s-1", "s-2"), request.getJSONArray("member_session_ids").let { a -> (0 until a.length()).map { a.getString(it) } })
            transport.emit("""{"event":"room_created","room":$room}""")
            assertEquals("r-1", creating.await().id)
        } finally { connection.close() }
    }

    @Test fun updateRoomMembersSendsANullNameAsAnAbsentKey() = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        try {
            val updating = async { connection.updateRoomMembers("r-1", null, listOf("s-2")) }
            val request = transport.next("update_room_members")
            assertTrue(!request.has("name"))
            assertEquals(listOf("s-2"), request.getJSONArray("member_session_ids").let { a -> (0 until a.length()).map { a.getString(it) } })
            transport.emit("""{"event":"room_updated","room":$room}""")
            assertEquals("r-1", updating.await().id)
        } finally { connection.close() }
    }

    @Test fun deleteRoomWaitsForTheMatchingId() = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        try {
            val deleting = async { connection.deleteRoom("r-1") }
            assertEquals("r-1", transport.next("delete_room").getString("room_id"))
            transport.emit("""{"event":"room_deleted","room_id":"r-other"}""")
            transport.emit("""{"event":"room_deleted","room_id":"r-1"}""")
            assertEquals("r-1", deleting.await())
        } finally { connection.close() }
    }

    @Test fun getRoomHistoryWaitsForTheMatchingRoom() = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        try {
            val reading = async { connection.getRoomHistory("r-1", 200) }
            assertEquals(200, transport.next("get_room_history").getInt("limit"))
            transport.emit("""{"event":"room_history","room_id":"r-other","messages":[]}""")
            transport.emit("""{"event":"room_history","room_id":"r-1","messages":[$message]}""")
            val messages = reading.await()
            assertEquals(1, messages.size)
            assertEquals("Ship it @poteto", messages.first().text)
            assertTrue(messages.first().fromHuman)
        } finally { connection.close() }
    }

    @Test fun sendRoomMessageReturnsTheStoredMessage() = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        try {
            val sending = async { connection.sendRoomMessage("r-1", "Ship it @poteto") }
            val request = transport.next("send_room_message")
            assertEquals("r-1", request.getString("room_id"))
            assertEquals("Ship it @poteto", request.getString("text"))
            transport.emit("""{"event":"room_message_append","room_id":"r-1","message":$message}""")
            assertEquals(1L, sending.await().seq)
        } finally { connection.close() }
    }

    @Test fun appendAndDeletionReachOpenRoomStreamsWhileAnRpcIsWaiting() = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val events = Channel<MultibotProtocol.Event>(8)
        val collecting = launch(start = CoroutineStart.UNDISPATCHED) {
            connection.rooms.collect { events.trySend(it).getOrThrow() }
        }
        try {
            val listing = async { connection.listRooms() }
            transport.next("list_rooms")
            transport.emit("""{"event":"rooms","rooms":[$room]}""")
            listing.await()
            assertEquals("rooms", (withTimeout(5_000) { events.receive() } as MultibotProtocol.Event.Rooms).rooms.single().id)

            val sending = async { connection.sendRoomMessage("r-1", "Another") }
            transport.next("send_room_message")
            transport.emit("""{"event":"room_message_append","room_id":"r-1","message":${JSONObject(message).put("id", "m-2").put("seq", 2)}}""")
            sending.await()
            assertEquals("m-2", (withTimeout(5_000) { events.receive() } as MultibotProtocol.Event.RoomMessageAppend).message.id)

            transport.emit("""{"event":"room_created","room":$room}""")
            assertTrue(withTimeout(5_000) { events.receive() } is MultibotProtocol.Event.RoomCreated)

            transport.emit("""{"event":"room_deleted","room_id":"r-1"}""")
            assertEquals("r-1", (withTimeout(5_000) { events.receive() } as MultibotProtocol.Event.RoomDeleted).roomId)
        } finally {
            collecting.cancel()
            connection.close()
        }
    }

    @Test fun aRejectedRoomRequestKeepsItsDaemonCode() = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        try {
            val creating = async { runCatching { connection.createRoom("Launch", listOf("s-9")) } }
            transport.next("create_room")
            transport.emit("""{"event":"error","code":"room_request_failed","message":"Unknown room member s-9"}""")
            val failure = creating.await().exceptionOrNull()
            assertTrue(failure is MultibotProtocol.DaemonError)
            assertEquals("room_request_failed", (failure as MultibotProtocol.DaemonError).code)
        } finally { connection.close() }
    }

    @Test fun localValidationRefusesEmptyRoomsAndMessagesBeforeAnyWrite() = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        try {
            assertTrue(runCatching { connection.createRoom("  ", listOf("s-1")) }.exceptionOrNull() is IllegalArgumentException)
            assertTrue(runCatching { connection.createRoom("Launch", emptyList()) }.exceptionOrNull() is IllegalArgumentException)
            assertTrue(runCatching { connection.updateRoomMembers("r-1", "Launch", emptyList()) }.exceptionOrNull() is IllegalArgumentException)
            assertTrue(runCatching { connection.sendRoomMessage("r-1", "   ") }.exceptionOrNull() is IllegalArgumentException)
            assertEquals(listOf<String>(), transport.sent.filter { it.startsWith("create_room") || it.startsWith("send_room_message") })
        } finally { connection.close() }
    }
}
