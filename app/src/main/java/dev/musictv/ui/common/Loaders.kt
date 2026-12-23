package dev.musictv.ui.common

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metrolist.innertubex.pages.BrowsePage
import com.metrolist.innertubex.pages.PageContinuation
import com.metrolist.innertubex.pages.Section
import com.metrolist.innertubex.pages.YTItem
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Loads one value and keeps it across recompositions/back navigation (scoped to the nav back stack entry). */
class LoadVm<T>(private val loader: suspend () -> Result<T>) : ViewModel() {
    private val _state = MutableStateFlow<Load<T>>(Load.Loading)
    val state: StateFlow<Load<T>> = _state.asStateFlow()
    private var job: Job? = null

    init { reload() }

    fun reload() {
        job?.cancel()
        _state.value = Load.Loading
        job = viewModelScope.launch {
            _state.value = loader().fold({ Load.Ready(it) }, { Load.Error(it.message ?: it::class.simpleName) })
        }
    }
}

/** State of a shelf-based page that can grow via a continuation. */
data class SectionsState(
    val title: String? = null,
    val chips: List<com.metrolist.innertubex.pages.BrowseLink> = emptyList(),
    val sections: List<Section> = emptyList(),
    val continuation: PageContinuation? = null,
    val loading: Boolean = true,
    val loadingMore: Boolean = false,
    val error: String? = null,
)

/** Shelves page (home, browse, charts, moods …) with "load more sections" paging. */
class SectionsVm(
    private val first: suspend () -> Result<BrowsePage>,
    private val more: suspend (PageContinuation) -> Result<BrowsePage>,
) : ViewModel() {
    private val _state = MutableStateFlow(SectionsState())
    val state: StateFlow<SectionsState> = _state.asStateFlow()
    private var job: Job? = null
    private val seen = mutableSetOf<String>()

    init { reload() }

    private var moreJob: Job? = null

    fun reload() {
        job?.cancel()
        // A page of the previous load must not be appended to the reloaded list.
        moreJob?.cancel()
        seen.clear()
        _state.value = SectionsState(loading = true)
        job = viewModelScope.launch {
            first().fold(
                { p -> _state.value = SectionsState(p.title, p.chips, p.sections.filter { it.items.isNotEmpty() }, p.continuation, loading = false) },
                { e -> _state.value = SectionsState(loading = false, error = e.message ?: e::class.simpleName) },
            )
        }
    }

    fun loadMore() {
        val s = _state.value
        val c = s.continuation ?: return
        if (s.loading || s.loadingMore || !seen.add(c.token)) return
        _state.value = s.copy(loadingMore = true)
        moreJob = viewModelScope.launch {
            more(c).fold(
                { p ->
                    val cur = _state.value
                    _state.value = cur.copy(
                        sections = cur.sections + p.sections.filter { it.items.isNotEmpty() },
                        continuation = p.continuation,
                        loadingMore = false,
                    )
                },
                { _state.value = _state.value.copy(loadingMore = false, continuation = null) },
            )
        }
    }
}

data class ItemsState<T>(
    val items: List<T> = emptyList(),
    val continuation: PageContinuation? = null,
    val loading: Boolean = true,
    val loadingMore: Boolean = false,
    val error: String? = null,
)

/** A flat list of items with continuation paging (playlist tracks, search results, library grids). */
class ItemsVm<H>(
    private val first: suspend () -> Result<Pair<H, com.metrolist.innertubex.pages.ItemsPage<YTItem>>>,
    private val more: suspend (PageContinuation) -> Result<com.metrolist.innertubex.pages.ItemsPage<YTItem>>,
) : ViewModel() {
    private val _header = MutableStateFlow<H?>(null)
    val header: StateFlow<H?> = _header.asStateFlow()
    private val _state = MutableStateFlow(ItemsState<YTItem>())
    val state: StateFlow<ItemsState<YTItem>> = _state.asStateFlow()
    private var job: Job? = null
    private val seen = mutableSetOf<String>()

    init { reload() }

    private var moreJob: Job? = null

    fun reload() {
        job?.cancel()
        // A page of the previous load must not be appended to the reloaded list.
        moreJob?.cancel()
        seen.clear()
        _state.value = ItemsState(loading = true)
        job = viewModelScope.launch {
            first().fold(
                { (h, page) ->
                    _header.value = h
                    _state.value = ItemsState(page.items, page.continuation, loading = false)
                },
                { e -> _state.value = ItemsState(loading = false, error = e.message ?: e::class.simpleName) },
            )
        }
    }

    fun loadMore() {
        val s = _state.value
        val c = s.continuation ?: return
        if (s.loading || s.loadingMore || !seen.add(c.token)) return
        _state.value = s.copy(loadingMore = true)
        moreJob = viewModelScope.launch {
            more(c).fold(
                { p ->
                    val cur = _state.value
                    val known = cur.items.mapTo(HashSet()) { it.id }
                    _state.value = cur.copy(
                        items = cur.items + p.items.filter { it.id !in known },
                        continuation = p.continuation,
                        loadingMore = false,
                    )
                },
                { _state.value = _state.value.copy(loadingMore = false, continuation = null) },
            )
        }
    }
}
