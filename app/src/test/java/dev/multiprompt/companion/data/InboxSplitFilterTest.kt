package dev.multiprompt.companion.data

import dev.multiprompt.companion.account.FAVORITES_SPLIT_ID
import dev.multiprompt.companion.account.FREQUENT_SPLIT_ID
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InboxSplitFilterTest {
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
}
