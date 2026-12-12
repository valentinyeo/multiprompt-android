package dev.multiprompt.companion.room

import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.TmuxSession
import org.junit.Assert.assertEquals
import org.junit.Test

class RoomMembersTest {
    private val hetzner = HostProfile("h", "Hetzner", "hetzner.example", username = "valentin", keySecretId = "key")
    private val contabo = HostProfile("c", "Contabo", "contabo.example", username = "valentin", keySecretId = "key")

    private fun chat(
        hostId: String,
        sessionId: String,
        title: String,
        agent: String = "claude",
        updatedAtMs: Long = 0,
        activitySeconds: Long = 0,
        archived: Boolean = false,
    ) = TmuxSession(
        hostId = hostId,
        name = sessionId,
        windows = 1,
        attachedClients = 0,
        lastActivityEpochSeconds = activitySeconds,
        title = title,
        multibotSessionId = sessionId,
        multibotAgent = agent,
        multibotArchived = archived,
        multibotUpdatedAtMs = updatedAtMs,
    )

    @Test
    fun aRemoteMemberIdKeepsItsServerLabel() {
        assertEquals("VPS Hetzner" to "sess-2", RoomMembers.hostAndId("Contabo", "VPS Hetzner:sess-2"))
    }

    @Test
    fun aBareMemberIdBelongsToTheRoomServer() {
        assertEquals("Contabo" to "sess-1", RoomMembers.hostAndId("Contabo", "sess-1"))
    }

    @Test
    fun aBrokenServerLabelIsLeftOnTheRoomServer() {
        assertEquals("Contabo" to ":sess-1", RoomMembers.hostAndId("Contabo", ":sess-1"))
        assertEquals("Contabo" to "  :sess-1", RoomMembers.hostAndId("Contabo", "  :sess-1"))
        assertEquals("Contabo" to "Hetzner:", RoomMembers.hostAndId("Contabo", "Hetzner:"))
        assertEquals("Het" to "zner:sess-1", RoomMembers.hostAndId("Contabo", "Het:zner:sess-1"))
        assertEquals("Contabo" to "a\u0000b:sess-1", RoomMembers.hostAndId("Contabo", "a\u0000b:sess-1"))
    }

    @Test
    fun theRoomServerKeepsItsChatsBareAndPeersCarryTheirLabel() {
        assertEquals("sess-1", RoomMembers.memberSessionId(hetzner, hetzner, "sess-1"))
        assertEquals("sess-1", RoomMembers.memberSessionId(hetzner.copy(id = "h2"), hetzner, "sess-1"))
        assertEquals("Contabo:sess-1", RoomMembers.memberSessionId(hetzner, contabo, "sess-1"))
    }

    @Test
    fun chatsFromEveryConnectedServerAreOffered() {
        val rows = RoomMembers.candidates(
            hetzner,
            listOf(hetzner, contabo),
            listOf(
                chat("h", "sess-1", "HT Product Lead"),
                chat("c", "sess-2", "SF Design Lead", agent = "codex"),
                chat("c", "sess-3", "Shell", agent = "shell"),
                chat("c", "sess-4", "Old", archived = true),
                chat("gone", "sess-5", "Gone Host"),
            ),
        )
        assertEquals(listOf("sess-1", "Contabo:sess-2"), rows.map { it.sessionId })
        assertEquals(listOf("Hetzner", "Contabo"), rows.map { it.hostLabel })
        assertEquals(listOf(0, 1), rows.map { it.color })
    }

    @Test
    fun roomMembersComeFirstThenNewestChats() {
        val rows = RoomMembers.candidates(
            hetzner,
            listOf(hetzner),
            listOf(
                chat("h", "sess-1", "Old Member", updatedAtMs = 10),
                chat("h", "sess-2", "Fresh", updatedAtMs = 9_000),
                chat("h", "sess-3", "Stale"),
            ),
            listOf(RoomMemberEntry("sess-1", "old", "Old Member", "claude")),
        )
        assertEquals(listOf("sess-1", "sess-2", "sess-3"), rows.map { it.sessionId })
        assertEquals(listOf(0, 1, 2), rows.map { it.color })
    }

    @Test
    fun editingARoomKeepsMembersThatAreOfflineOrOnAnotherServer() {
        val rows = RoomMembers.candidates(
            hetzner,
            listOf(hetzner, contabo),
            listOf(chat("h", "sess-1", "HT Product Lead")),
            listOf(
                RoomMemberEntry("sess-1", "poteto", "HT Product Lead", "claude"),
                RoomMemberEntry("sess-9", "gone", "Gone Lead", "codex"),
                RoomMemberEntry("Contabo:sess-8", "design", "SF Design Lead", "antigravity"),
            ),
        )
        assertEquals(listOf("sess-1", "sess-9", "Contabo:sess-8"), rows.map { it.sessionId })
        assertEquals(listOf("Hetzner", "Hetzner", "Contabo"), rows.map { it.hostLabel })
        assertEquals("Gone Lead", rows.first { it.sessionId == "sess-9" }.name)
        assertEquals(listOf(0, 1, 2), rows.map { it.color })
    }
}
