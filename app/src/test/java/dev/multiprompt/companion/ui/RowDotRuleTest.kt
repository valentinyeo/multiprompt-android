package dev.multiprompt.companion.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RowDotRuleTest {
    @Test
    fun unreadShowsTheQuietBlueDot() {
        for (favorite in listOf(false, true)) {
            assertTrue(RowDotRule.showsUnreadDot(unread = true))
            assertEquals(false, RowDotRule.showsUnreadDot(unread = false))
        }
    }

    @Test
    fun theBookmarkStaysVisibleNextToTheUnreadDot() {
        for (unread in listOf(false, true)) {
            assertTrue(
                "favorite=$unread must keep its bookmark beside the unread dot",
                RowDotRule.showsBookmark(favorite = true, inFavoritesView = false),
            )
            assertEquals(false, RowDotRule.showsBookmark(favorite = false, inFavoritesView = false))
        }
    }

    @Test
    fun favoritesViewHidesTheBookmarkBecauseEveryRowIsAlreadyOne() {
        for (unread in listOf(false, true)) {
            assertEquals(false, RowDotRule.showsBookmark(favorite = true, inFavoritesView = true))
            assertEquals(false, RowDotRule.showsBookmark(favorite = false, inFavoritesView = true))
        }
    }

    @Test
    fun unreadAndBookmarkAreIndependent() {
        for (unread in listOf(false, true)) {
            for (favorite in listOf(false, true)) {
                for (inFavoritesView in listOf(false, true)) {
                    assertEquals(unread, RowDotRule.showsUnreadDot(unread))
                    assertEquals(favorite && !inFavoritesView, RowDotRule.showsBookmark(favorite, inFavoritesView))
                }
            }
        }
    }
}
