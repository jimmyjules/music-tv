package dev.musictv.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.ThumbUp
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import dev.musictv.AppGraph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.metrolist.innertubex.pages.AlbumItem
import com.metrolist.innertubex.pages.ArtistItem
import com.metrolist.innertubex.pages.EpisodeItem
import com.metrolist.innertubex.pages.PlaylistItem
import com.metrolist.innertubex.pages.SongItem
import com.metrolist.innertubex.pages.YTItem
import dev.musictv.R
import dev.musictv.ui.common.Artwork
import dev.musictv.ui.common.itemSubtitle
import dev.musictv.ui.common.safeRequest
import dev.musictv.ui.theme.MusicColors

private data class MenuEntry(val icon: ImageVector, val label: Int, val action: () -> Unit)

/** Small action menu for an item (long press / menu key). Back closes it. */
@Composable
fun ItemContextMenu(item: YTItem, actions: UiActions, onDismiss: () -> Unit) {
    val p = actions.player
    val context = LocalContext.current
    val graph = remember { AppGraph.get(context) }
    // Device-code (OAuth) logins: likes go through the TV API; private playlists cannot be queued by id.
    val oauth = graph.authStore.state.value.isOAuthLogin
    val entries = buildList {
        when (item) {
            is SongItem, is EpisodeItem -> {
                val song = item as? SongItem ?: (item as EpisodeItem).asSong()
                add(MenuEntry(Icons.Filled.PlayArrow, R.string.action_play) { actions.play(listOf(song), 0) })
                add(MenuEntry(Icons.AutoMirrored.Filled.PlaylistAdd, R.string.action_play_next) { p.playNext(song) })
                add(MenuEntry(Icons.AutoMirrored.Filled.QueueMusic, R.string.action_add_to_queue) { p.addToQueue(song) })
                add(MenuEntry(Icons.Filled.Radio, R.string.action_start_radio) { actions.radio(song) })
                song.artists.firstOrNull { it.id != null }?.let { a ->
                    add(MenuEntry(Icons.Filled.Person, R.string.action_go_to_artist) { actions.goArtist(a.id!!) })
                }
                song.album?.let { al -> add(MenuEntry(Icons.Filled.Album, R.string.action_go_to_album) { actions.goAlbum(al.id) }) }
                if (oauth) {
                    add(MenuEntry(Icons.Filled.ThumbUp, R.string.oauth_action_like) {
                        graph.appScope.launch {
                            val ok = runCatching { graph.tvApi.like(song.id) }.isSuccess
                            withContext(Dispatchers.Main) {
                                Toast.makeText(context, if (ok) R.string.oauth_liked else R.string.oauth_like_failed, Toast.LENGTH_SHORT).show()
                            }
                        }
                    })
                }
            }
            is AlbumItem -> {
                item.playlistId?.let { pid ->
                    add(MenuEntry(Icons.Filled.PlayArrow, R.string.action_play) { actions.playPlaylist(pid) })
                    add(MenuEntry(Icons.Filled.Shuffle, R.string.action_shuffle) { actions.playPlaylist(pid, shuffle = true) })
                    add(MenuEntry(Icons.Filled.Radio, R.string.action_start_radio) { actions.playPlaylist("RDAMPL$pid") })
                }
                add(MenuEntry(Icons.Filled.Album, R.string.action_go_to_album) { actions.goAlbum(item.id) })
                item.artists.firstOrNull { it.id != null }?.let { a ->
                    add(MenuEntry(Icons.Filled.Person, R.string.action_go_to_artist) { actions.goArtist(a.id!!) })
                }
            }
            is PlaylistItem -> if (oauth) {
                // The playlist screen loads it through the TV API and plays the loaded songs.
                add(MenuEntry(Icons.AutoMirrored.Filled.QueueMusic, R.string.action_open) { actions.open(item) })
            } else {
                add(MenuEntry(Icons.Filled.PlayArrow, R.string.action_play) { actions.playPlaylist(item.playlistId) })
                add(MenuEntry(Icons.Filled.Shuffle, R.string.action_shuffle) { actions.playPlaylist(item.playlistId, shuffle = true) })
                add(MenuEntry(Icons.Filled.Radio, R.string.action_start_radio) { actions.playPlaylist("RDAMPL${item.playlistId}") })
            }
            is ArtistItem -> {
                add(MenuEntry(Icons.Filled.Person, R.string.action_go_to_artist) { actions.goArtist(item.id) })
            }
            else -> {}
        }
    }
    if (entries.isEmpty()) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    val first = remember { FocusRequester() }
    Dialog(onDismissRequest = onDismiss) {
        androidx.tv.material3.Surface(
            shape = RoundedCornerShape(12.dp),
            colors = androidx.tv.material3.SurfaceDefaults.colors(containerColor = MusicColors.Surface, contentColor = MusicColors.OnSurface),
        ) {
        Column(
            Modifier
                .width(420.dp)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp)) {
                Artwork(item.thumbnail, 56.dp, Modifier.size(56.dp), shape = RoundedCornerShape(6.dp))
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(item.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(itemSubtitle(item), style = MaterialTheme.typography.bodySmall, color = MusicColors.OnSurfaceDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            entries.forEachIndexed { i, e ->
                MenuButton(e.icon, stringResource(e.label), onClick = { onDismiss(); e.action() }, modifier = if (i == 0) Modifier.focusRequester(first) else Modifier)
            }
        }
        }
    }
    LaunchedEffect(Unit) { first.safeRequest() }
}

@Composable
fun MenuButton(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(8.dp)
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, MusicColors.Focus), shape = shape)),
        colors = ClickableSurfaceDefaults.colors(containerColor = Color.Transparent, focusedContainerColor = MusicColors.SurfaceVariant, focusedContentColor = Color.White),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(14.dp))
            Text(label, style = MaterialTheme.typography.titleMedium)
        }
    }
}
