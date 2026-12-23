package dev.musictv.ui.common

import android.view.KeyEvent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.metrolist.innertubex.pages.AlbumItem
import com.metrolist.innertubex.pages.ArtistItem
import com.metrolist.innertubex.pages.BrowseLink
import com.metrolist.innertubex.pages.EpisodeItem
import com.metrolist.innertubex.pages.PlaylistItem
import com.metrolist.innertubex.pages.PodcastItem
import com.metrolist.innertubex.pages.Section
import com.metrolist.innertubex.pages.SongItem
import com.metrolist.innertubex.pages.YTItem
import dev.musictv.R
import dev.musictv.ui.LocalActions
import dev.musictv.ui.theme.CardShape
import dev.musictv.ui.theme.Dims
import dev.musictv.ui.theme.FocusBorder
import dev.musictv.ui.theme.MusicColors

/** Opens the context menu on the remote's MENU / INFO key (long press is handled by the surfaces themselves). */
fun Modifier.onMenuKey(action: () -> Unit): Modifier = onPreviewKeyEvent {
    val code = it.key.nativeKeyCode
    if (code == KeyEvent.KEYCODE_MENU || code == KeyEvent.KEYCODE_INFO || code == KeyEvent.KEYCODE_BUTTON_Y) {
        if (it.type == KeyEventType.KeyUp) action()
        true
    } else {
        false
    }
}

@Composable
fun itemSubtitle(item: YTItem): String = when (item) {
    is SongItem -> listOfNotNull(item.artists.joinToString { it.name }.ifBlank { null }, item.album?.name).joinToString(" • ")
    is AlbumItem -> listOfNotNull(
        stringResource(R.string.type_album),
        item.artists.joinToString { it.name }.ifBlank { null },
        item.year?.toString(),
    ).joinToString(" • ")
    is ArtistItem -> item.subtitle ?: stringResource(R.string.type_artist)
    is PlaylistItem -> item.subtitle ?: item.author?.name ?: stringResource(R.string.type_playlist)
    is PodcastItem -> item.author?.name ?: stringResource(R.string.type_podcast)
    is EpisodeItem -> listOfNotNull(item.author?.name, item.subtitle).joinToString(" • ")
    is BrowseLink -> ""
}

private val RowShape = RoundedCornerShape(6.dp)

@Composable
private fun cardScale() = CardDefaults.scale(focusedScale = 1.08f)

@Composable
private fun cardBorder(shape: androidx.compose.ui.graphics.Shape = CardShape) =
    CardDefaults.border(focusedBorder = Border(BorderStroke(Dims.FocusBorder, MusicColors.Focus), shape = shape))

/** A poster card (artwork + 2 lines) for any item in a shelf/grid. */
@Composable
fun ItemCard(
    item: YTItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = Dims.CardSize,
    onLongClick: (() -> Unit)? = null,
) {
    if (item is BrowseLink) {
        MoodTile(item, onClick, modifier)
        return
    }
    val round = item is ArtistItem
    val shape = if (round) CircleShape else CardShape
    Column(modifier.width(size)) {
        Card(
            onClick = onClick,
            onLongClick = onLongClick,
            shape = CardDefaults.shape(shape = shape),
            scale = cardScale(),
            border = cardBorder(shape),
            colors = CardDefaults.colors(containerColor = MusicColors.SurfaceVariant),
            modifier = Modifier.size(size).let { m -> if (onLongClick != null) m.onMenuKey(onLongClick) else m },
        ) {
            Artwork(item.thumbnail, size, Modifier.fillMaxSize())
        }
        Spacer(Modifier.height(8.dp))
        Text(item.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        val sub = itemSubtitle(item)
        if (sub.isNotBlank()) {
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MusicColors.OnSurfaceDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Colored tile for moods/genres and other browse links. */
@Composable
fun MoodTile(link: BrowseLink, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val base = link.color?.let { Color(it.toInt() or 0xFF000000.toInt()) } ?: MusicColors.SurfaceVariant
    Surface(
        onClick = onClick,
        modifier = modifier.width(210.dp).height(72.dp),
        shape = ClickableSurfaceDefaults.shape(CardShape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.06f),
        border = ClickableSurfaceDefaults.border(focusedBorder = FocusBorder),
        colors = ClickableSurfaceDefaults.colors(containerColor = MusicColors.SurfaceVariant, focusedContainerColor = MusicColors.SurfaceVariant),
    ) {
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.width(8.dp).fillMaxHeight().background(base))
            Box(Modifier.fillMaxSize().padding(horizontal = 14.dp), contentAlignment = Alignment.CenterStart) {
                Text(link.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * One horizontal shelf. [sectionKey] makes every card restorable via [sf].
 * Songs in the shelf are played as a list starting at the selected one.
 */
@Composable
fun Shelf(
    section: Section,
    sectionKey: String,
    sf: ScreenFocus,
    modifier: Modifier = Modifier,
    isFirst: Boolean = false,
    radio: Boolean = true,
) {
    val actions = LocalActions.current
    Column(modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            section.title?.let { SectionTitle(it, Modifier.weight(1f, fill = false)) }
        }
        val listState = rememberLazyListState()
        LazyRow(
            state = listState,
            contentPadding = PaddingValues(horizontal = Dims.ScreenPaddingH, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            modifier = Modifier.focusRestorer(),
        ) {
            itemsIndexed(section.items, key = { i, it -> "$i:${it.id}" }) { i, item ->
                ItemCard(
                    item = item,
                    onClick = { actions.open(item, section.items, radio) },
                    onLongClick = { actions.showMenu(item) },
                    modifier = Modifier.restorableFocus(sf, "$sectionKey/$i", isDefault = isFirst && i == 0),
                )
            }
            val more = section.more
            if (more != null) {
                item(key = "more") {
                    MoreCard(onClick = { actions.open(more) }, modifier = Modifier.restorableFocus(sf, "$sectionKey/more"))
                }
            }
        }
    }
}

@Composable
private fun MoreCard(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onClick,
        modifier = modifier.size(Dims.CardSize),
        shape = ClickableSurfaceDefaults.shape(CardShape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.08f),
        border = ClickableSurfaceDefaults.border(focusedBorder = FocusBorder),
        colors = ClickableSurfaceDefaults.colors(containerColor = MusicColors.Surface, focusedContainerColor = MusicColors.SurfaceVariant),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.show_all), style = MaterialTheme.typography.titleMedium)
        }
    }
}

/** A focusable list row for tracks (and other items in vertical lists). */
@Composable
fun TrackRow(
    item: YTItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    index: Int? = null,
    showArtwork: Boolean = true,
    playing: Boolean = false,
    onLongClick: (() -> Unit)? = null,
) {
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier.fillMaxWidth().height(64.dp).let { m -> if (onLongClick != null) m.onMenuKey(onLongClick) else m },
        shape = ClickableSurfaceDefaults.shape(RowShape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, MusicColors.Focus), shape = RowShape)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            focusedContainerColor = MusicColors.SurfaceVariant,
            contentColor = MusicColors.OnSurface,
            focusedContentColor = Color.White,
        ),
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (index != null) {
                Box(Modifier.width(36.dp), contentAlignment = Alignment.Center) {
                    if (playing) Icon(Icons.Filled.Equalizer, null, tint = MusicColors.Accent)
                    else Text("${index + 1}", style = MaterialTheme.typography.bodyMedium, color = MusicColors.OnSurfaceDim)
                }
                Spacer(Modifier.width(8.dp))
            }
            if (showArtwork) {
                val shape = if (item is ArtistItem) CircleShape else RoundedCornerShape(4.dp)
                Artwork(item.thumbnail, 48.dp, Modifier.size(48.dp), shape = shape)
                Spacer(Modifier.width(14.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    item.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = if (playing) MusicColors.Accent else Color.Unspecified,
                )
                val sub = itemSubtitle(item)
                if (sub.isNotBlank()) {
                    Text(sub, style = MaterialTheme.typography.bodyMedium, color = MusicColors.OnSurfaceDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            val dur = (item as? SongItem)?.durationSeconds ?: (item as? EpisodeItem)?.durationSeconds
            if (dur != null && dur > 0) {
                Text(formatDuration(dur * 1000L), style = MaterialTheme.typography.bodyMedium, color = MusicColors.OnSurfaceDim)
            }
            if (onLongClick != null && (item is SongItem || item is EpisodeItem)) {
                Spacer(Modifier.width(10.dp))
                Icon(Icons.Filled.MoreVert, null, tint = MusicColors.OnSurfaceDim, modifier = Modifier.size(18.dp))
            }
        }
    }
}
