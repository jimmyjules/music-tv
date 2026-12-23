package dev.musictv.ui.search

import androidx.compose.foundation.focusGroup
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.FilterChip
import androidx.tv.material3.Text
import com.metrolist.innertubex.pages.EpisodeItem
import com.metrolist.innertubex.pages.PageContinuation
import com.metrolist.innertubex.pages.SearchFilter
import com.metrolist.innertubex.pages.Section
import com.metrolist.innertubex.pages.SongItem
import com.metrolist.innertubex.pages.moreSearchResults
import com.metrolist.innertubex.pages.searchPage
import dev.musictv.AppGraph
import dev.musictv.R
import dev.musictv.data.YouTubeRepository
import dev.musictv.ui.LocalActions
import dev.musictv.ui.MenuButton
import dev.musictv.ui.common.EmptyState
import dev.musictv.ui.common.ErrorState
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
            text.debounce(250).collectLatest { raw ->
                val q = raw.trim()
                _suggestions.value = if (q.isEmpty() || q == _submitted.value) emptyList()
                else repo.call { querySuggestions(q) }.getOrDefault(emptyList())
            }
        }
    }

    /** Applies an on-screen keyboard key to the query. */
    fun key(k: KbKey) {
        text.value = QueryEditor.apply(text.value, k)
    }

    /** Text from the system IME / voice input. */
    fun setText(t: String) {
        text.value = QueryEditor.fromIme(t)
    }

    /** Runs the search; returns false for an empty query. */
    fun submit(q: String): Boolean {
        val query = q.trim()
        if (query.isEmpty()) return false
        text.value = query
        _submitted.value = query
        _suggestions.value = emptyList()
        viewModelScope.launch { history.add(query) }
        run()
        return true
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

/** Which side of the search screen had focus last (for restoring focus when coming back). */
private const val AREA_KB = "kb"
private const val AREA_PANE = "pane"

/**
 * Search page laid out like YouTube on TV: query + on-screen keyboard on the left, suggestions /
 * recent searches / results on the right. The system IME is optional (keyboard key).
 *
 * D-pad: arrows move between keys, OK types, holding OK on delete clears. Search (or a suggestion)
 * runs the search and focuses the first result. Back in the right pane returns to the keyboard;
 * Back on the keyboard is handled by the app shell (drawer, then Home).
 */
@OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)
@Composable
fun SearchScreen() {
    val ctx = LocalContext.current
    val graph = AppGraph.get(ctx)
    val vm: SearchVm = viewModel { SearchVm(graph.youtube, SearchHistory(ctx.applicationContext)) }
    val sf = rememberScreenFocus()
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val kb = remember { SearchFocus() }
    var imeEditing by remember { mutableStateOf(false) }
    var lastArea by rememberSaveable { mutableStateOf(AREA_KB) }

    // Stable callbacks: the keys never recompose while typing.
    val runSearch: (String) -> Unit = remember(vm) {
        { q ->
            if (vm.submit(q)) {
                kb.pendingResultFocus = true
                scope.launch { listState.scrollToItem(0) }
            }
        }
    }
    val onKey: (KbKey) -> Unit = remember(vm) {
        { k ->
            when (k) {
                KbKey.Search -> runSearch(vm.text.value)
                KbKey.SystemKeyboard -> imeEditing = true
                else -> vm.key(k)
            }
        }
    }
    // refocus = false when the D-pad already moved focus elsewhere (no jump back to the key).
    val leaveIme: (Boolean) -> Unit = remember {
        { refocus ->
            if (imeEditing) {
                imeEditing = false
                if (refocus) scope.launch { kb.imeKey.safeRequest() }
            }
        }
    }

    Row(
        Modifier
            .fillMaxSize()
            .padding(start = 32.dp, end = 16.dp, top = Dims.ScreenPaddingV)
            .onKeyEvent { e ->
                // Hardware keyboards / remotes with letter keys type directly (only when nothing else used the key).
                if (imeEditing || e.type != KeyEventType.KeyDown) return@onKeyEvent false
                when {
                    e.key == Key.Backspace -> { vm.key(KbKey.Backspace); true }
                    e.key == Key.Spacebar -> { vm.key(KbKey.Space); true }
                    else -> {
                        val cp = e.utf16CodePoint
                        val ch = if (cp in 1..0xFFFF) cp.toChar() else null
                        if (ch != null && ch.isLetterOrDigit()) { vm.key(KbKey.Char(ch)); true } else false
                    }
                }
            },
    ) {
        Column(
            Modifier
                .width(400.dp)
                .onFocusChanged { if (it.hasFocus) lastArea = AREA_KB }
                .focusGroup(),
        ) {
            QueryDisplay(
                text = vm.text,
                imeEditing = imeEditing,
                onImeText = vm::setText,
                onImeSearch = {
                    leaveIme(true)
                    runSearch(vm.text.value)
                },
                onImeDone = leaveIme,
            )
            Spacer(Modifier.height(14.dp))
            SearchKeyboard(
                onKey = onKey,
                defaultKeyRequester = kb.defaultKey,
                imeKeyRequester = kb.imeKey,
                modifier = Modifier.focusRequester(kb.keyboard).onFocusChanged { kb.keyboardFocused = it.hasFocus },
            )
        }
        Spacer(Modifier.width(28.dp))
        Box(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .onFocusChanged { if (it.hasFocus) lastArea = AREA_PANE }
                .focusGroup()
                .onPreviewKeyEvent { e ->
                    // Back in the right pane: return to the keyboard (at the last used key) instead of leaving.
                    if (e.key != Key.Back) return@onPreviewKeyEvent false
                    if (e.type == KeyEventType.KeyUp) scope.launch { kb.focusKeyboard() }
                    true
                },
        ) {
            RightPane(vm, sf, kb, listState, runSearch)
        }
    }
    LoadMoreWhenNearEnd(listState, threshold = 6) { vm.loadMore() }

    // Initial focus: the keyboard; coming back from a detail page: the element that was focused.
    LaunchedEffect(Unit) {
        delay(16)
        if (lastArea == AREA_PANE && sf.lastKey != null && sf.requester.safeRequest(8)) return@LaunchedEffect
        kb.focusKeyboard()
    }
}

/** Focus handles shared between the keyboard and the right pane. */
@Stable
private class SearchFocus {
    val keyboard = FocusRequester()
    val defaultKey = FocusRequester()
    val imeKey = FocusRequester()
    val chips = FocusRequester()
    val firstResult = FocusRequester()
    var keyboardFocused by mutableStateOf(false)
    /** Set by a search; the result pane moves focus to the first result once it has loaded. */
    var pendingResultFocus by mutableStateOf(false)

    suspend fun focusKeyboard() {
        if (!keyboard.safeRequest(4)) defaultKey.safeRequest()
    }
}

@OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)
@Composable
private fun RightPane(vm: SearchVm, sf: ScreenFocus, kb: SearchFocus, listState: LazyListState, runSearch: (String) -> Unit) {
    val text by vm.text.collectAsStateWithLifecycle()
    val submitted by vm.submitted.collectAsStateWithLifecycle()
    val q = text.trim()
    when {
        q.isEmpty() -> RecentPane(vm, sf, kb, runSearch)
        submitted != null && q == submitted -> ResultsPane(vm, sf, kb, listState)
        else -> SuggestionsPane(vm, q, sf, runSearch)
    }
}

@Composable
private fun RecentPane(vm: SearchVm, sf: ScreenFocus, kb: SearchFocus, runSearch: (String) -> Unit) {
    val recent by vm.history.recent.collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()
    if (recent.isEmpty()) {
        EmptyState(stringResource(R.string.search_hint))
        return
    }
    LazyColumn(Modifier.fillMaxSize().focusRestorer(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item(key = "recent-title") { SectionTitle(stringResource(R.string.recent_searches), horizontalPadding = 14.dp) }
        itemsIndexed(recent, key = { _, s -> "r:$s" }) { i, s ->
            MenuButton(Icons.Filled.History, s, onClick = { runSearch(s) }, modifier = Modifier.restorableFocus(sf, "recent/$i"))
        }
        item(key = "recent-clear") {
            MenuButton(
                Icons.Filled.DeleteSweep,
                stringResource(R.string.clear_history),
                onClick = {
                    scope.launch {
                        // The focused button disappears: give focus back to the keyboard first.
                        kb.focusKeyboard()
                        vm.history.clear()
                    }
                },
                modifier = Modifier.restorableFocus(sf, "recent/clear"),
            )
        }
    }
}

@Composable
private fun SuggestionsPane(vm: SearchVm, q: String, sf: ScreenFocus, runSearch: (String) -> Unit) {
    val suggestions by vm.suggestions.collectAsStateWithLifecycle()
    LazyColumn(Modifier.fillMaxSize().focusRestorer(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item(key = "sugg-title") { SectionTitle(stringResource(R.string.suggestions), horizontalPadding = 14.dp) }
        // The typed text itself is always the first entry, so the right side is usable before suggestions arrive.
        item(key = "sugg-typed") {
            MenuButton(Icons.Filled.Search, stringResource(R.string.search_for, q), onClick = { runSearch(q) }, modifier = Modifier.restorableFocus(sf, "sugg/typed"))
        }
        val list = suggestions.filterNot { it.equals(q, ignoreCase = true) }
        itemsIndexed(list, key = { i, s -> "sg$i:$s" }) { i, s ->
            MenuButton(Icons.Filled.Search, s, onClick = { runSearch(s) }, modifier = Modifier.restorableFocus(sf, "sugg/$i"))
        }
    }
}

@OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)
@Composable
private fun ResultsPane(vm: SearchVm, sf: ScreenFocus, kb: SearchFocus, listState: LazyListState) {
    val filter by vm.filter.collectAsStateWithLifecycle()
    val results by vm.results.collectAsStateWithLifecycle()

    // After a search: focus the first result once loaded. While loading, park focus on the filter chips
    // if the focused element (a suggestion) just disappeared; a focused keyboard key is left alone.
    LaunchedEffect(kb.pendingResultFocus, results.loading, results.sections, results.error) {
        if (!kb.pendingResultFocus) return@LaunchedEffect
        if (results.loading) {
            if (!kb.keyboardFocused) kb.chips.safeRequest()
            return@LaunchedEffect
        }
        kb.pendingResultFocus = false
        if (results.sections.isEmpty() || !kb.firstResult.safeRequest()) {
            if (!kb.keyboardFocused) kb.chips.safeRequest()
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().focusRestorer(),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        item(key = "filters") {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.focusRequester(kb.chips).focusRestorer(),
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
        when {
            results.loading -> item(key = "loading") { Box(Modifier.fillMaxWidth().height(200.dp)) { LoadingState() } }
            results.error != null -> item(key = "error") { Box(Modifier.fillMaxWidth().height(320.dp)) { ErrorState(results.error, onRetry = vm::run) } }
            results.sections.isEmpty() -> item(key = "empty") { EmptyState(stringResource(R.string.no_results)) }
            else -> resultSections(results.sections, sf, kb.firstResult)
        }
        if (results.loadingMore) item(key = "more") { Spinner(Modifier.padding(start = 14.dp)) }
    }
}

/** Song sections become track lists; everything else a shelf of cards. The very first result gets [first]. */
private fun LazyListScope.resultSections(sections: List<Section>, sf: ScreenFocus, first: FocusRequester) {
    sections.forEachIndexed { si, section ->
        // Sections containing songs (incl. the big mixed "all" section) are rows; pure album/artist shelves are cards.
        val hasSongs = section.items.any { it is SongItem || it is EpisodeItem }
        if (hasSongs || sections.size == 1) {
            section.title?.let { t -> item(key = "rt$si") { SectionTitle(t, horizontalPadding = 14.dp) } }
            itemsIndexed(section.items, key = { i, it -> "r$si/$i:${it.id}" }) { i, item ->
                val actions = LocalActions.current
                val m = if (si == 0 && i == 0) Modifier.focusRequester(first) else Modifier
                TrackRow(
                    item = item,
                    onClick = { actions.open(item, section.items, radio = true) },
                    onLongClick = { actions.showMenu(item) },
                    modifier = m.restorableFocus(sf, "res/$si/$i"),
                )
            }
        } else {
            item(key = "rs$si") {
                Shelf(section, sectionKey = "res/$si", sf = sf, modifier = if (si == 0) Modifier.focusRequester(first) else Modifier)
            }
        }
    }
}
