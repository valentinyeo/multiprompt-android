package dev.multiprompt.companion.ui

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

object FavoriteMarker {
    const val BOOKMARK_DP: Int = 14
}

object RowDotRule {
    fun showsUnreadDot(unread: Boolean): Boolean = unread

    fun showsBookmark(favorite: Boolean, inFavoritesView: Boolean): Boolean =
        favorite && !inFavoritesView
}

@Composable
fun FavoriteBookmark(modifier: Modifier = Modifier) {
    Icon(
        Icons.Outlined.Bookmark,
        null,
        modifier.size(FavoriteMarker.BOOKMARK_DP.dp),
        tint = Kit.TextMuted,
    )
}
