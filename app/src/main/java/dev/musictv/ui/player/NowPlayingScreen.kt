package dev.musictv.ui.player

import android.view.KeyEvent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.ThumbUp
import android.widget.Toast
import dev.musictv.data.Likes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.Button
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.IconButton
import androidx.tv.material3.IconButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import com.metrolist.innertubex.pages.LyricLine
import com.metrolist.innertubex.pages.lyricsForVideo
import com.metrolist.innertubex.pages.syncedLyricsForVideo
import dev.musictv.AppGraph
import dev.musictv.R
import dev.musictv.playback.PlayerUiState
import dev.musictv.playback.QueueEntry
import dev.musictv.playback.RepeatMode
import dev.musictv.ui.LocalActions
import dev.musictv.ui.MenuButton
import dev.musictv.ui.asSong
import dev.musictv.ui.common.Artwork
import dev.musictv.ui.common.BlurredBackdrop
import dev.musictv.ui.common.EmptyState
import dev.musictv.ui.common.Load
import dev.musictv.ui.common.LoadVm
import dev.musictv.ui.common.Spinner
import dev.musictv.ui.common.formatDuration
import dev.musictv.ui.common.onMenuKey
import dev.musictv.ui.common.safeRequest
import dev.musictv.ui.theme.Border3
import dev.musictv.ui.theme.MusicColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class Panel { QUEUE, LYRICS }

/** Lyrics of one video: synced lines if available, else plain text lines. */
private data class LyricsData(val synced: List<LyricLine>?, val plain: List<String>?)

private const val DIM_AFTER_MS = 45_000L

@Composable
fun NowPlayingScreen(onBack: () -> Unit) {
    val player = AppGraph.get(LocalContext.current).player
    // Position is collected separately: only the seek bar / lyrics read it, the rest doesn't recompose every tick.
    val st by rememberPlayerStateWithoutPosition(player)
    val position = rememberPlayerPosition(player)
    val np = st.nowPlaying

    // Keep the TV awake while this screen is visible.
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    if (np == null) {
        val fr = remember { FocusRequester() }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            EmptyState(stringResource(R.string.nothing_playing)) {
                Button(onClick = onBack, modifier = Modifier.focusRequester(fr)) { Text(stringResource(R.string.back)) }
            }
        }
        LaunchedEffect(Unit) { fr.safeRequest() }
        return
    }

    // Screensaver-like dimming after inactivity.
    var lastInput by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var dimmed by remember { mutableStateOf(false) }
    var swallowUp by remember { mutableStateOf(false) }
    LaunchedEffect(lastInput, st.isPlaying) {
        dimmed = false
        if (st.isPlaying) {
            delay(DIM_AFTER_MS)
            dimmed = true
        }
    }

    var panel by rememberSaveable { mutableStateOf(Panel.QUEUE) }
    var showMore by remember { mutableStateOf(false) }
    val playFocus = remember { FocusRequester() }

    Box(
        Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { e ->
                lastInput = System.currentTimeMillis()
                when {
                    dimmed && e.type == KeyEventType.KeyDown -> { dimmed = false; swallowUp = true; true }
                    swallowUp && e.type == KeyEventType.KeyUp -> { swallowUp = false; true }
                    else -> false
                }
            },
    ) {
        BlurredBackdrop(np.artworkUrl, Modifier.fillMaxSize())
        Row(Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 36.dp)) {
            // Left: artwork, texts, progress, controls.
            Column(Modifier.weight(0.55f).fillMaxHeight(), verticalArrangement = Arrangement.Center) {
                Artwork(np.artworkUrl, 260.dp, Modifier.size(260.dp), shape = RoundedCornerShape(12.dp))
                Spacer(Modifier.height(24.dp))
                Text(np.title, style = MaterialTheme.typography.headlineMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(np.artist, style = MaterialTheme.typography.titleLarge, color = MusicColors.OnSurfaceDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (st.error != null) {
                    Text(st.error!!, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error, maxLines = 2)
                }
                Spacer(Modifier.height(20.dp))
                SeekBar(st, position, onSeek = { player.seekBy(it) })
                Spacer(Modifier.height(16.dp))
                Controls(st, playFocus, panel, onPanel = { panel = it }, onMore = { showMore = true })
            }
            Spacer(Modifier.width(40.dp))
            // Right: queue or lyrics.
            Column(Modifier.weight(0.45f).fillMaxHeight()) {
                Text(
                    stringResource(if (panel == Panel.QUEUE) R.string.queue else R.string.lyrics),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.padding(bottom = 12.dp),
                )
                when (panel) {
                    Panel.QUEUE -> QueuePanel(st)
                    Panel.LYRICS -> LyricsPanel(np.videoId, position)
                }
            }
        }
        if (dimmed) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.85f)), contentAlignment = Alignment.BottomStart) {
                Row(Modifier.padding(48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Artwork(np.artworkUrl, 96.dp, Modifier.size(96.dp), shape = RoundedCornerShape(8.dp))
                    Spacer(Modifier.width(20.dp))
                    Column {
                        Text(np.title, style = MaterialTheme.typography.headlineSmall, color = Color.White.copy(alpha = 0.7f), maxLines = 1)
                        Text(np.artist, style = MaterialTheme.typography.titleMedium, color = Color.White.copy(alpha = 0.5f), maxLines = 1)
                    }
                }
            }
        }
    }
    LaunchedEffect(Unit) { playFocus.safeRequest() }

    if (showMore) NowPlayingMenu(st, onDismiss = { showMore = false })
}

/** Focusable progress bar: D-pad left/right seeks ±10 s. */
@Composable
private fun SeekBar(st: PlayerUiState, position: State<Long>, onSeek: (Long) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val duration = st.durationMs.takeIf { it > 0 } ?: st.nowPlaying?.durationMs ?: 0
    Column(Modifier.fillMaxWidth()) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(28.dp)
                .onFocusChanged { focused = it.isFocused }
                .onKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                    when (e.key.nativeKeyCode) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> { onSeek(-10_000); true }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> { onSeek(10_000); true }
                        else -> false
                    }
                }
                .focusable()
                .then(if (focused) Modifier.border(Border3, RoundedCornerShape(14.dp)) else Modifier)
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            ProgressLine({ fraction(position.value, duration) }, Modifier.fillMaxWidth().height(if (focused) 6.dp else 4.dp), color = if (focused) Color.White else MusicColors.Accent)
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
            PositionText(position)
            Spacer(Modifier.weight(1f))
            if (focused) Text(stringResource(R.string.seek_hint), style = MaterialTheme.typography.bodySmall, color = MusicColors.OnSurfaceDim)
            Spacer(Modifier.weight(1f))
            Text(formatDuration(duration), style = MaterialTheme.typography.bodySmall, color = MusicColors.OnSurfaceDim)
        }
    }
}

/** Own scope: only this text recomposes on position ticks. */
@Composable
private fun PositionText(position: State<Long>) {
    Text(formatDuration(position.value), style = MaterialTheme.typography.bodySmall, color = MusicColors.OnSurfaceDim)
}

@Composable
private fun Controls(st: PlayerUiState, playFocus: FocusRequester, panel: Panel, onPanel: (Panel) -> Unit, onMore: () -> Unit) {
    val player = AppGraph.get(LocalContext.current).player
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.focusRestorer(playFocus)) {
        CtrlButton(Icons.Filled.Shuffle, stringResource(R.string.shuffle), active = st.shuffle) { player.toggleShuffle() }
        CtrlButton(Icons.Filled.SkipPrevious, stringResource(R.string.previous)) { player.previous() }
        IconButton(
            onClick = { player.togglePlayPause() },
            modifier = Modifier.size(72.dp).focusRequester(playFocus),
            colors = IconButtonDefaults.colors(
                containerColor = Color.White,
                contentColor = Color.Black,
                focusedContainerColor = MusicColors.Accent,
                focusedContentColor = Color.White,
            ),
        ) {
            if (st.isBuffering) Spinner(size = 32.dp)
            else Icon(if (st.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, stringResource(R.string.play_pause), Modifier.size(40.dp))
        }
        CtrlButton(Icons.Filled.SkipNext, stringResource(R.string.next)) { player.next() }
        CtrlButton(
            if (st.repeat == RepeatMode.ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
            stringResource(R.string.repeat),
            active = st.repeat != RepeatMode.OFF,
        ) { player.cycleRepeat() }
        Spacer(Modifier.width(12.dp))
        CtrlButton(Icons.AutoMirrored.Filled.QueueMusic, stringResource(R.string.queue), active = panel == Panel.QUEUE) { onPanel(Panel.QUEUE) }
        CtrlButton(Icons.Filled.Lyrics, stringResource(R.string.lyrics), active = panel == Panel.LYRICS) { onPanel(Panel.LYRICS) }
        st.nowPlaying?.let { LikeButton(it.videoId) }
        CtrlButton(Icons.Filled.MoreHoriz, stringResource(R.string.more)) { onMore() }
    }
}

/** Like / unlike for signed-in users (optimistic; the initial state is unknown, so it starts as "not liked"). */
@Composable
private fun LikeButton(videoId: String) {
    val context = LocalContext.current
    val graph = AppGraph.get(context)
    val auth by graph.authStore.state.collectAsStateWithLifecycle()
    if (!auth.isLoggedIn) return
    val likes = remember { Likes.get(context) }
    val known by likes.liked.collectAsStateWithLifecycle()
    val liked = known[videoId] == true
    CtrlButton(
        if (liked) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp,
        stringResource(if (liked) R.string.action_unlike else R.string.action_like),
        active = liked,
    ) {
        likes.toggle(videoId) { ok ->
            if (!ok) Toast.makeText(context.applicationContext, R.string.like_failed, Toast.LENGTH_SHORT).show()
        }
    }
}

@Composable
private fun CtrlButton(icon: ImageVector, label: String, active: Boolean = false, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(52.dp),
        colors = IconButtonDefaults.colors(
            containerColor = Color.White.copy(alpha = 0.08f),
            contentColor = if (active) MusicColors.Accent else Color.White,
            focusedContainerColor = Color.White,
            focusedContentColor = if (active) MusicColors.Accent else Color.Black,
        ),
    ) { Icon(icon, contentDescription = label) }
}

@Composable
private fun QueuePanel(st: PlayerUiState) {
    val player = AppGraph.get(LocalContext.current).player
    val listState = rememberLazyListState()
    // By uid, not index: the queue can change while the menu is open.
    var menuFor by remember { mutableStateOf<String?>(null) }
    var hasFocus by remember { mutableStateOf(false) }
    LaunchedEffect(st.currentIndex) {
        // Don't yank the list away while the user browses it: the focused row would scroll out and focus get lost.
        if (st.currentIndex >= 0 && !hasFocus && !listState.isScrollInProgress) listState.scrollToItem((st.currentIndex - 1).coerceAtLeast(0))
    }
    if (st.queue.isEmpty()) {
        Text(stringResource(R.string.queue_empty), color = MusicColors.OnSurfaceDim)
        return
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().onFocusChanged { hasFocus = it.hasFocus }.focusRestorer(),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        itemsIndexed(st.queue, key = { _, e -> e.uid }) { i, e ->
            QueueRow(e, current = i == st.currentIndex, onClick = { player.skipToQueueIndex(i) }, onLongClick = { menuFor = e.uid })
        }
    }
    menuFor?.let { uid ->
        val entry = st.queue.firstOrNull { it.uid == uid }
        if (entry == null) {
            LaunchedEffect(uid) { menuFor = null }
        } else {
            fun index() = st.queue.indexOfFirst { it.uid == uid }
            QueueEntryMenu(
                entry,
                onPlay = { index().takeIf { it >= 0 }?.let(player::skipToQueueIndex) },
                onRemove = { index().takeIf { it >= 0 }?.let(player::removeFromQueue) },
                onDismiss = { menuFor = null },
            )
        }
    }
}

@Composable
private fun QueueRow(e: QueueEntry, current: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    val shape = RoundedCornerShape(6.dp)
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = Modifier.fillMaxWidth().height(60.dp).padding(vertical = 2.dp).onMenuKey(onLongClick),
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
        border = ClickableSurfaceDefaults.border(focusedBorder = androidx.tv.material3.Border(BorderStroke(2.dp, Color.White), shape = shape)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (current) Color.White.copy(alpha = 0.12f) else Color.Transparent,
            focusedContainerColor = Color.White.copy(alpha = 0.22f),
            contentColor = Color.White,
            focusedContentColor = Color.White,
        ),
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(contentAlignment = Alignment.Center) {
                Artwork(e.song.artworkUrl, 44.dp, Modifier.size(44.dp), shape = RoundedCornerShape(4.dp))
                if (current) Icon(Icons.Filled.Equalizer, null, tint = MusicColors.Accent)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    e.song.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (current) FontWeight.Bold else null,
                    color = if (current) MusicColors.Accent else Color.Unspecified,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(e.song.artist, style = MaterialTheme.typography.bodySmall, color = MusicColors.OnSurfaceDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (e.song.durationMs > 0) Text(formatDuration(e.song.durationMs), style = MaterialTheme.typography.bodySmall, color = MusicColors.OnSurfaceDim)
        }
    }
}

@Composable
private fun QueueEntryMenu(entry: QueueEntry, onPlay: () -> Unit, onRemove: () -> Unit, onDismiss: () -> Unit) {
    val fr = remember { FocusRequester() }
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(12.dp), colors = SurfaceDefaults.colors(containerColor = MusicColors.Surface, contentColor = MusicColors.OnSurface)) {
            Column(Modifier.width(380.dp).padding(16.dp)) {
                Text(entry.song.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(bottom = 8.dp))
                MenuButton(Icons.Filled.PlayArrow, stringResource(R.string.action_play), onClick = { onDismiss(); onPlay() }, modifier = Modifier.focusRequester(fr))
                MenuButton(Icons.Filled.Delete, stringResource(R.string.action_remove_from_queue), onClick = { onDismiss(); onRemove() })
            }
        }
    }
    LaunchedEffect(Unit) { fr.safeRequest() }
}

@Composable
private fun NowPlayingMenu(st: PlayerUiState, onDismiss: () -> Unit) {
    val np = st.nowPlaying ?: return
    val actions = LocalActions.current
    val fr = remember { FocusRequester() }
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(12.dp), colors = SurfaceDefaults.colors(containerColor = MusicColors.Surface, contentColor = MusicColors.OnSurface)) {
            Column(Modifier.width(380.dp).padding(16.dp)) {
                MenuButton(Icons.Filled.Radio, stringResource(R.string.action_start_radio), onClick = { onDismiss(); actions.player.playRadio(np.asSong()) }, modifier = Modifier.focusRequester(fr))
                np.artistId?.let { id -> MenuButton(Icons.Filled.Person, stringResource(R.string.action_go_to_artist), onClick = { onDismiss(); actions.goArtist(id) }) }
                np.albumId?.let { id -> MenuButton(Icons.Filled.Album, stringResource(R.string.action_go_to_album), onClick = { onDismiss(); actions.goAlbum(id) }) }
            }
        }
    }
    LaunchedEffect(Unit) { fr.safeRequest() }
}

@Composable
private fun LyricsPanel(videoId: String, position: State<Long>) {
    val repo = AppGraph.get(LocalContext.current).youtube
    val vm: LoadVm<LyricsData> = viewModel(key = "lyrics:$videoId") {
        LoadVm {
            repo.call {
                val synced = runCatching { syncedLyricsForVideo(videoId) }.getOrNull()?.lines?.takeIf { it.isNotEmpty() }
                if (synced != null) LyricsData(synced, null)
                else LyricsData(null, lyricsForVideo(videoId)?.text?.lines())
            }
        }
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var focused by remember { mutableStateOf(false) }
    when (val s = state) {
        Load.Loading -> Spinner()
        is Load.Error -> Text(stringResource(R.string.no_lyrics), color = MusicColors.OnSurfaceDim)
        is Load.Ready -> {
            val data = s.value
            val lines = data.synced?.map { it.text } ?: data.plain
            if (lines.isNullOrEmpty()) {
                Text(stringResource(R.string.no_lyrics), color = MusicColors.OnSurfaceDim)
                return
            }
            // Derived: recomposes only when the current line changes, not on every position tick.
            val current by remember(data) {
                derivedStateOf { data.synced?.indexOfLast { it.startMillis <= position.value } ?: -1 }
            }
            LaunchedEffect(current) {
                if (current >= 0 && !focused) listState.animateScrollToItem((current - 2).coerceAtLeast(0))
            }
            // The panel itself is focusable; up/down scrolls it (lines are not individually focusable).
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .onFocusChanged { focused = it.isFocused }
                    .onKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                        when (e.key.nativeKeyCode) {
                            KeyEvent.KEYCODE_DPAD_DOWN -> { scope.launch { listState.animateScrollBy(160f) }; true }
                            KeyEvent.KEYCODE_DPAD_UP -> {
                                if (listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0) false
                                else { scope.launch { listState.animateScrollBy(-160f) }; true }
                            }
                            else -> false
                        }
                    }
                    .focusable()
                    .then(if (focused) Modifier.border(Border3, RoundedCornerShape(8.dp)) else Modifier)
                    .padding(8.dp),
            ) {
                itemsIndexed(lines) { i, line ->
                    val isCur = i == current
                    Text(
                        line.ifBlank { " " },
                        style = if (data.synced != null) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
                        color = when {
                            data.synced == null -> Color.White
                            isCur -> Color.White
                            else -> Color.White.copy(alpha = 0.45f)
                        },
                        modifier = Modifier.padding(vertical = 4.dp),
                    )
                }
            }
        }
    }
}
