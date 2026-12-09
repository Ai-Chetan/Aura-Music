package com.aura.music.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.aura.music.ui.theme.GradientCyan
import com.aura.music.ui.theme.GradientBlue
import java.io.File

/**
 * Rounded album art with a blue→cyan gradient placeholder and thin border.
 * Supports both content:// / file paths and remote URLs.
 *
 * Perf notes (this sits in every scrolling row):
 * - The Coil request is sized to the *displayed* dp size, so a 56dp row
 *   decodes a ~168px bitmap instead of the full-resolution thumbnail, and
 *   each size buckets into its own memory-cache entry (fast re-scroll,
 *   no giant bitmaps pinning the cache).
 * - Remote YouTube thumbnails are downgraded (maxres → hq) for small art —
 *   far fewer network bytes, visually identical at row size.
 * - No `File.exists()` on the composition thread: Coil opens the file
 *   itself and reports failure through `onError`.
 * - No shadow by default: an elevation shadow per row forced extra
 *   offscreen rendering while scrolling. Only the large player art opts in.
 */
@Composable
fun AlbumArt(
    thumbnailPath: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    size: Dp = 56.dp,
    cornerRadius: Dp = 12.dp,
    elevated: Boolean = false,
    crossfadeMs: Int = 0
) {
    val shape = RoundedCornerShape(cornerRadius)
    val density = LocalDensity.current
    val sizePx = remember(size, density) {
        with(density) { size.roundToPx() }.coerceIn(48, 1200)
    }
    // One request object per (path, size): Coil keys its memory cache on the
    // request, so the 56dp row, 88dp hero and 264dp player copies of the same
    // cover coexist without re-decoding each other's sizes.
    val context = LocalContext.current
    val request = remember(context, thumbnailPath, sizePx, crossfadeMs) {
        val path = thumbnailPath?.takeIf { it.isNotBlank() } ?: return@remember null
        val model: Any = when {
            path.startsWith("http") -> smallArtUrl(path, size)
            path.startsWith("content://") || path.startsWith("file://") -> path
            else -> File(path)
        }
        ImageRequest.Builder(context)
            .data(model)
            .size(sizePx, sizePx)
            .crossfade(crossfadeMs)
            .build()
    }

    val gradient = remember {
        Brush.linearGradient(
            colors = listOf(
                GradientBlue.copy(alpha = 0.8f),
                GradientCyan.copy(alpha = 0.45f)
            )
        )
    }

    Box(
        modifier = modifier
            .size(size)
            .then(
                if (elevated) Modifier.shadow(elevation = 8.dp, shape = shape, clip = false)
                else Modifier
            )
            .clip(shape)
            .background(brush = gradient)
            .border(
                width = 1.dp,
                color = Color.White.copy(alpha = 0.1f),
                shape = shape
            ),
        contentAlignment = Alignment.Center
    ) {
        var loadFailed by remember(thumbnailPath) { mutableStateOf(false) }
        if (request != null && !loadFailed) {
            AsyncImage(
                model = request,
                contentDescription = contentDescription,
                modifier = Modifier.matchParentSize(),
                contentScale = ContentScale.Crop,
                // Remote art blocked by Data Saver (or any failure) falls
                // back to the note glyph instead of an empty box.
                onError = { loadFailed = true }
            )
        } else {
            Icon(
                imageVector = AppIcons.MusicNote,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.9f),
                modifier = Modifier.size(size * 0.45f)
            )
        }
    }
}

/**
 * For small displays, ask YouTube for a lighter thumbnail rendition of the
 * same image. `maxresdefault` (1280px) is pure waste at 56dp; `hqdefault`
 * (480px) covers anything up to ~160dp on a 3x screen.
 */
internal fun smallArtUrl(url: String, size: Dp): String {
    if (size > 160.dp) return url
    return when {
        url.contains("maxresdefault") -> url.replace("maxresdefault", "hqdefault")
        url.contains("sddefault") && size <= 96.dp -> url.replace("sddefault", "hqdefault")
        else -> url
    }
}
