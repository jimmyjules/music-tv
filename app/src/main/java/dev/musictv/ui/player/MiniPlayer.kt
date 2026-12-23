package dev.musictv.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.IconButton
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import dev.musictv.AppGraph
import dev.musictv.R
import dev.musictv.ui.common.Artwork
import dev.musictv.ui.theme.FocusBorder
import dev.musictv.ui.theme.MusicColors

/** Bottom bar shown on all screens while something is loaded in the player. */
@Composable
fun MiniPlayer(onOpen: () -> Unit) {
    val player = AppGraph.get(LocalContext.current).player
    val st by rememberPlayerStateWithoutPosition(player)
    val position = rememberPlayerPosition(player)
    val np = st.nowPlaying ?: return
    Row(
        Modifier
            .fillMaxWidth()
            .height(76.dp)
            .background(MusicColors.Surface)
            .padding(horizontal = 24.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            onClick = onOpen,
            modifier = Modifier.weight(1f).fillMaxHeight(),
            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(8.dp)),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.0f),
            border = ClickableSurfaceDefaults.border(focusedBorder = FocusBorder),
            colors = ClickableSurfaceDefaults.colors(containerColor = Color.Transparent, focusedContainerColor = MusicColors.SurfaceVariant),
        ) {
            Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Artwork(np.artworkUrl, 52.dp, Modifier.size(52.dp), shape = RoundedCornerShape(4.dp))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(np.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(np.artist, style = MaterialTheme.typography.bodyMedium, color = MusicColors.OnSurfaceDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(4.dp))
                    val duration = st.durationMs.takeIf { it > 0 } ?: np.durationMs
                    ProgressLine({ fraction(position.value, duration) }, Modifier.fillMaxWidth().height(3.dp))
                }
                Spacer(Modifier.width(16.dp))
                Text(stringResource(R.string.open_now_playing), style = MaterialTheme.typography.bodySmall, color = MusicColors.OnSurfaceDim)
            }
        }
        Spacer(Modifier.width(12.dp))
        IconButton(onClick = { player.togglePlayPause() }) {
            Icon(if (st.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, contentDescription = stringResource(R.string.play_pause))
        }
        IconButton(onClick = { player.next() }) {
            Icon(Icons.Filled.SkipNext, contentDescription = stringResource(R.string.next))
        }
    }
}

fun fraction(positionMs: Long, durationMs: Long): Float =
    if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f

/**
 * Thin non-focusable progress line. [progress] (0..1) is only read while drawing, so position ticks redraw the
 * line without recomposing anything.
 */
@Composable
fun ProgressLine(progress: () -> Float, modifier: Modifier = Modifier, color: Color = MusicColors.Accent) {
    Box(
        modifier
            .background(Color.White.copy(alpha = 0.2f), RoundedCornerShape(2.dp))
            .drawBehind {
                val w = size.width * progress().coerceIn(0f, 1f)
                if (w > 0f) drawRoundRect(color, size = Size(w, size.height), cornerRadius = CornerRadius(2.dp.toPx()))
            },
    )
}
