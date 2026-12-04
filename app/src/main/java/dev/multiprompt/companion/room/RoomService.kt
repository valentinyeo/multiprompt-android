package dev.multiprompt.companion.room

import android.content.Context
import dev.multiprompt.companion.model.HostBackend
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.reader.MultibotConnection
import dev.multiprompt.companion.ssh.LinkPolicy
import dev.multiprompt.companion.ssh.SshRepository

interface RoomAccess {
    fun native(host: HostProfile): Boolean
    suspend fun load(host: HostProfile, accountId: String): List<RoomEntry>
    suspend fun page(host: HostProfile, accountId: String, roomId: String, limit: Int = 200): RoomPage
    suspend fun post(host: HostProfile, accountId: String, roomId: String, text: String)
    suspend fun create(host: HostProfile, name: String, memberSessionIds: List<String>): RoomEntry
    suspend fun update(host: HostProfile, roomId: String, name: String?, memberSessionIds: List<String>): RoomEntry
    suspend fun delete(host: HostProfile, roomId: String)
}

class RoomService(
    private val context: Context,
    private val repository: SshRepository,
    private val connections: (HostProfile) -> MultibotConnection,
) : RoomAccess {
    constructor(context: Context, repository: SshRepository) :
        this(context, repository, { host -> MultibotConnection(repository, host) })

    override fun native(host: HostProfile): Boolean = host.backend == HostBackend.MULTIBOT

    override suspend fun load(host: HostProfile, accountId: String): List<RoomEntry> =
        if (native(host)) connections(host).listRooms().map { RoomMapping.summary(it, host.id) }
        else onLegacyLink(host, accountId) { legacyRooms(it, host.id) }

    override suspend fun page(host: HostProfile, accountId: String, roomId: String, limit: Int): RoomPage =
        if (native(host)) {
            val messages = connections(host).getRoomHistory(roomId, limit)
            RoomPage(messages.sortedBy { it.seq }.map(RoomMapping::event), 0L)
        } else onLegacyLink(host, accountId) { client ->
            client.hostUuid()
            val page = client.events(roomId, 0L, limit)
            RoomPage(page.events.map { it.toEvent() }, page.nextAfter)
        }

    override suspend fun post(host: HostProfile, accountId: String, roomId: String, text: String) {
        if (native(host)) {
            connections(host).sendRoomMessage(roomId, text)
        } else onLegacyLink(host, accountId) { client ->
            if (!client.capabilities().liveSend) throw RoomFailure("agents_offline")
            val room = client.members(roomId)
            client.postHuman(roomId, room.revision, text, roomRecipients(text, room.members.map { it.alias }), commandId())
        }
    }

    override suspend fun create(host: HostProfile, name: String, memberSessionIds: List<String>): RoomEntry =
        editable(host).createRoom(name, memberSessionIds).let { RoomMapping.summary(it, host.id) }

    override suspend fun update(host: HostProfile, roomId: String, name: String?, memberSessionIds: List<String>): RoomEntry =
        editable(host).updateRoomMembers(roomId, name, memberSessionIds).let { RoomMapping.summary(it, host.id) }

    override suspend fun delete(host: HostProfile, roomId: String) {
        editable(host).deleteRoom(roomId)
    }

    private fun editable(host: HostProfile): MultibotConnection {
        if (!native(host)) throw RoomFailure(EDITABLE_ON_MULTIBOT)
        return connections(host)
    }

    private suspend fun <T> onLegacyLink(host: HostProfile, accountId: String, block: suspend (LegacyRoomClient) -> T): T =
        repository.withServerLink(host, stallMs = LinkPolicy.LIST_STALL_MS) { link ->
            LegacyRoomClient(SshRoomWire(link, accountId, serviceSource, bridgeSource)).use { block(it) }
        }

    private suspend fun legacyRooms(client: LegacyRoomClient, hostId: String): List<RoomEntry> {
        client.hostUuid()
        return client.rooms().map { room ->
            val full = runCatching { client.members(room.id) }.getOrElse { room }
            full.toEntry(hostId, room.revision.toLong())
        }
    }

    private fun commandId(): String = java.util.UUID.randomUUID().toString()

    private val serviceSource by lazy { asset(SERVICE) }
    private val bridgeSource by lazy { asset(BRIDGE) }

    private fun asset(name: String): String =
        context.assets.open("rooms/$name").bufferedReader().use { it.readText() }

    private companion object {
        const val SERVICE = "room_service.py"
        const val BRIDGE = "room_bridge.py"
        const val HISTORY_LIMIT = 200
        const val EDITABLE_ON_MULTIBOT = "Rooms can be edited on Multibot servers only"
    }
}
