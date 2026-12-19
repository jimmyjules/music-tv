package dev.musictv.ui.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import dev.musictv.R
import dev.musictv.ui.common.Artwork
import dev.musictv.ui.common.ScreenFocus
import dev.musictv.ui.common.restorableFocus
import dev.musictv.ui.theme.Dims
import dev.musictv.ui.theme.MusicColors

/** Header of album / artist / playlist pages: artwork, texts and Play / Shuffle / Radio. */
@Composable
fun DetailHeader(
    sf: ScreenFocus,
    artwork: String?,
    title: String,
    subtitle: String?,
    meta: String?,
    description: String?,
    round: Boolean = false,
    onPlay: (() -> Unit)?,
    onShuffle: (() -> Unit)?,
    onRadio: (() -> Unit)?,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Dims.ScreenPaddingH, vertical = Dims.ScreenPaddingV),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(artwork, 220.dp, Modifier.size(220.dp), shape = if (round) CircleShape else RoundedCornerShape(10.dp))
        Spacer(Modifier.width(32.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(subtitle, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (!meta.isNullOrBlank()) {
                Text(meta, style = MaterialTheme.typography.bodyMedium, color = MusicColors.OnSurfaceDim, maxLines = 1)
            }
            if (!description.isNullOrBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(description, style = MaterialTheme.typography.bodyMedium, color = MusicColors.OnSurfaceDim, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.focusRestorer()) {
                var first = true
                if (onPlay != null) {
                    HeaderButton(Icons.Filled.PlayArrow, stringResource(R.string.action_play), onPlay, primary = true, Modifier.restorableFocus(sf, "btn/play", isDefault = first))
                    first = false
                }
                if (onShuffle != null) {
                    HeaderButton(Icons.Filled.Shuffle, stringResource(R.string.action_shuffle), onShuffle, primary = false, Modifier.restorableFocus(sf, "btn/shuffle", isDefault = first))
                    first = false
                }
                if (onRadio != null) {
                    HeaderButton(Icons.Filled.Radio, stringResource(R.string.action_radio), onRadio, primary = false, Modifier.restorableFocus(sf, "btn/radio", isDefault = first))
                }
            }
        }
    }
}

@Composable
private fun HeaderButton(icon: ImageVector, label: String, onClick: () -> Unit, primary: Boolean, modifier: Modifier) {
    val content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
        Icon(icon, null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(label)
    }
    if (primary) {
        Button(
            onClick = onClick,
            modifier = modifier,
            colors = ButtonDefaults.colors(
                containerColor = MusicColors.Accent,
                contentColor = androidx.compose.ui.graphics.Color.White,
                focusedContainerColor = androidx.compose.ui.graphics.Color.White,
                focusedContentColor = androidx.compose.ui.graphics.Color.Black,
            ),
            content = content,
        )
    } else {
        OutlinedButton(onClick = onClick, modifier = modifier, content = content)
    }
}
