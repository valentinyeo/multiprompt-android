package dev.multiprompt.companion.data

import dev.multiprompt.companion.account.FAVORITES_SPLIT_ID
import dev.multiprompt.companion.account.FREQUENT_SPLIT_ID
import dev.multiprompt.companion.account.PROACTIVE_WORKSPACE_ID
import dev.multiprompt.companion.model.MultibotProactiveConfig
import dev.multiprompt.companion.model.TmuxSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InboxSplitFilterTest {
    private fun session(name: String, hibernated: Boolean = false) = TmuxSession(
        hostId = "host",
        name = name,
        windows = 1,
        attachedClients = 0,
        lastActivityEpochSeconds = 10,
        multibotSessionId = name,
        multibotArchived = hibernated,
    )

    private fun key(session: TmuxSession) = SessionReadStore.key(session.hostId, session.name)

    private fun count(
        sessions: List<TmuxSession>,
        splitId: String?,
        archivedKeys: Set<String> = emptySet(),
        muted: Set<TmuxSession> = emptySet(),
        hibernatedKeys: Set<String> = emptySet(),
    ) = InboxSplitFilter.activeSessionCount(
        sessions = sessions,
        splitId = splitId,
        archivedKeys = archivedKeys,
        sessionWorkspaceIds = sessions.associate { key(it) to if (it.name.startsWith("mobile")) "Mobile" else "Other" },
        isMuted = { it in muted },
        hibernatedKeys = hibernatedKeys,
    )

    @Test
    fun chatHibernatedOnDesktopCountsAsZeroUntilWoken() {
        val desktopHibernated = session("mobile-desktop-hibernated")
        val active = session("mobile-active")
        val sessions = listOf(desktopHibernated, active)
        val hibernatedKeys = setOf(key(desktopHibernated))
        assertEquals(1, count(sessions, "Mobile", hibernatedKeys = hibernatedKeys))
        assertEquals(1, count(sessions, null, hibernatedKeys = hibernatedKeys))
        assertEquals(0, count(listOf(desktopHibernated), "Mobile", hibernatedKeys = hibernatedKeys))
        assertEquals(2, count(sessions, "Mobile"))
    }

    @Test
    fun activeUnmutedChatCountsTowardItsWorkspaceAndAll() {
        val active = session("mobile-active")
        val other = session("other-active")
        assertEquals(1, count(listOf(active, other), "Mobile"))
        assertEquals(1, count(listOf(active, other), "Other"))
        assertEquals(2, count(listOf(active, other), null))
    }

    @Test
    fun doneHibernatedAndMutedChatsCountAsZeroForTheirWorkspaceAndAll() {
        val done = session("mobile-done")
        val hibernated = session("mobile-hibernated", hibernated = true)
        val muted = session("mobile-muted")
        val sessions = listOf(done, hibernated, muted)
        assertEquals(0, count(sessions, "Mobile", archivedKeys = setOf(key(done)), muted = setOf(muted)))
        assertEquals(0, count(sessions, null, archivedKeys = setOf(key(done)), muted = setOf(muted)))
    }

    @Test
    fun workspaceWithOnlyDoneAndHibernatedChatsReportsZero() {
        val done = session("mobile-done")
        val hibernated = session("mobile-hibernated", hibernated = true)
        val active = session("other-active")
        val sessions = listOf(done, hibernated, active)
        val archivedKeys = setOf(key(done))
        assertEquals(0, count(sessions, "Mobile", archivedKeys))
        assertEquals(1, count(sessions, "Other", archivedKeys))
        assertEquals(1, count(sessions, null, archivedKeys))
    }

    @Test
    fun favoritesSplitHidesUnstarredChatsUntilASearchStarts() {
        assertTrue(InboxSplitFilter.accepts(FAVORITES_SPLIT_ID, "Other", searching = false, favorite = true))
        assertFalse(InboxSplitFilter.accepts(FAVORITES_SPLIT_ID, "Other", searching = false, favorite = false))
        assertTrue(InboxSplitFilter.accepts(FAVORITES_SPLIT_ID, "Other", searching = true, favorite = false))
    }

    @Test
    fun frequentSplitKeepsEveryChatAndSearchIgnoresFrequency() {
        assertTrue(InboxSplitFilter.accepts(FREQUENT_SPLIT_ID, "Other", searching = false, favorite = false))
        assertTrue(InboxSplitFilter.accepts(FREQUENT_SPLIT_ID, "Other", searching = true, favorite = false))
    }

    @Test
    fun workspaceSplitHidesOtherWorkspacesUntilASearchStarts() {
        assertTrue(InboxSplitFilter.accepts("Mobile", "Mobile", searching = false, favorite = false))
        assertFalse(InboxSplitFilter.accepts("Mobile", "Other", searching = false, favorite = false))
        assertTrue(InboxSplitFilter.accepts("Mobile", "Other", searching = true, favorite = false))
    }

    @Test
    fun allSplitKeepsEveryChat() {
        assertTrue(InboxSplitFilter.accepts(null, null, searching = false, favorite = false))
        assertTrue(InboxSplitFilter.accepts(null, "Other", searching = false, favorite = false))
    }

    @Test
    fun searchingFindsAMultibotChatOutsideTheOpenSplit() {
        assertFalse(InboxSplitFilter.accepts(FAVORITES_SPLIT_ID, "Other", searching = false, favorite = false))
        assertTrue(InboxSplitFilter.accepts(FAVORITES_SPLIT_ID, null, searching = true, favorite = false))
        assertFalse(InboxSplitFilter.accepts("Mobile", "Other", searching = false, favorite = false))
        assertTrue(InboxSplitFilter.accepts("Mobile", null, searching = true, favorite = false))
    }

    @Test
    fun proactiveSplitShowsOnlyChatsWithProactiveModeOn() {
        val on = session("mobile-on").copy(multibotProactive = MultibotProactiveConfig(true, 30))
        val off = session("mobile-off").copy(multibotProactive = MultibotProactiveConfig(false, 30))
        val never = session("other-never")
        assertEquals(1, count(listOf(on, off, never), PROACTIVE_WORKSPACE_ID))
        assertEquals(0, count(listOf(off, never), PROACTIVE_WORKSPACE_ID))
        assertEquals(3, count(listOf(on, off, never), null))
        assertTrue(InboxSplitFilter.accepts(PROACTIVE_WORKSPACE_ID, "Other", searching = false, favorite = false, proactive = true))
        assertFalse(InboxSplitFilter.accepts(PROACTIVE_WORKSPACE_ID, "Other", searching = false, favorite = true, proactive = false))
        assertTrue(InboxSplitFilter.accepts(PROACTIVE_WORKSPACE_ID, "Other", searching = true, favorite = false, proactive = false))
    }
}
