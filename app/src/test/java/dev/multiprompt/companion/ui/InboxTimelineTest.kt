package dev.multiprompt.companion.ui

import dev.multiprompt.companion.SessionBucket
import dev.multiprompt.companion.account.FAVORITES_SPLIT_ID
import dev.multiprompt.companion.account.FREQUENT_SPLIT_ID
import dev.multiprompt.companion.model.TmuxSession
import dev.multiprompt.companion.room.RoomEntry
import dev.multiprompt.companion.room.RoomMemberEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InboxTimelineTest {
    private fun chat(name: String, activitySeconds: Long) = TmuxSession(
        hostId = "host-1",
        name = name,
        windows = 1,
        attachedClients = 0,
        lastActivityEpochSeconds = activitySeconds,
    )

    private fun room(id: String, name: String, updatedAtMs: Long, preview: String? = null) = RoomEntry(
        id = id,
        name = name,
        updatedAtMs = updatedAtMs,
        members = listOf(RoomMemberEntry("m1", "ht-product-lead", "HT Product Lead", "claude")),
        lastPreview = preview,
        hostId = "host-1",
    )

    private fun labels(rows: List<InboxRow>) = rows.map { row ->
        when (row) {
            is InboxRow.Session -> row.session.name
            is InboxRow.Room -> "room:${row.entry.name}"
        }
    }

    private fun visualOrder(rows: List<InboxRow>, reversed: Boolean): List<InboxRow> =
        if (reversed) rows.asReversed() else rows

    @Test fun roomsSitBetweenChatsByRecencyWhenNewestIsOnTop() {
        val chats = listOf(chat("newest", 900), chat("middle", 500), chat("oldest", 100))
        val rooms = listOf(room("r1", "Yard", 700_000), room("r2", "Garage", 200_000))
        val rows = InboxTimeline.interleaveRooms(chats, rooms, reversed = false)
        val expected = listOf("newest", "room:Yard", "middle", "room:Garage", "oldest")
        assertEquals(expected, labels(rows))
        assertEquals(expected, labels(visualOrder(rows, reversed = false)))
    }

    @Test fun theListStaysNewestFirstWhenNewestRendersAtTheBottom() {
        val chats = listOf(chat("newest", 900), chat("middle", 500), chat("oldest", 100))
        val rooms = listOf(room("r1", "Yard", 700_000), room("r2", "Garage", 200_000))
        val rows = InboxTimeline.interleaveRooms(chats, rooms, reversed = true)
        assertEquals(listOf("newest", "room:Yard", "middle", "room:Garage", "oldest"), labels(rows))
        assertEquals(listOf("oldest", "room:Garage", "middle", "room:Yard", "newest"), labels(visualOrder(rows, reversed = true)))
    }

    @Test fun aThreeHourRoomSitsBetweenFourHourAboveAndOneHourBelowInBothSortOrders() {
        val chats = listOf(chat("chat-1h", 14_400), chat("chat-4h", 3_600))
        val rooms = listOf(room("r1", "Yard", 10_800_000))
        val rows = InboxTimeline.interleaveRooms(chats, rooms, reversed = false)
        val expectedRows = listOf("chat-1h", "room:Yard", "chat-4h")
        assertEquals(expectedRows, labels(rows))
        assertEquals(expectedRows, labels(visualOrder(rows, reversed = false)))
        assertEquals(listOf("chat-4h", "room:Yard", "chat-1h"), labels(visualOrder(rows, reversed = true)))
    }

    @Test fun anOlderRoomNeverSitsAtTheNewestPosition() {
        val chats = listOf(chat("newest", 900), chat("older", 100))
        val rows = InboxTimeline.interleaveRooms(chats, listOf(room("r1", "Yard", 300_000)), reversed = false)
        assertEquals("newest", labels(rows).first())
        assertFalse(rows.first() is InboxRow.Room)
    }

    @Test fun aRoomNewerThanEveryChatTakesTheNewestPosition() {
        val chats = listOf(chat("newest", 900), chat("older", 100))
        val rows = InboxTimeline.interleaveRooms(chats, listOf(room("r1", "Yard", 5_000_000)), reversed = false)
        assertEquals("room:Yard", labels(rows).first())
        assertTrue(rows.first() is InboxRow.Room)
    }

    @Test fun aRoomNewerThanEveryChatSitsAtTheBottomOfTheVisualListWhenNewestIsAtTheBottom() {
        val chats = listOf(chat("newest", 900), chat("older", 100))
        val rows = InboxTimeline.interleaveRooms(chats, listOf(room("r1", "Yard", 5_000_000)), reversed = true)
        assertEquals("room:Yard", labels(rows).first())
        assertEquals("room:Yard", labels(visualOrder(rows, reversed = true)).last())
    }

    @Test fun everyRowKeepsAStableKey() {
        val rows = InboxTimeline.interleaveRooms(
            listOf(chat("alpha", 900)),
            listOf(room("r1", "Yard", 700_000)),
            reversed = false,
        )
        assertEquals(listOf("host-1::alpha", "room:host-1:r1"), rows.map(::inboxRowKey))
    }

    @Test fun roomsShowOnlyInTheAllSplitOfTheOpenBucket() {
        assertTrue(InboxTimeline.showsRooms(SessionBucket.OPEN, null, unreadOnly = false, searching = false))
        assertFalse(InboxTimeline.showsRooms(SessionBucket.OPEN, "workspace-1", unreadOnly = false, searching = false))
        assertFalse(InboxTimeline.showsRooms(SessionBucket.OPEN, FAVORITES_SPLIT_ID, unreadOnly = false, searching = false))
        assertFalse(InboxTimeline.showsRooms(SessionBucket.OPEN, FREQUENT_SPLIT_ID, unreadOnly = false, searching = false))
        assertTrue(InboxTimeline.showsRooms(SessionBucket.OPEN, "workspace-1", unreadOnly = false, searching = true))
    }

    @Test fun roomsStayOutOfDoneHibernateAndDissolvedBuckets() {
        listOf(SessionBucket.WAITING, SessionBucket.ARCHIVE, SessionBucket.DISSOLVED).forEach { bucket ->
            assertFalse(bucket.name, InboxTimeline.showsRooms(bucket, null, unreadOnly = false, searching = false))
            assertFalse(bucket.name, InboxTimeline.showsRooms(bucket, null, unreadOnly = false, searching = true))
        }
    }

    @Test fun unreadOnlyHidesRoomsUntilTheyTrackUnread() {
        assertFalse(InboxTimeline.showsRooms(SessionBucket.OPEN, null, unreadOnly = true, searching = false))
        assertFalse(InboxTimeline.showsRooms(SessionBucket.OPEN, null, unreadOnly = true, searching = true))
    }

    @Test fun searchMatchesRoomNameMemberOrPreview() {
        val entry = room("r1", "Launch room", 1, preview = "Mock is ready")
        assertTrue(InboxTimeline.matchesQuery(entry, "launch"))
        assertTrue(InboxTimeline.matchesQuery(entry, "PRODUCT LEAD"))
        assertTrue(InboxTimeline.matchesQuery(entry, "ht-product-lead"))
        assertTrue(InboxTimeline.matchesQuery(entry, "mock is"))
        assertFalse(InboxTimeline.matchesQuery(entry, "garage"))
    }

    @Test fun visibleRoomsFiltersBySplitAndQuery() {
        val rooms = listOf(room("r1", "Launch room", 1, preview = "Mock is ready"), room("r2", "Garage", 2))
        assertEquals(
            listOf("r1"),
            InboxTimeline.visibleRooms(rooms, SessionBucket.OPEN, null, unreadOnly = false, searching = true, query = "launch").map { it.id },
        )
        assertEquals(
            rooms,
            InboxTimeline.visibleRooms(rooms, SessionBucket.OPEN, null, unreadOnly = false, searching = false, query = ""),
        )
        assertEquals(
            emptyList<RoomEntry>(),
            InboxTimeline.visibleRooms(rooms, SessionBucket.OPEN, "workspace-1", unreadOnly = false, searching = false, query = ""),
        )
    }

    @Test fun roomsJoinTheUnnamedSessionGroupInBothSortOrders() {
        val groups = listOf(
            SessionGroup("Recents", listOf(chat("newest", 900), chat("older", 100))),
            SessionGroup("Ops", listOf(chat("ops", 400))),
        )
        val rooms = listOf(room("r1", "Yard", 700_000))
        val merged = InboxTimeline.interleaveGroups(groups, rooms, reversed = false)
        assertEquals(listOf("newest", "room:Yard", "older"), merged.first().items.map { row ->
            when (row) {
                is InboxRow.Session -> row.session.name
                is InboxRow.Room -> "room:${row.entry.name}"
            }
        })
        assertEquals(listOf("ops"), merged.last().items.map { (it as InboxRow.Session).session.name })
    }

    @Test fun groupsStayNewestFirstWhenNewestRendersAtTheBottom() {
        val groups = listOf(SessionGroup("Recents", listOf(chat("newest", 900), chat("older", 100))))
        val merged = InboxTimeline.interleaveGroups(groups, listOf(room("r1", "Yard", 700_000)), reversed = true)
        assertEquals(listOf("newest", "room:Yard", "older"), merged.first().items.map { row ->
            when (row) {
                is InboxRow.Session -> row.session.name
                is InboxRow.Room -> "room:${row.entry.name}"
            }
        })
    }

    @Test fun pinnedSectionsKeepTheRoomsOut() {
        val groups = listOf(
            SessionGroup("Pinned", listOf(chat("pinned", 900)), pinned = true),
            SessionGroup<TmuxSession>(null, listOf(chat("newest", 800), chat("older", 100))),
        )
        val merged = InboxTimeline.interleaveGroups(groups, listOf(room("r1", "Yard", 700_000)), reversed = false)
        assertEquals(listOf("pinned"), merged.first().items.map { (it as InboxRow.Session).session.name })
        assertEquals(3, merged.last().items.size)
    }
}
