package dev.musictv.ui.detail

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import com.metrolist.innertubex.pages.AlbumPage
import com.metrolist.innertubex.pages.ArtistPage
import com.metrolist.innertubex.pages.EpisodeItem
import com.metrolist.innertubex.pages.ItemsPage
import com.metrolist.innertubex.pages.PlaylistPage
import com.metrolist.innertubex.pages.SongItem
import com.metrolist.innertubex.pages.YTItem
import com.metrolist.innertubex.pages.albumPage
import com.metrolist.innertubex.pages.artistPage
import com.metrolist.innertubex.pages.moreItems
import com.metrolist.innertubex.pages.playlistPage
import dev.musictv.AppGraph
import dev.musictv.R
import dev.musictv.data.toItemsPage
import dev.musictv.ui.LocalActions
import dev.musictv.ui.asSong
import dev.musictv.ui.common.EmptyState
import dev.musictv.ui.common.ErrorState
import dev.musictv.ui.common.InitialFocus
import dev.musictv.ui.common.ItemsVm
import dev.musictv.ui.common.Load
import dev.musictv.ui.common.LoadVm
import dev.musictv.ui.common.LoadingState
import dev.musictv.ui.common.SectionTitle
import dev.musictv.ui.common.Shelf
import dev.musictv.ui.common.Spinner
import dev.musictv.ui.common.TrackRow
import dev.musictv.ui.common.rememberScreenFocus
import dev.musictv.ui.common.restorableFocus
import dev.musictv.ui.home.LoadMoreWhenNearEnd
import dev.musictv.ui.player.rememberCurrentVideoId
import dev.musictv.ui.theme.Dims

private fun List<YTItem>.songs(): List<SongItem> = mapNotNull { (it as? SongItem) ?: (it as? EpisodeItem)?.asSong() }

private fun notFound(): Nothing = throw IllegalStateException("Not found")

@Composable
private fun currentVideoId(): String? {
    // Only the videoId: collecting the whole player state would recompose the page on every position tick.
    val id by rememberCurrentVideoId(AppGraph.get(LocalContext.current).player)
    return id
}

/** Vertical track list rows; selecting one plays [items] starting at it. */
private fun androidx.compose.foundation.lazy.LazyListScope.trackRows(
    items: List<YTItem>,
    sf: dev.musictv.ui.common.ScreenFocus,
    playingId: String?,
    showArtwork: Boolean,
    onOpen: (YTItem, Int) -> Unit,
    onMenu: (YTItem) -> Unit,
) {
    itemsIndexed(items, key = { i, it -> "t$i:${it.id}" }) { i, item ->
        TrackRow(
            item = item,
            index = i,
            showArtwork = showArtwork,
            playing = item.id == playingId,
            onClick = { onOpen(item, i) },
            onLongClick = { onMenu(item) },
            modifier = Modifier
                .padding(horizontal = Dims.ScreenPaddingH - 12.dp)
                .restorableFocus(sf, "t/$i", isDefault = i == 0),
        )
    }
}

@Composable
fun AlbumScreen(browseId: String) {
    val repo = AppGraph.get(LocalContext.current).youtube
    val vm: ItemsVm<AlbumPage> = viewModel(key = "album:$browseId") {
        ItemsVm(
            first = { repo.call { (albumPage(browseId) ?: notFound()).let { it to ItemsPage<YTItem>(it.songs, it.songsContinuation) } } },
            more = { c -> repo.call { moreItems(c) } },
        )
    }
    val header by vm.header.collectAsStateWithLifecycle()
    val state by vm.state.collectAsStateWithLifecycle()
    val actions = LocalActions.current
    val sf = rememberScreenFocus()
    val listState = rememberLazyListState()
    val playing = currentVideoId()
    val page = header

    when {
        state.loading -> LoadingState()
        state.error != null || page == null -> ErrorState(state.error, onRetry = vm::reload)
        else -> {
            val album = page.album
            val songs = state.items.songs()
            val pid = album.playlistId
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize().focusRestorer(), contentPadding = PaddingValues(bottom = 24.dp)) {
                item(key = "header") {
                    DetailHeader(
                        sf = sf,
                        artwork = album.thumbnail,
                        title = album.title,
                        subtitle = album.artists.joinToString { it.name },
                        meta = listOfNotNull(page.type, album.year?.toString(), stringResource(R.string.n_songs, songs.size)).joinToString(" • "),
                        description = page.description,
                        onPlay = if (songs.isNotEmpty()) ({ actions.play(songs, 0) }) else null,
                        onShuffle = if (songs.isNotEmpty()) ({ if (pid != null) actions.playPlaylist(pid, shuffle = true) else actions.play(songs.shuffled(), 0) }) else null,
                        onRadio = if (songs.isNotEmpty()) ({ if (pid != null) actions.playPlaylist("RDAMPL$pid") else actions.radio(songs.first()) }) else null,
                    )
                }
                trackRows(
                    state.items, sf, playing, showArtwork = false,
                    onOpen = { item, _ -> actions.open(item, state.items) },
                    onMenu = actions::showMenu,
                )
                itemsIndexed(page.sections.filter { it.items.isNotEmpty() }, key = { i, s -> "s$i:${s.title}" }) { i, s ->
                    Shelf(s, sectionKey = "s$i", sf = sf, isFirst = true, modifier = Modifier.padding(top = 16.dp))
                }
                if (state.loadingMore) item { Spinner(Modifier.padding(start = Dims.ScreenPaddingH)) }
            }
            LoadMoreWhenNearEnd(listState) { vm.loadMore() }
        }
    }
    InitialFocus(sf, ready = !state.loading && page != null)
}

/** A loaded playlist; [viaTv]: loaded through the TV API (OAuth login), so InnerTube cannot play it by id. */
private data class LoadedPlaylist(val page: PlaylistPage, val viaTv: Boolean)

@Composable
fun PlaylistScreen(playlistId: String) {
    val graph = AppGraph.get(LocalContext.current)
    val repo = graph.youtube
    val oauth = graph.authStore.state.value.isOAuthLogin
    val vm: ItemsVm<LoadedPlaylist> = viewModel(key = "playlist:$playlistId:$oauth") {
        // OAuth logins: private playlists (and "LM") need the authenticated TV API; mixes and anything the TV API
        // refuses fall back to the anonymous YouTube Music API.
        var viaTv = false
        ItemsVm(
            first = {
                val tv = if (oauth && !playlistId.removePrefix("VL").startsWith("RD")) {
                    runCatching { graph.tvApi.playlistPage(playlistId) }
                } else {
                    Result.failure(IllegalStateException())
                }
                viaTv = tv.isSuccess
                tv.map { LoadedPlaylist(it, true) to it.items }.recoverCatching {
                    repo.call { (playlistPage(playlistId, setLogin = repo.isLoggedIn) ?: notFound()).let { LoadedPlaylist(it, false) to it.items } }
                        .getOrThrow()
                }
            },
            more = { c ->
                if (viaTv) runCatching { graph.tvApi.continuation(c.token).toItemsPage() }
                else repo.call { moreItems(c, setLogin = repo.isLoggedIn) }
            },
        )
    }
    val header by vm.header.collectAsStateWithLifecycle()
    val state by vm.state.collectAsStateWithLifecycle()
    val actions = LocalActions.current
    val sf = rememberScreenFocus()
    val listState = rememberLazyListState()
    val playing = currentVideoId()
    val loaded = header
    val page = loaded?.page

    when {
        state.loading -> LoadingState()
        state.error != null || page == null -> ErrorState(state.error, onRetry = vm::reload)
        else -> {
            val pl = page.playlist
            val pid = pl.playlistId
            val hasSongs = state.items.any { it is SongItem || it is EpisodeItem }
            val viaTv = loaded.viaTv
            val songs = state.items.songs()
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize().focusRestorer(), contentPadding = PaddingValues(bottom = 24.dp)) {
                item(key = "header") {
                    DetailHeader(
                        sf = sf,
                        artwork = pl.thumbnail,
                        title = pl.title,
                        subtitle = pl.author?.name ?: pl.subtitle,
                        meta = page.countText,
                        description = page.description,
                        // Private playlists of OAuth users cannot be queued by id (anonymous API): play the loaded songs.
                        onPlay = if (hasSongs) ({ if (viaTv) actions.play(songs, 0) else actions.playPlaylist(pid) }) else null,
                        onShuffle = if (hasSongs) ({ if (viaTv) actions.play(songs.shuffled(), 0) else actions.playPlaylist(pid, shuffle = true) }) else null,
                        onRadio = if (hasSongs) ({ if (viaTv) actions.radio(songs.first()) else actions.playPlaylist("RDAMPL$pid") }) else null,
                    )
                }
                if (state.items.isEmpty()) item { EmptyState(stringResource(R.string.empty_playlist)) }
                trackRows(
                    state.items, sf, playing, showArtwork = true,
                    onOpen = { item, _ -> actions.open(item, state.items) },
                    onMenu = actions::showMenu,
                )
                itemsIndexed(page.sections.filter { it.items.isNotEmpty() }, key = { i, s -> "s$i:${s.title}" }) { i, s ->
                    Shelf(s, sectionKey = "s$i", sf = sf, isFirst = true, modifier = Modifier.padding(top = 16.dp))
                }
                if (state.loadingMore) item { Spinner(Modifier.padding(start = Dims.ScreenPaddingH)) }
            }
            LoadMoreWhenNearEnd(listState, threshold = 8) { vm.loadMore() }
        }
    }
    InitialFocus(sf, ready = !state.loading && page != null)
}

@Composable
fun ArtistScreen(browseId: String) {
    val repo = AppGraph.get(LocalContext.current).youtube
    val vm: LoadVm<ArtistPage> = viewModel(key = "artist:$browseId") {
        LoadVm { repo.call { artistPage(browseId) ?: notFound() } }
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val actions = LocalActions.current
    val sf = rememberScreenFocus()
    val playing = currentVideoId()

    when (val s = state) {
        Load.Loading -> LoadingState()
        is Load.Error -> ErrorState(s.message, onRetry = vm::reload)
        is Load.Ready -> {
            val page = s.value
            val sections = page.sections.filter { it.items.isNotEmpty() }
            // The "Top songs" shelf is the first section that consists of songs; show it as a list.
            val topIdx = sections.indexOfFirst { sec -> sec.items.all { it is SongItem } }
            val top = sections.getOrNull(topIdx)
            val topSongs = top?.items?.songs().orEmpty()
            val allSongsPlaylist = top?.more?.id?.takeIf { it.startsWith("VL") }?.removePrefix("VL")
            LazyColumn(modifier = Modifier.fillMaxSize().focusRestorer(), contentPadding = PaddingValues(bottom = 24.dp)) {
                item(key = "header") {
                    DetailHeader(
                        sf = sf,
                        artwork = page.artist.thumbnail,
                        title = page.artist.title,
                        subtitle = page.subscriberCountText,
                        meta = null,
                        description = page.description,
                        round = true,
                        onPlay = if (topSongs.isNotEmpty()) ({
                            if (allSongsPlaylist != null) actions.playPlaylist(allSongsPlaylist) else actions.play(topSongs, 0)
                        }) else null,
                        onShuffle = if (topSongs.isNotEmpty()) ({
                            if (allSongsPlaylist != null) actions.playPlaylist(allSongsPlaylist, shuffle = true) else actions.play(topSongs.shuffled(), 0)
                        }) else null,
                        onRadio = if (topSongs.isNotEmpty()) ({ actions.radio(topSongs.first()) }) else null,
                    )
                }
                if (top != null) {
                    item(key = "top-title") { SectionTitle(top.title ?: stringResource(R.string.top_songs)) }
                    trackRows(
                        top.items.take(10), sf, playing, showArtwork = true,
                        onOpen = { item, _ -> actions.open(item, top.items) },
                        onMenu = actions::showMenu,
                    )
                    top.more?.let { more ->
                        item(key = "top-more") {
                            Button(
                                onClick = { actions.open(more) },
                                modifier = Modifier.padding(horizontal = Dims.ScreenPaddingH, vertical = 8.dp).restorableFocus(sf, "top/more"),
                            ) { Text(stringResource(R.string.show_all)) }
                        }
                    }
                }
                itemsIndexed(sections, key = { i, sec -> "s$i:${sec.title}" }) { i, sec ->
                    if (i != topIdx) Shelf(sec, sectionKey = "s$i", sf = sf, isFirst = true, modifier = Modifier.padding(top = 12.dp))
                }
            }
        }
    }
    InitialFocus(sf, ready = state is Load.Ready)
}
