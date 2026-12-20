package dev.musictv.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.Mood
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.FilterChip
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.metrolist.innertubex.pages.browsePage
import com.metrolist.innertubex.pages.home
import com.metrolist.innertubex.pages.moreSections
import dev.musictv.AppGraph
import dev.musictv.R
import dev.musictv.ui.LocalActions
import dev.musictv.ui.Routes
import dev.musictv.ui.common.EmptyState
import dev.musictv.ui.common.ErrorState
import dev.musictv.ui.common.InitialFocus
import dev.musictv.ui.common.SectionsVm
import dev.musictv.ui.common.Shelf
import dev.musictv.ui.common.ShelfPlaceholder
import dev.musictv.ui.common.Spinner
import dev.musictv.ui.common.rememberScreenFocus
import dev.musictv.ui.common.restorableFocus
import dev.musictv.ui.theme.Dims
import kotlinx.coroutines.flow.distinctUntilChanged

@OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)
@Composable
fun HomeScreen() {
    val graph = AppGraph.get(LocalContext.current)
    val repo = graph.youtube
    val auth by graph.authStore.state.collectAsStateWithLifecycle()
    // Personalized YT Music home needs a cookie login; OAuth (device code) logins get the public home.
    val loggedIn = auth.isCookieLogin
    var chipParams by rememberSaveable { mutableStateOf<String?>(null) }
    val vm: SectionsVm = viewModel(key = "home:$loggedIn:$chipParams") {
        SectionsVm(
            first = {
                if (loggedIn) repo.call { browsePage("FEmusic_home", chipParams, setLogin = true) }
                else repo.call { home(chipParams) }
            },
            more = { c -> repo.call { moreSections(c, setLogin = loggedIn) } },
        )
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val actions = LocalActions.current
    val sf = rememberScreenFocus()
    val listState = rememberLazyListState()

    // Keep the chips of the last loaded page visible while a chip's page loads, so the focused chip stays.
    var chips by remember { mutableStateOf(state.chips) }
    LaunchedEffect(state.chips) { if (state.chips.isNotEmpty()) chips = state.chips }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().focusRestorer(),
        contentPadding = PaddingValues(top = Dims.ScreenPaddingV, bottom = 24.dp),
    ) {
        item(key = "chips") {
            LazyRow(
                contentPadding = PaddingValues(horizontal = Dims.ScreenPaddingH, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.focusRestorer(),
            ) {
                item(key = "charts") {
                    FilterChip(
                        selected = false,
                        onClick = { actions.navigate(Routes.browse("FEmusic_charts")) },
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.TrendingUp, null) },
                        modifier = Modifier.restorableFocus(sf, "chip/charts"),
                    ) { Text(stringResource(R.string.charts)) }
                }
                item(key = "moods") {
                    FilterChip(
                        selected = false,
                        onClick = { actions.navigate(Routes.browse("FEmusic_moods_and_genres")) },
                        leadingIcon = { Icon(Icons.Filled.Mood, null) },
                        modifier = Modifier.restorableFocus(sf, "chip/moods"),
                    ) { Text(stringResource(R.string.moods_genres)) }
                }
                itemsIndexed(chips, key = { i, c -> "c$i:${c.title}" }) { i, chip ->
                    val selected = chip.params != null && chip.params == chipParams
                    FilterChip(
                        selected = selected,
                        onClick = { chipParams = if (selected) null else chip.params },
                        modifier = Modifier.restorableFocus(sf, "chip/$i"),
                    ) { Text(chip.title) }
                }
            }
        }
        when {
            state.loading -> item(key = "loading") { ShelfPlaceholder(rows = 3, modifier = Modifier.padding(top = 8.dp)) }
            state.error != null -> item(key = "error") {
                Box(Modifier.fillMaxWidth().height(360.dp)) { ErrorState(state.error, onRetry = vm::reload) }
            }
            state.sections.isEmpty() -> item(key = "empty") { EmptyState(stringResource(R.string.empty_home)) }
            else -> itemsIndexed(state.sections, key = { i, s -> "s$i:${s.title}" }) { i, section ->
                Shelf(section, sectionKey = "s$i", sf = sf, isFirst = i == 0)
            }
        }
        if (state.loadingMore) {
            item(key = "more") { Spinner(Modifier.padding(start = Dims.ScreenPaddingH, top = 8.dp)) }
        }
    }
    LoadMoreWhenNearEnd(listState) { vm.loadMore() }
    InitialFocus(sf, ready = !state.loading && state.error == null)
}

/** Calls [onLoadMore] when the last visible item is close to the end of the list. */
@Composable
fun LoadMoreWhenNearEnd(listState: LazyListState, threshold: Int = 3, onLoadMore: () -> Unit) {
    LaunchedEffect(listState) {
        snapshotFlow {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            // Emit the item count while near the end, so a grown list that is still short triggers again.
            if (info.totalItemsCount > 0 && last >= info.totalItemsCount - threshold) info.totalItemsCount else -1
        }.distinctUntilChanged().collect { if (it > 0) onLoadMore() }
    }
}
