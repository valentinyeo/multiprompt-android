package dev.multiprompt.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.multiprompt.companion.reader.RepoFaviconCache
import java.io.File

internal val LocalRepoFavicons = staticCompositionLocalOf<Map<String, String>> { emptyMap() }

internal val LocalSessionRepoFavicons = staticCompositionLocalOf<Map<String, String>> { emptyMap() }

@Composable
internal fun RepoFaviconImage(path: String, size: Dp, modifier: Modifier = Modifier) {
    val day = LocalSunlight.current
    val tile = day && remember(path) { RepoFaviconCache.needsDayTile(path) }
    Box(
        modifier
            .size(size)
            .then(if (tile) Modifier.background(AlabasterFaviconTile, RoundedCornerShape(4.dp)) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = File(path),
            contentDescription = null,
            modifier = Modifier.size(if (tile) size * 0.75f else size).clip(RoundedCornerShape(4.dp)),
            contentScale = ContentScale.Fit,
        )
    }
}
