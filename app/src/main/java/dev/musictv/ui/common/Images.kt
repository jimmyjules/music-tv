package dev.musictv.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.tv.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import dev.musictv.ui.theme.MusicColors

private val sizeSuffix = Regex("=(w\\d+-h\\d+|s\\d+)[^/]*$")

/**
 * Returns a thumbnail URL sized to roughly [px] pixels so Fire TV never decodes huge bitmaps.
 * googleusercontent / ggpht URLs accept `=wN-hN` suffixes; i.ytimg.com URLs use fixed names.
 */
fun thumbUrl(url: String?, px: Int): String? {
    if (url.isNullOrBlank()) return null
    val u = if (url.startsWith("//")) "https:$url" else url
    return when {
        u.contains("googleusercontent.com") || u.contains("ggpht.com") -> {
            if (sizeSuffix.containsMatchIn(u)) u.replace(sizeSuffix, "=w$px-h$px-l90-rj")
            else if (!u.substringAfterLast('/').contains('=')) "$u=w$px-h$px-l90-rj"
            else u
        }
        u.contains("i.ytimg.com") -> when {
            px <= 120 -> u.replace(Regex("/(maxresdefault|sddefault|hqdefault|mqdefault)\\.jpg"), "/default.jpg")
            px <= 320 -> u.replace(Regex("/(maxresdefault|sddefault)\\.jpg"), "/mqdefault.jpg")
            else -> u.replace("/maxresdefault.jpg", "/hqdefault.jpg")
        }
        else -> u
    }
}

/** Square-ish artwork with placeholder, sized request. [size] is used to pick the requested pixel size. */
@Composable
fun Artwork(
    url: String?,
    size: Dp,
    modifier: Modifier = Modifier,
    shape: Shape? = null,
    contentScale: ContentScale = ContentScale.Crop,
) {
    val px = with(LocalDensity.current) { size.roundToPx() }.coerceIn(48, 720)
    val ctx = LocalContext.current
    val model = thumbUrl(url, px)
    val m = (if (shape != null) modifier.clip(shape) else modifier).background(MusicColors.SurfaceVariant)
    if (model == null) {
        Box(m, contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.MusicNote, contentDescription = null, tint = MusicColors.OnSurfaceDim)
        }
    } else {
        AsyncImage(
            model = ImageRequest.Builder(ctx).data(model).size(px, px).crossfade(true).build(),
            contentDescription = null,
            contentScale = contentScale,
            modifier = m,
        )
    }
}

/** Very cheap "blurred" background: a tiny thumbnail upscaled (bilinear filtering does the blur) and dimmed. */
@Composable
fun BlurredBackdrop(url: String?, modifier: Modifier = Modifier, dim: Float = 0.72f) {
    val ctx = LocalContext.current
    Box(modifier.background(MusicColors.Background)) {
        val model = thumbUrl(url, 24)
        if (model != null) {
            AsyncImage(
                model = ImageRequest.Builder(ctx).data(model).size(24, 24).crossfade(true).build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
        }
        Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = dim)))
    }
}
