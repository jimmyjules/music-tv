package dev.musictv.ui.search

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.FilterChip
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.metrolist.innertubex.pages.PageContinuation
import com.metrolist.innertubex.pages.SearchFilter
import com.metrolist.innertubex.pages.Section
import com.metrolist.innertubex.pages.SongItem
import com.metrolist.innertubex.pages.EpisodeItem
import com.metrolist.innertubex.pages.moreSearchResults
import com.metrolist.innertubex.pages.searchPage
import dev.musictv.AppGraph
import dev.musictv.R
import dev.musictv.data.YouTubeRepository
import dev.musictv.ui.LocalActions
import dev.musictv.ui.MenuButton
import dev.musictv.ui.common.EmptyState
import dev.musictv.ui.common.ErrorState
import dev.musictv.ui.common.InitialFocus
import dev.musictv.ui.common.LoadingState
import dev.musictv.ui.common.ScreenFocus
import dev.musictv.ui.common.SectionTitle
import dev.musictv.ui.common.Shelf
import dev.musictv.ui.common.Spinner
import dev.musictv.ui.common.TrackRow
import dev.musictv.ui.common.rememberScreenFocus
import dev.musictv.ui.common.restorableFocus
import dev.musictv.ui.common.safeRequest
import dev.musictv.ui.home.LoadMoreWhenNearEnd
import dev.musictv.ui.theme.Dims
import dev.musictv.ui.theme.MusicColors
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch

data class SearchResults(
    val sections: List<Section> = emptyList(),
    val continuation: PageContinuation? = null,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val error: String? = null,
)

/** Filters offered as chips; null = all. */
private val filters: List<Pair<SearchFilter?, Int>> = listOf(
    null to R.string.filter_all,
    SearchFilter.SONGS to R.string.filter_songs,
    SearchFilter.ALBUMS to R.string.filter_albums,
    SearchFilter.ARTISTS to R.string.filter_artists,
    SearchFilter.FEATURED_PLAYLISTS to R.string.filter_playlists,
    SearchFilter.VIDEOS to R.string.filter_videos,
)

@OptIn(FlowPreview::class)
class SearchVm(private val repo: YouTubeRepository, val history: SearchHistory) : ViewModel() {
    val text = MutableStateFlow("")
    private val _submitted = MutableStateFlow<String?>(null)
    val submitted: StateFlow<String?> = _submitted.asStateFlow()
    private val _filter = MutableStateFlow<SearchFilter?>(null)
    val filter: StateFlow<SearchFilter?> = _filter.asStateFlow()
    private val _suggestions = MutableStateFlow<List<String>>(emptyList())
    val suggestions: StateFlow<List<String>> = _suggestions.asStateFlow()
    private val _results = MutableStateFlow(SearchResults())
    val results: StateFlow<SearchResults> = _results.asStateFlow()
    private var job: Job? = null
    private val seen = mutableSetOf<String>()

    init {
        viewModelScope.launch {
            text.debounce(300).collectLatest { q ->
                _suggestions.value = if (q.isBlank() || q == _submitted.value) emptyList()
                else repo.call { querySuggestions(q) }.getOrDefault(emptyList())
            }
        }
    }

    fun submit(q: String) {
        val query = q.trim()
        if (query.isEmpty()) return
        text.value = query
        _submitted.value = query
        _suggestions.value = emptyList()
        viewModelScope.launch { history.add(query) }
        run()
    }

    fun setFilter(f: SearchFilter?) {
        if (_filter.value == f) return
        _filter.value = f
        if (_submitted.value != null) run()
    }

    fun clearResults() {
        job?.cancel()
        _submitted.value = null
        _results.value = SearchResults()
    }

    fun run() {
        val q = _submitted.value ?: return
        val f = _filter.value
        job?.cancel()
        seen.clear()
        _results.value = SearchResults(loading = true)
        job = viewModelScope.launch {
            repo.call { searchPage(q, f) }.fold(
                { p -> _results.value = SearchResults(p.sections.filter { it.items.isNotEmpty() }, p.continuation ?: p.sections.lastOrNull()?.continuation) },
                { e -> _results.value = SearchResults(error = e.message ?: e::class.simpleName) },
            )
        }
    }

    fun loadMore() {
        val s = _results.value
        val c = s.continuation ?: return
        if (s.loading || s.loadingMore || !seen.add(c.token)) return
        _results.value = s.copy(loadingMore = true)
        viewModelScope.launch {
            repo.call { moreSearchResults(c) }.fold(
                { p ->
                    val cur = _results.value
                    val secs = cur.sections.toMutableList()
                    if (secs.isNotEmpty()) {
                        val last = secs.removeAt(secs.lastIndex)
                        secs += last.copy(items = last.items + p.items)
                    } else {
                        secs += Section(null, p.items)
                    }
                    _results.value = cur.copy(sections = secs, continuation = p.continuation, loadingMore = false)
                },
                { _results.value = _results.value.copy(loadingMore = false, continuation = null) },
            )
        }
    }
}

@OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)
@Composable
fun SearchScreen() {
    val ctx = LocalContext.current
    val graph = AppGraph.get(ctx)
    val vm: SearchVm = viewModel { SearchVm(graph.youtube, SearchHistory(ctx.applicationContext)) }
    val text by vm.text.collectAsStateWithLifecycle()
    val submitted by vm.submitted.collectAsStateWithLifecycle()
    val filter by vm.filter.collectAsStateWithLifecycle()
    val suggestions by vm.suggestions.collectAsStateWithLifecycle()
    val results by vm.results.collectAsStateWithLifecycle()
    val recent by vm.history.recent.collectAsStateWithLifecycle(initialValue = emptyList())
    val sf = rememberScreenFocus()
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val fieldRequester = remember { FocusRequester() }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().focusRestorer(),
        contentPadding = PaddingValues(top = Dims.ScreenPaddingV, bottom = 24.dp),
    ) {
        item(key = "field") {
            SearchField(
                value = text,
                onValueChange = { vm.text.value = it },
                onSubmit = { vm.submit(it) },
                modifier = Modifier
                    .padding(horizontal = Dims.ScreenPaddingH)
                    .focusRequester(fieldRequester)
                    .restorableFocus(sf, "field", isDefault = true),
            )
        }
        item(key = "filters") {
            LazyRow(
                contentPadding = PaddingValues(horizontal = Dims.ScreenPaddingH, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.focusRestorer(),
            ) {
                itemsIndexed(filters, key = { i, _ -> i }) { i, (f, label) ->
                    FilterChip(
                        selected = filter == f,
                        onClick = { vm.setFilter(f) },
                        modifier = Modifier.restorableFocus(sf, "filter/$i"),
                    ) { Text(stringResource(label)) }
                }
            }
        }
        if (submitted == null || suggestions.isNotEmpty()) {
            // Suggestions while typing, otherwise the recent searches.
            if (suggestions.isNotEmpty()) {
                item(key = "sugg-title") { SectionTitle(stringResource(R.string.suggestions)) }
                itemsIndexed(suggestions, key = { i, s -> "sg$i:$s" }) { i, s ->
                    MenuButton(Icons.Filled.Search, s, onClick = { vm.submit(s) }, modifier = Modifier.padding(horizontal = Dims.ScreenPaddingH - 14.dp).restorableFocus(sf, "sugg/$i"))
                }
            } else if (submitted == null) {
                if (recent.isEmpty()) {
                    item(key = "hint") { EmptyState(stringResource(R.string.search_hint)) }
                } else {
                    item(key = "recent-title") { SectionTitle(stringResource(R.string.recent_searches)) }
                    itemsIndexed(recent, key = { i, s -> "r$i:$s" }) { i, s ->
                        MenuButton(Icons.Filled.History, s, onClick = { vm.submit(s) }, modifier = Modifier.padding(horizontal = Dims.ScreenPaddingH - 14.dp).restorableFocus(sf, "recent/$i"))
                    }
                    item(key = "recent-clear") {
                        MenuButton(
                            Icons.Filled.DeleteSweep,
                            stringResource(R.string.clear_history),
                            onClick = { scope.launch { vm.history.clear() } },
                            modifier = Modifier.padding(horizontal = Dims.ScreenPaddingH - 14.dp).restorableFocus(sf, "recent/clear"),
                        )
                    }
                }
            }
        }
        if (submitted != null && suggestions.isEmpty()) {
            when {
                results.loading -> item(key = "loading") { Box(Modifier.fillMaxWidth().height(200.dp)) { LoadingState() } }
                results.error != null -> item(key = "error") { Box(Modifier.fillMaxWidth().height(320.dp)) { ErrorState(results.error, onRetry = vm::run) } }
                results.sections.isEmpty() -> item(key = "empty") { EmptyState(stringResource(R.string.no_results)) }
                else -> resultSections(results.sections, sf)
            }
            if (results.loadingMore) item(key = "more") { Spinner(Modifier.padding(start = Dims.ScreenPaddingH)) }
        }
    }
    LoadMoreWhenNearEnd(listState, threshold = 6) { vm.loadMore() }
    InitialFocus(sf, ready = true, fallback = fieldRequester)
}

/** Song sections become track lists; everything else a shelf of cards. */
private fun androidx.compose.foundation.lazy.LazyListScope.resultSections(sections: List<Section>, sf: ScreenFocus) {
    sections.forEachIndexed { si, section ->
        // Sections containing songs (incl. the big mixed "all" section) are rows; pure album/artist shelves are cards.
        val hasSongs = section.items.any { it is SongItem || it is EpisodeItem }
        if (hasSongs || sections.size == 1) {
            section.title?.let { t -> item(key = "rt$si") { SectionTitle(t) } }
            itemsIndexed(section.items, key = { i, it -> "r$si/$i:${it.id}" }) { i, item ->
                val actions = LocalActions.current
                TrackRow(
                    item = item,
                    onClick = { actions.open(item, section.items, radio = true) },
                    onLongClick = { actions.showMenu(item) },
                    modifier = Modifier.padding(horizontal = Dims.ScreenPaddingH - 12.dp).restorableFocus(sf, "res/$si/$i"),
                )
            }
        } else {
            item(key = "rs$si") { Shelf(section, sectionKey = "res/$si", sf = sf) }
        }
    }
}

/**
 * TV-friendly search field: a focusable box; pressing OK starts editing (Fire TV shows its keyboard),
 * the keyboard's Search action submits and returns to D-pad navigation.
 */
@Composable
private fun SearchField(value: String, onValueChange: (String) -> Unit, onSubmit: (String) -> Unit, modifier: Modifier = Modifier) {
    var editing by remember { mutableStateOf(false) }
    var refocus by remember { mutableStateOf(false) }
    val inner = remember { FocusRequester() }
    val outer = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val shape = RoundedCornerShape(28.dp)
    LaunchedEffect(editing) {
        if (editing) {
            inner.safeRequest()
            keyboard?.show()
        } else if (refocus) {
            // Search action: give D-pad focus back to the field box.
            refocus = false
            outer.safeRequest(3)
        }
    }
    Surface(
        onClick = { editing = true },
        modifier = modifier.focusRequester(outer).fillMaxWidth().height(56.dp),
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.01f),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, MusicColors.OnSurfaceDim.copy(alpha = 0.4f)), shape = shape),
            focusedBorder = Border(BorderStroke(3.dp, MusicColors.Focus), shape = shape),
        ),
        colors = ClickableSurfaceDefaults.colors(containerColor = MusicColors.Surface, focusedContainerColor = MusicColors.SurfaceVariant),
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Search, null, tint = MusicColors.OnSurfaceDim, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(14.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) {
                    Text(stringResource(R.string.search_placeholder), color = MusicColors.OnSurfaceDim, style = MaterialTheme.typography.titleMedium)
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.titleMedium.copy(color = Color.White),
                    cursorBrush = SolidColor(MusicColors.Accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {
                        keyboard?.hide()
                        refocus = true
                        editing = false
                        onSubmit(value)
                    }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(inner)
                        .focusProperties { canFocus = editing }
                        .onFocusChanged { if (!it.isFocused && editing) editing = false },
                )
            }
        }
    }
}
