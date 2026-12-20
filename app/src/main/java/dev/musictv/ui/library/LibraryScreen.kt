package dev.musictv.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.Button
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Tab
import androidx.tv.material3.TabRow
import androidx.tv.material3.Text
import com.metrolist.innertubex.pages.BrowsePage
import com.metrolist.innertubex.pages.ItemsPage
import com.metrolist.innertubex.pages.YTItem
import com.metrolist.innertubex.pages.browsePage
import com.metrolist.innertubex.pages.moreItems
import com.metrolist.innertubex.pages.moreSections
import com.metrolist.innertubex.pages.playlistPage
import dev.musictv.AppGraph
import dev.musictv.R
import dev.musictv.data.TvApiClient
import dev.musictv.data.YouTubeRepository
import dev.musictv.data.toItemsPage
import dev.musictv.ui.LocalActions
import dev.musictv.ui.common.EmptyState
import dev.musictv.ui.common.ErrorState
import dev.musictv.ui.common.InitialFocus
import dev.musictv.ui.common.ItemCard
import dev.musictv.ui.common.ItemsVm
import dev.musictv.ui.common.LoadingState
import dev.musictv.ui.common.SectionTitle
import dev.musictv.ui.common.SectionsVm
import dev.musictv.ui.common.Spinner
import dev.musictv.ui.common.TrackRow
import dev.musictv.ui.common.rememberScreenFocus
import dev.musictv.ui.common.ScreenFocus
import dev.musictv.ui.common.restorableFocus
import dev.musictv.ui.home.LoadMoreWhenNearEnd
import dev.musictv.ui.theme.Dims
import kotlinx.coroutines.flow.distinctUntilChanged

/** [tvBrowseId]: the same list in the TV API (TVHTML5 + OAuth), used for device-code logins. */
private enum class LibTab(val label: Int, val browseId: String, val tvBrowseId: String) {
    LIKED(R.string.lib_liked, "FEmusic_liked_videos", "VLLM"),
    PLAYLISTS(R.string.lib_playlists, "FEmusic_liked_playlists", "FEmusic_liked_playlists"),
    ALBUMS(R.string.lib_albums, "FEmusic_liked_albums", "FEmusic_liked_albums"),
    ARTISTS(R.string.lib_artists, "FEmusic_library_corpus_artists", "FEmusic_library_corpus_artists"),
    HISTORY(R.string.lib_history, "FEmusic_history", "FEhistory"),
}

/** TV API list paging: the header is the page's message (e.g. "History is paused"), shown when it is empty. */
private fun tvItemsVm(tv: TvApiClient, tab: LibTab) = ItemsVm<String?>(
    first = { runCatching { tv.browse(tab.tvBrowseId).let { it.message to it.toItemsPage() } } },
    more = { c -> runCatching { tv.continuation(c.token).toItemsPage() } },
)

@Composable
private fun TvTrackList(tv: TvApiClient, tab: LibTab, sf: ScreenFocus) {
    val vm: ItemsVm<String?> = viewModel(key = "lib:tv:${tab.name}") { tvItemsVm(tv, tab) }
    val state by vm.state.collectAsStateWithLifecycle()
    val message by vm.header.collectAsStateWithLifecycle()
    val actions = LocalActions.current
    val listState = rememberLazyListState()
    when {
        state.loading -> LoadingState()
        state.error != null -> ErrorState(state.error, onRetry = vm::reload)
        state.items.isEmpty() -> EmptyState(message ?: stringResource(R.string.empty_generic))
        else -> {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize().focusRestorer(), contentPadding = PaddingValues(vertical = 16.dp)) {
                itemsIndexed(state.items, key = { i, it -> "$i:${it.id}" }) { i, item ->
                    TrackRow(
                        item = item,
                        index = if (tab == LibTab.LIKED) i else null,
                        onClick = { actions.open(item, state.items) },
                        onLongClick = { actions.showMenu(item) },
                        modifier = Modifier.padding(horizontal = Dims.ScreenPaddingH - 12.dp).restorableFocus(sf, "t/$i"),
                    )
                }
                if (state.loadingMore) item { Spinner(Modifier.padding(start = Dims.ScreenPaddingH)) }
            }
            LoadMoreWhenNearEnd(listState, threshold = 8) { vm.loadMore() }
        }
    }
}

@Composable
private fun TvGrid(tv: TvApiClient, tab: LibTab, sf: ScreenFocus) {
    val vm: ItemsVm<String?> = viewModel(key = "lib:tv:${tab.name}") { tvItemsVm(tv, tab) }
    val message by vm.header.collectAsStateWithLifecycle()
    ItemsGrid(vm, sf, emptyText = message)
}

private fun BrowsePage.asItems(): ItemsPage<YTItem> =
    ItemsPage(sections.flatMap { it.items }, continuation ?: sections.lastOrNull()?.continuation)

@Composable
fun LibraryScreen(onLogin: () -> Unit, onAccount: () -> Unit) {
    val graph = AppGraph.get(LocalContext.current)
    val auth by graph.authStore.state.collectAsStateWithLifecycle()
    val sf = rememberScreenFocus()
    if (!auth.isLoggedIn) {
        Column(Modifier.fillMaxSize().padding(top = 80.dp)) {
            EmptyState(stringResource(R.string.library_login_hint)) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Button(onClick = onLogin, modifier = Modifier.restorableFocus(sf, "login", isDefault = true)) { Text(stringResource(R.string.sign_in)) }
                    OutlinedButton(onClick = onAccount, modifier = Modifier.restorableFocus(sf, "account")) { Text(stringResource(R.string.nav_account)) }
                }
            }
        }
        InitialFocus(sf, ready = true)
        return
    }

    var tab by rememberSaveable { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize().padding(top = Dims.ScreenPaddingV)) {
        TabRow(
            selectedTabIndex = tab,
            modifier = Modifier.padding(horizontal = Dims.ScreenPaddingH).focusRestorer(),
        ) {
            LibTab.entries.forEachIndexed { i, t ->
                Tab(
                    selected = tab == i,
                    onFocus = { tab = i },
                    onClick = { tab = i },
                    modifier = Modifier.restorableFocus(sf, "tab/$i", isDefault = i == 0),
                ) { Text(stringResource(t.label), modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
            }
        }
        val t = LibTab.entries[tab]
        if (auth.isOAuthLogin) {
            // Device-code (OAuth) logins: the YouTube Music API rejects their tokens, the TV API serves the library.
            when (t) {
                LibTab.LIKED, LibTab.HISTORY -> TvTrackList(graph.tvApi, t, sf)
                else -> TvGrid(graph.tvApi, t, sf)
            }
        } else {
            when (t) {
                LibTab.LIKED -> LikedSongs(graph.youtube, sf)
                LibTab.HISTORY -> History(graph.youtube, sf)
                else -> LibraryGrid(graph.youtube, t, sf)
            }
        }
    }
    InitialFocus(sf, ready = true)
}

@Composable
private fun LikedSongs(repo: YouTubeRepository, sf: ScreenFocus) {
    val vm: ItemsVm<Unit> = viewModel(key = "lib:liked") {
        ItemsVm(
            first = {
                // The "LM" playlist pages nicely; fall back to the liked-videos browse page.
                repo.call { playlistPage("LM", setLogin = true)?.items ?: error("empty") }
                    .recoverCatching { repo.call { browsePage("FEmusic_liked_videos", setLogin = true).asItems() }.getOrThrow() }
                    .map { Unit to it }
            },
            more = { c -> repo.call { moreItems(c, setLogin = true) } },
        )
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val actions = LocalActions.current
    val listState = rememberLazyListState()
    when {
        state.loading -> LoadingState()
        state.error != null -> ErrorState(state.error, onRetry = vm::reload)
        state.items.isEmpty() -> EmptyState(stringResource(R.string.empty_generic))
        else -> {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize().focusRestorer(), contentPadding = PaddingValues(vertical = 16.dp)) {
                itemsIndexed(state.items, key = { i, it -> "$i:${it.id}" }) { i, item ->
                    TrackRow(
                        item = item,
                        index = i,
                        onClick = { actions.open(item, state.items) },
                        onLongClick = { actions.showMenu(item) },
                        modifier = Modifier.padding(horizontal = Dims.ScreenPaddingH - 12.dp).restorableFocus(sf, "t/$i"),
                    )
                }
                if (state.loadingMore) item { Spinner(Modifier.padding(start = Dims.ScreenPaddingH)) }
            }
            LoadMoreWhenNearEnd(listState, threshold = 8) { vm.loadMore() }
        }
    }
}

@Composable
private fun History(repo: YouTubeRepository, sf: ScreenFocus) {
    val vm: SectionsVm = viewModel(key = "lib:history") {
        SectionsVm(
            first = { repo.call { browsePage("FEmusic_history", setLogin = true) } },
            more = { c -> repo.call { moreSections(c, setLogin = true) } },
        )
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val actions = LocalActions.current
    val listState = rememberLazyListState()
    when {
        state.loading -> LoadingState()
        state.error != null -> ErrorState(state.error, onRetry = vm::reload)
        state.sections.isEmpty() -> EmptyState(stringResource(R.string.empty_generic))
        else -> {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize().focusRestorer(), contentPadding = PaddingValues(vertical = 16.dp)) {
                state.sections.forEachIndexed { si, section ->
                    section.title?.let { title -> item(key = "h$si") { SectionTitle(title) } }
                    itemsIndexed(section.items, key = { i, it -> "$si/$i:${it.id}" }) { i, item ->
                        TrackRow(
                            item = item,
                            onClick = { actions.open(item, section.items) },
                            onLongClick = { actions.showMenu(item) },
                            modifier = Modifier.padding(horizontal = Dims.ScreenPaddingH - 12.dp).restorableFocus(sf, "h/$si/$i"),
                        )
                    }
                }
                if (state.loadingMore) item { Spinner(Modifier.padding(start = Dims.ScreenPaddingH)) }
            }
            LoadMoreWhenNearEnd(listState) { vm.loadMore() }
        }
    }
}

@Composable
private fun LibraryGrid(repo: YouTubeRepository, tab: LibTab, sf: ScreenFocus) {
    val vm: ItemsVm<Unit> = viewModel(key = "lib:${tab.name}") {
        ItemsVm(
            first = { repo.call { Unit to browsePage(tab.browseId, setLogin = true).asItems() } },
            more = { c -> repo.call { moreItems(c, setLogin = true) } },
        )
    }
    ItemsGrid(vm, sf, emptyText = null)
}

@Composable
private fun ItemsGrid(vm: ItemsVm<*>, sf: ScreenFocus, emptyText: String?) {
    val state by vm.state.collectAsStateWithLifecycle()
    val actions = LocalActions.current
    val gridState = rememberLazyGridState()
    when {
        state.loading -> LoadingState()
        state.error != null -> ErrorState(state.error, onRetry = vm::reload)
        state.items.isEmpty() -> EmptyState(emptyText ?: stringResource(R.string.empty_generic))
        else -> {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(Dims.CardSize + 24.dp),
                state = gridState,
                modifier = Modifier.fillMaxSize().focusRestorer(),
                contentPadding = PaddingValues(horizontal = Dims.ScreenPaddingH, vertical = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                itemsIndexed(state.items, key = { i, it -> "$i:${it.id}" }) { i, item ->
                    ItemCard(
                        item = item,
                        onClick = { actions.open(item, state.items) },
                        onLongClick = { actions.showMenu(item) },
                        modifier = Modifier.restorableFocus(sf, "g/$i"),
                    )
                }
                if (state.loadingMore) item { Spinner() }
            }
            GridLoadMore(gridState) { vm.loadMore() }
        }
    }
}

@Composable
private fun GridLoadMore(state: LazyGridState, onLoadMore: () -> Unit) {
    LaunchedEffect(state) {
        snapshotFlow {
            val info = state.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            if (info.totalItemsCount > 0 && last >= info.totalItemsCount - 8) info.totalItemsCount else -1
        }.distinctUntilChanged().collect { if (it > 0) onLoadMore() }
    }
}
