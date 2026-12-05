package dev.multiprompt.companion.room

import dev.multiprompt.companion.reader.MultibotProtocol
import dev.multiprompt.companion.reader.RoomMember
import dev.multiprompt.companion.reader.RoomMessage
import dev.multiprompt.companion.reader.RoomSummary
import dev.multiprompt.companion.ui.RoomMember as UiMember
import dev.multiprompt.companion.ui.roomLines
import dev.multiprompt.companion.ui.roomMentionChats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeRoomMappingTest {
    private fun summary(id: String = "r-1", updatedAt: Long = 5_000, preview: String? = "Hello") = RoomSummary(
        id = id,
        name = "Launch",
        members = listOf(
            RoomMember("s-1", "poteto", "HT Product Lead", "claude"),
            RoomMember("s-2", "design", "SF Design Lead", "codex"),
        ),
        updatedAtMs = updatedAt,
        lastPreview = preview,
        messageCount = 2,
    )

    private fun message(
        id: String = "m-1",
        seq: Long = 1,
        kind: String = "human",
        session: String? = null,
        text: String = "Ship it @poteto",
        timestamp: Long = 5_100,
    ) = RoomMessage(id, "r-1", seq, kind, session, if (session == null) "You" else "HT Product Lead",
        session?.let { "claude" }, text, listOf("s-1"), timestamp)

    @Test fun aDaemonRoomSummaryBecomesTheAndroidRoomRow() {
        val entry = RoomMapping.summary(summary(), "host-a")
        assertEquals("r-1", entry.id)
        assertEquals("Launch", entry.name)
        assertEquals("host-a", entry.hostId)
        assertEquals("Hello", entry.lastPreview)
        assertEquals(2, entry.messageCount)
        assertEquals(listOf("s-1", "s-2"), entry.members.map { it.id })
        assertEquals(listOf("poteto", "design"), entry.members.map { it.alias })
        assertEquals(listOf("HT Product Lead", "SF Design Lead"), entry.members.map { it.displayName })
        assertEquals(listOf("claude", "codex"), entry.members.map { it.agent })
    }

    @Test fun aRoomWithoutPreviewKeepsItNull() {
        assertNull(RoomMapping.summary(summary(preview = null)).lastPreview)
    }

    @Test fun humanAndAgentMessagesMapToTheTwoLineKinds() {
        val human = RoomMapping.event(message())
        assertEquals(RoomMapping.HUMAN, human.type)
        assertNull(human.memberId)
        assertEquals("m-1", human.id)

        val agent = RoomMapping.event(message(id = "m-2", seq = 2, kind = "agent", session = "s-1"))
        assertEquals(RoomMapping.REPLY, agent.type)
        assertEquals("s-1", agent.memberId)
    }

    @Test fun aRoomThreadNamesItsAgentsAndLeavesMyLinesBare() {
        val lines = roomLines(
            listOf(RoomMapping.event(message()), RoomMapping.event(message(id = "m-2", seq = 2, kind = "agent", session = "s-2"))),
            summary().members.map { UiMember(it.sessionId, it.alias, it.displayName, 0) },
        )
        assertEquals(listOf(1L, 2L), lines.map { it.seq })
        assertNull(lines[0].author)
        assertEquals("SF Design Lead", lines[1].author?.name)
    }

    @Test fun aLiveAppendLandsOnceEvenWhenTheHistoryAlreadyHasIt() {
        val first = RoomMapping.event(message(id = "m-1", seq = 1))
        val second = RoomMapping.event(message(id = "m-2", seq = 2))
        val merged = RoomMapping.merged(listOf(first), listOf(second, first))
        assertEquals(listOf("m-1", "m-2"), merged.map { it.id })
    }

    @Test fun anAppendDuringALoadKeepsSequenceOrder() {
        val merged = RoomMapping.merged(
            listOf(RoomMapping.event(message(id = "m-3", seq = 3))),
            listOf(RoomMapping.event(message(id = "m-1", seq = 1)), RoomMapping.event(message(id = "m-2", seq = 2))),
        )
        assertEquals(listOf(1L, 2L, 3L), merged.map { it.seq })
    }

    @Test fun aliasMentionsStillResolveToMemberIds() {
        val aliases = summary().members.map { it.alias }
        assertEquals(listOf("design"), roomRecipients("over to @design please", aliases))
        assertEquals(listOf("poteto", "design"), roomRecipients("@poteto and @design", aliases))
        assertEquals(emptyList<String>(), roomRecipients("@nobody", aliases))
    }

    @Test fun mentionChipsCoverNamesAndDistinctAliases() {
        val members = summary().members.mapIndexed { index, member -> UiMember(member.sessionId, member.alias, member.displayName, index) }
        assertEquals(
            listOf("HT Product Lead" to "s-1", "poteto" to "s-1", "SF Design Lead" to "s-2", "design" to "s-2"),
            roomMentionChats(members).map { it.name to it.session },
        )
    }

    @Test fun aRoomsEventReplacesTheWholeListWithoutLosingTheHost() {
        val applied = RoomMapping.apply(emptyList(), MultibotProtocol.Event.Rooms(listOf(summary())), "host-a")
        assertEquals(listOf("r-1"), applied?.map { it.id })
        assertEquals("host-a", applied?.single()?.hostId)
    }

    @Test fun aRoomsEventPreservesRoomsFromOtherHosts() {
        val seeded = RoomMapping.apply(emptyList(), MultibotProtocol.Event.Rooms(listOf(summary())), "host-a").orEmpty()
        val after = RoomMapping.apply(seeded, MultibotProtocol.Event.Rooms(listOf(summary(id = "r-2"))), "host-b").orEmpty()
        assertEquals(listOf("host-a" to "r-1", "host-b" to "r-2"), after.map { it.hostId to it.id }.sortedBy { it.first })
    }

    @Test fun aRoomsEventReplacesTheRoomsItOwns() {
        val seeded = RoomMapping.apply(emptyList(), MultibotProtocol.Event.Rooms(listOf(summary(), summary(id = "r-9"))), "host-a").orEmpty()
        val after = RoomMapping.apply(seeded, MultibotProtocol.Event.Rooms(listOf(summary(id = "r-2"))), "host-a").orEmpty()
        assertEquals(listOf("r-2"), after.map { it.id })
        assertEquals(listOf("host-a"), after.map { it.hostId }.distinct())
    }

    @Test fun aRemovedAgentReplyKeepsTheNameItWasSentWith() {
        val reply = RoomMapping.event(message(id = "m-2", seq = 2, kind = "agent", session = "gone-session"))
        assertEquals("HT Product Lead", reply.senderName)
        val lines = roomLines(listOf(reply), emptyList())
        assertEquals("HT Product Lead", lines.single().author?.name)
    }

    @Test fun anAgentReplyWithoutANameStillRendersAsAnAgent() {
        val lines = roomLines(listOf(RoomEvent(1, RoomMapping.REPLY, "Hi", null, id = "m-1")), emptyList())
        assertEquals("Agent", lines.single().author?.name)
    }

    @Test fun createdAndUpdatedRoomsReplaceTheirRow() {
        val seeded = RoomMapping.apply(emptyList(), MultibotProtocol.Event.Rooms(listOf(summary())), "host-a").orEmpty()
        val renamed = summary().copy(name = "Money", updatedAtMs = 9_000)
        val updated = RoomMapping.apply(seeded, MultibotProtocol.Event.RoomUpdated(renamed), "host-a").orEmpty()
        assertEquals(listOf("Money"), updated.map { it.name })
        assertEquals("Money", updated.first().name)

        val created = RoomMapping.apply(updated, MultibotProtocol.Event.RoomCreated(summary(id = "r-2")), "host-a").orEmpty()
        assertEquals(listOf("r-1", "r-2").sorted(), created.map { it.id }.sorted())
    }

    @Test fun aDeletedRoomLeavesTheList() {
        val seeded = RoomMapping.apply(emptyList(), MultibotProtocol.Event.Rooms(listOf(summary())), "host-a").orEmpty()
        val after = RoomMapping.apply(seeded, MultibotProtocol.Event.RoomDeleted("r-1"), "host-a").orEmpty()
        assertTrue(after.isEmpty())
    }

    @Test fun anAppendBumpsThePreviewAndCountOnce() {
        val seeded = RoomMapping.apply(emptyList(), MultibotProtocol.Event.Rooms(listOf(summary())), "host-a").orEmpty()
        val after = RoomMapping.apply(seeded, MultibotProtocol.Event.RoomMessageAppend("r-1", message(id = "m-9", seq = 9, text = "Second question")), "host-a").orEmpty()
        assertEquals("Second question", after.single().lastPreview)
        assertEquals(3, after.single().messageCount)
        assertEquals(5_100L, after.single().updatedAtMs)
    }

    @Test fun anAppendForAnotherRoomLeavesTheListAlone() {
        val seeded = RoomMapping.apply(emptyList(), MultibotProtocol.Event.Rooms(listOf(summary())), "host-a").orEmpty()
        val after = RoomMapping.apply(seeded, MultibotProtocol.Event.RoomMessageAppend("r-9", message()), "host-a").orEmpty()
        assertEquals(seeded, after)
    }

    @Test fun nonRoomEventsLeaveTheRoomListAlone() {
        assertNull(RoomMapping.apply(emptyList(), MultibotProtocol.Event.RoomHistory("r-1", emptyList()), "host-a"))
    }

    @Test fun aRoomNeedsANameAndAtLeastOneChat() {
        assertEquals(RoomDraft.NAME_REQUIRED, RoomDraft.nameError("  "))
        assertNull(RoomDraft.nameError("Launch"))
        assertEquals(RoomDraft.MEMBERS_REQUIRED, RoomDraft.membersError(emptyList()))
        assertNull(RoomDraft.membersError(listOf("s-1")))
        assertTrue(RoomDraft.valid("Launch", listOf("s-1")))
        assertTrue(!RoomDraft.valid("Launch", emptyList()))
        assertTrue(!RoomDraft.valid(" ", listOf("s-1")))
    }

    @Test fun aRenameIsTrimmedAndRefusedWithoutMembers() {
        assertEquals("Money", RoomDraft.renamed("  Money ", listOf("s-1")))
        assertNull(RoomDraft.renamed("   ", listOf("s-1")))
        assertNull(RoomDraft.renamed("Money", emptyList()))
    }

    @Test fun roomsFromEachHostStayDistinctWithTheSameId() {
        val merged = RoomHosts.merge(
            listOf(
                "host-a" to listOf(RoomMapping.summary(summary(), "host-a")),
                "host-b" to listOf(RoomMapping.summary(summary(), "host-b")),
            ),
        )
        assertEquals(listOf("host-a", "host-b"), merged.map { it.hostId }.sorted())
    }

    @Test fun theNewestRoomSortsFirst() {
        val merged = RoomHosts.merge(
            listOf(
                "host-a" to listOf(
                    RoomMapping.summary(summary(id = "r-old", updatedAt = 1_000), "host-a"),
                    RoomMapping.summary(summary(id = "r-new", updatedAt = 9_000), "host-a"),
                ),
            ),
        )
        assertEquals(listOf("r-new", "r-old"), merged.map { it.id })
    }
}
