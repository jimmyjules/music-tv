package dev.musictv.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import dev.musictv.R
import dev.musictv.ui.theme.MusicColors

/**
 * Shown on Back at the root screen. [isPlaying] adds "keep playing in background".
 * Back / outside click dismisses (= stay in the app).
 */
@Composable
fun ExitDialog(
    isPlaying: Boolean,
    onExitAndStop: () -> Unit,
    onExitKeepPlaying: () -> Unit,
    onDismiss: () -> Unit,
) {
    val first = remember { FocusRequester() }
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(12.dp), colors = SurfaceDefaults.colors(containerColor = MusicColors.Surface, contentColor = MusicColors.OnSurface)) {
            Column(Modifier.width(460.dp).padding(20.dp)) {
                Text(stringResource(R.string.exit_title), style = MaterialTheme.typography.headlineSmall)
                Text(
                    stringResource(if (isPlaying) R.string.exit_message_playing else R.string.exit_message),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MusicColors.OnSurfaceDim,
                    modifier = Modifier.padding(top = 6.dp, bottom = 14.dp),
                )
                ExitOption(stringResource(R.string.exit_stop), onExitAndStop, Modifier.focusRequester(first))
                if (isPlaying) ExitOption(stringResource(R.string.exit_keep_playing), onExitKeepPlaying)
                ExitOption(stringResource(R.string.exit_cancel), onDismiss)
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

@Composable
private fun ExitOption(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(8.dp)
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().padding(vertical = 3.dp),
        shape = ClickableSurfaceDefaults.shape(shape),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, MusicColors.Focus), shape = shape)),
        colors = ClickableSurfaceDefaults.colors(containerColor = MusicColors.SurfaceVariant.copy(alpha = 0.4f), focusedContainerColor = MusicColors.SurfaceVariant, focusedContentColor = Color.White),
    ) {
        Text(label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
    }
}
