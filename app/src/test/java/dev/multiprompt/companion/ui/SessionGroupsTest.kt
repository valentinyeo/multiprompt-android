package dev.multiprompt.companion.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class SessionGroupsTest {
    private val groups = mapOf("r1" to "Runners", "lead" to null, "r2" to "Runners", "d1" to "Design", "x" to "")

    @Test fun ungroupedChatsComeFirstThenEachGroupInListOrder() {
        val split = SessionGroups.split(listOf("r1", "lead", "r2", "d1", "x")) { groups[it] }
        assertEquals(
            listOf(SessionGroup(null, listOf("lead", "x")), SessionGroup("Runners", listOf("r1", "r2")), SessionGroup("Design", listOf("d1"))),
            split,
        )
    }

    @Test fun noGroupsKeepsOneFlatList() {
        assertEquals(listOf(SessionGroup(null, listOf("a", "b"))), SessionGroups.split(listOf("a", "b")) { null })
        assertEquals(emptyList<SessionGroup<String>>(), SessionGroups.split(emptyList<String>()) { null })
    }

    @Test fun recentsHeadingAppearsOnLooseChatsOnlyWhenNamedGroupsExist() {
        val withGroups = SessionGroups.split(listOf("r1", "lead", "d1")) { groups[it] }
        assertEquals(listOf("Recents", "Runners", "Design"), withGroups.map { SessionGroups.heading(it, withGroups) })
        val flat = SessionGroups.split(listOf("a", "b")) { null }
        assertEquals(listOf(null), flat.map { SessionGroups.heading(it, flat) })
    }

    @Test fun groupOrderPutsListedGroupsFirstInThatOrderAndKeepsTheRestAfterThem() {
        val items = listOf("a", "b", "c", "d", "e")
        val of = mapOf("a" to "Design", "b" to "Runners", "c" to "Product", "d" to "Hypertask", "e" to null)
        val split = SessionGroups.split(items, listOf("Hypertask", "Missing", "Runners")) { of[it] }
        assertEquals(
            listOf(
                SessionGroup(null, listOf("e")), SessionGroup("Hypertask", listOf("d")), SessionGroup("Runners", listOf("b")),
                SessionGroup("Design", listOf("a")), SessionGroup("Product", listOf("c")),
            ),
            split,
        )
    }

    @Test fun absentOrEmptyGroupOrderKeepsListOrder() {
        val of = mapOf("a" to "Z", "b" to "A")
        val expected = listOf(SessionGroup("Z", listOf("a")), SessionGroup("A", listOf("b")))
        assertEquals(expected, SessionGroups.split(listOf("a", "b"), null) { of[it] })
        assertEquals(expected, SessionGroups.split(listOf("a", "b"), emptyList()) { of[it] })
    }

    @Test fun pinnedChatIsFirstInTheWholeListWhenChatsAreGrouped() {
        val of = mapOf("a" to "Design", "b" to "Runners", "c" to "Design", "d" to null)
        val groups = SessionGroups.split(listOf("a", "b", "c", "d"), listOf("Runners", "Design")) { of[it] }
        assertEquals(
            listOf(SessionGroup(null, listOf("d")), SessionGroup("Runners", listOf("b")), SessionGroup("Design", listOf("a", "c"))),
            groups,
        )

        val pinned = SessionGroups.withPinned(groups, listOf("c"), atEnd = false)
        assertEquals(
            listOf(
                SessionGroup("Pinned", listOf("c"), pinned = true), SessionGroup(null, listOf("d")),
                SessionGroup("Runners", listOf("b")), SessionGroup("Design", listOf("a")),
            ),
            pinned,
        )
        assertEquals(listOf<String?>("Pinned", "Recents", "Runners", "Design"), pinned.map { SessionGroups.heading(it, pinned) })
    }

    @Test fun pinnedChatLeavesItsGroupAndAnEmptiedGroupDisappears() {
        val of = mapOf("a" to "Runners", "b" to "Runners", "c" to "Design")
        val groups = SessionGroups.split(listOf("a", "b", "c"), null) { of[it] }

        assertEquals(
            listOf(SessionGroup("Pinned", listOf("c"), pinned = true), SessionGroup("Runners", listOf("a", "b"))),
            SessionGroups.withPinned(groups, listOf("c"), atEnd = false),
        )
    }

    @Test fun pinnedGroupGoesLastSoAReversedListShowsItFirst() {
        val of = mapOf("a" to "Design", "b" to "Runners", "c" to "Design")
        val groups = SessionGroups.split(listOf("a", "b", "c"), null) { of[it] }

        assertEquals(
            listOf(SessionGroup("Design", listOf("c")), SessionGroup("Runners", listOf("b")), SessionGroup("Pinned", listOf("a"), pinned = true)),
            SessionGroups.withPinned(groups, listOf("a"), atEnd = true),
        )
    }

    @Test fun realGroupNamedPinnedNeverSharesTheSyntheticSectionKey() {
        val groups = SessionGroups.split(listOf("a", "b"), null) { "Pinned" }
        val pinned = SessionGroups.withPinned(groups, listOf("b"), atEnd = false)

        assertEquals(listOf("pinned-section", "group:Pinned"), pinned.map { SessionGroups.key(it) })
        assertEquals(2, pinned.map { SessionGroups.key(it) }.distinct().size)
        assertEquals(listOf("recents", "group:Design"), SessionGroups.split(listOf("a", "b"), null) { mapOf("a" to "Design")[it] }.map { SessionGroups.key(it) })
        assertEquals(listOf("pinned-section"), SessionGroups.withPinned(groups, listOf("a", "b"), atEnd = true).map { SessionGroups.key(it) })
    }

    @Test fun onlyRealNamedGroupsOfferTheRenameSheet() {
        val groups = SessionGroups.split(listOf("a", "b"), null) { "Pinned" }
        val pinned = SessionGroups.withPinned(groups, listOf("b"), atEnd = false)

        assertEquals(listOf(null, "Pinned"), pinned.map { SessionGroups.renameTarget(it) })
        assertEquals(listOf(null), SessionGroups.split(listOf("a"), null) { null }.map { SessionGroups.renameTarget(it) })
    }

    @Test fun anUngroupedListKeepsPinsInPlaceWithoutAPinnedHeading() {
        val groups = SessionGroups.split(listOf("c", "a", "b")) { null }
        val pinned = SessionGroups.withPinned(groups, listOf("c"), atEnd = false)

        assertEquals(groups, pinned)
        assertEquals(listOf<String?>(null), pinned.map { SessionGroups.heading(it, pinned) })
    }

    @Test fun noPinnedChatsLeavesTheGroupsUntouched() {
        val groups = SessionGroups.split(listOf("a", "b")) { mapOf("a" to "Design")[it] }

        assertEquals(groups, SessionGroups.withPinned(groups, emptyList(), atEnd = false))
        assertEquals(groups, SessionGroups.withPinned(groups, emptyList(), atEnd = true))
    }

    @Test fun aSectionCollapsesOnlyWhileItsHeadingIsShown() {
        val withGroups = SessionGroups.split(listOf("r1", "lead", "d1")) { groups[it] }
        val keys = setOf("recents", "group:Runners")
        assertEquals(listOf(true, true, false), withGroups.map { SessionGroups.collapsed(it, withGroups, keys) })
        val flat = SessionGroups.split(listOf("a", "b")) { null }
        assertEquals(listOf(false), flat.map { SessionGroups.collapsed(it, flat, keys) })
    }

    @Test fun toggleAddsThenRemovesOneSectionKey() {
        val once = SessionGroups.toggle(setOf("recents"), SessionGroups.PINNED_KEY)
        assertEquals(setOf("recents", SessionGroups.PINNED_KEY), once)
        assertEquals(setOf("recents"), SessionGroups.toggle(once, SessionGroups.PINNED_KEY))
    }

    private fun sections(showGroups: Boolean, pinned: List<String> = emptyList(), atEnd: Boolean = false) =
        SessionGroups.sections(listOf("r1", "lead", "r2", "d1"), pinned, listOf("Design", "Runners"), showGroups, atEnd) { groups[it] }

    @Test fun hiddenGroupsWithoutPinsAreOneFlatListThatNothingCollapses() {
        val flat = sections(showGroups = false)

        assertEquals(listOf(SessionGroup(null, listOf("r1", "lead", "r2", "d1"))), flat)
        assertEquals(listOf<String?>(null), flat.map { SessionGroups.heading(it, flat) })
        val keys = setOf(SessionGroups.RECENTS_KEY, SessionGroups.PINNED_KEY, "group:Runners", "group:Design")
        assertEquals(listOf(false), flat.map { SessionGroups.collapsed(it, flat, keys) })
        assertEquals(
            emptyList<SessionGroup<String>>(),
            SessionGroups.sections(emptyList<String>(), emptyList(), null, showGroups = false, atEnd = false) { null },
        )
    }

    @Test fun hiddenGroupsKeepPinnedApartFromRecentsAndComeBackWhenShown() {
        val flat = sections(showGroups = false, pinned = listOf("r2"))

        assertEquals(
            listOf(SessionGroup("Pinned", listOf("r2"), pinned = true), SessionGroup(null, listOf("r1", "lead", "d1"))),
            flat,
        )
        assertEquals(listOf<String?>("Pinned", "Recents"), flat.map { SessionGroups.heading(it, flat) })
        assertEquals(listOf<String?>(null, null), flat.map { SessionGroups.renameTarget(it) })
        assertEquals(listOf(false, false), flat.map { SessionGroups.collapsed(it, flat, setOf("group:Runners", "group:Design")) })
        assertEquals(flat.reversed(), sections(showGroups = false, pinned = listOf("r2"), atEnd = true))

        val shown = sections(showGroups = true, pinned = listOf("r2"))
        assertEquals(listOf<String?>("Pinned", "Recents", "Design", "Runners"), shown.map { SessionGroups.heading(it, shown) })
        assertEquals(listOf(listOf("r2"), listOf("lead"), listOf("d1"), listOf("r1")), shown.map { it.items })
    }

    @Test fun aForcedPinnedHeadingShowsWithoutNamedGroups() {
        fun shown(pinned: List<String>, showGroups: Boolean, atEnd: Boolean = false) = SessionGroups.sections(
            listOf("a", "b", "c"), pinned, null, showGroups, atEnd, alwaysHeadPinned = true,
        ) { null }
        val pinned = SessionGroup("Pinned", listOf("c"), pinned = true)
        val rest = SessionGroup<String>(null, listOf("a", "b"))
        listOf(true, false).forEach { showGroups ->
            assertEquals(listOf(pinned, rest), shown(listOf("c"), showGroups))
            assertEquals(listOf(rest, pinned), shown(listOf("c"), showGroups, atEnd = true))
            assertEquals(listOf(SessionGroup<String>(null, listOf("a", "b", "c"))), shown(emptyList(), showGroups))
        }
    }
}
