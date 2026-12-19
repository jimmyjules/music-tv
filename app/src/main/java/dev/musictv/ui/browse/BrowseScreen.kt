package dev.musictv.ui.browse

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
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.metrolist.innertubex.pages.browsePage
import com.metrolist.innertubex.pages.moreSections
import dev.musictv.AppGraph
import dev.musictv.R
import dev.musictv.ui.common.EmptyState
import dev.musictv.ui.common.ErrorState
import dev.musictv.ui.common.InitialFocus
import dev.musictv.ui.common.SectionsVm
import dev.musictv.ui.common.Shelf
import dev.musictv.ui.common.ShelfPlaceholder
import dev.musictv.ui.common.Spinner
import dev.musictv.ui.common.rememberScreenFocus
import dev.musictv.ui.home.LoadMoreWhenNearEnd
import dev.musictv.ui.theme.Dims

/** Generic shelf page for any browse ID (charts, moods & genres, a mood, "more" links, new releases …). */
@Composable
fun BrowseScreen(browseId: String, params: String?) {
    val repo = AppGraph.get(LocalContext.current).youtube
    val vm: SectionsVm = viewModel(key = "browse:$browseId:$params") {
        SectionsVm(
            first = { repo.call { browsePage(browseId, params, setLogin = repo.isLoggedIn) } },
            more = { c -> repo.call { moreSections(c, setLogin = repo.isLoggedIn) } },
        )
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val sf = rememberScreenFocus()
    val listState = rememberLazyListState()
    val fallbackTitle = when (browseId) {
        "FEmusic_charts" -> stringResource(R.string.charts)
        "FEmusic_moods_and_genres" -> stringResource(R.string.moods_genres)
        else -> null
    }

    when {
        state.loading -> ShelfPlaceholder(rows = 3, modifier = Modifier.padding(top = 60.dp))
        state.error != null -> ErrorState(state.error, onRetry = vm::reload)
        else -> LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().focusRestorer(),
            contentPadding = PaddingValues(top = Dims.ScreenPaddingV, bottom = 24.dp),
        ) {
            val title = state.title ?: fallbackTitle
            if (title != null) {
                item(key = "title") {
                    Text(
                        title,
                        style = MaterialTheme.typography.headlineLarge,
                        modifier = Modifier.padding(horizontal = Dims.ScreenPaddingH, vertical = 8.dp),
                    )
                }
            }
            if (state.sections.isEmpty()) item { EmptyState(stringResource(R.string.empty_generic)) }
            itemsIndexed(state.sections, key = { i, s -> "s$i:${s.title}" }) { i, section ->
                Shelf(section, sectionKey = "s$i", sf = sf, isFirst = i == 0)
            }
            if (state.loadingMore) item { Spinner(Modifier.padding(start = Dims.ScreenPaddingH)) }
        }
    }
    if (!state.loading && state.error == null) LoadMoreWhenNearEnd(listState) { vm.loadMore() }
    InitialFocus(sf, ready = !state.loading && state.error == null)
}
