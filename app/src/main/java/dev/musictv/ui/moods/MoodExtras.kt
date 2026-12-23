package dev.musictv.ui.moods

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.pages.PlaylistItem
import com.metrolist.innertubex.pages.Section
import com.metrolist.innertubex.pages.SongItem
import dev.musictv.R
import dev.musictv.data.moods.CategoryMixBuilder
import dev.musictv.data.moods.MoodCategory
import dev.musictv.data.moods.MoodShelvesLoader
import dev.musictv.ui.LocalActions
import dev.musictv.ui.common.ScreenFocus
import dev.musictv.ui.common.Spinner
import dev.musictv.ui.common.restorableFocus
import dev.musictv.ui.theme.Dims
import dev.musictv.ui.theme.MusicColors
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Browse ID of a mood/genre category page (and its sub pages). */
const val MOOD_CATEGORY_ID = "FEmusic_moods_and_genres_category"

enum class MixStatus { IDLE, BUILDING, FAILED }

data class MoodExtrasState(
    val popular: List<PlaylistItem> = emptyList(),
    val fresh: List<PlaylistItem> = emptyList(),
    val moreCurated: List<PlaylistItem> = emptyList(),
    val mix: MixStatus = MixStatus.IDLE,
)

/** Extra shelves and the dynamic mix for a mood/genre category page. */
class MoodExtrasVm(private val innerTube: InnerTube) : ViewModel() {
    private val _state = MutableStateFlow(MoodExtrasState())
    val state: StateFlow<MoodExtrasState> = _state.asStateFlow()
    private var category: MoodCategory? = null
    private val loader = MoodShelvesLoader(innerTube)

    /** Starts loading the extra shelves once the category page is known. Idempotent. */
    fun init(cat: MoodCategory) {
        if (category != null) return
        category = cat
        val known = cat.playlists.mapTo(HashSet()) { it.playlistId }
        viewModelScope.launch {
            val popular = async { loader.popularCommunity(cat.title) }
            val fresh = async { loader.fresh(cat.title) }
            val curated = async { loader.moreCurated(cat.title) }
            val p = popular.await().filter { it.playlistId !in known }
            _state.update { it.copy(popular = p) }
            val shown = known + p.map { it.playlistId }
            _state.update { it.copy(fresh = fresh.await().filter { f -> f.playlistId !in shown }) }
            _state.update { it.copy(moreCurated = curated.await().filter { c -> c.playlistId !in known }) }
        }
    }

    /** Builds a fresh mix; calls [onReady] with the songs (on the main thread). */
    fun buildMix(onReady: (List<SongItem>) -> Unit) {
        val cat = category ?: return
        if (_state.value.mix == MixStatus.BUILDING) return
        _state.update { it.copy(mix = MixStatus.BUILDING) }
        viewModelScope.launch {
            val songs = runCatching { CategoryMixBuilder(innerTube).build(cat) }.getOrDefault(emptyList())
            _state.update { it.copy(mix = if (songs.isEmpty()) MixStatus.FAILED else MixStatus.IDLE) }
            if (songs.isNotEmpty()) onReady(songs)
        }
    }
}

/** "Dynamic mix" + "Top playlist" buttons at the top of a category page. */
@Composable
fun MoodActionRow(vm: MoodExtrasVm, top: PlaylistItem?, sf: ScreenFocus, isFirst: Boolean) {
    val actions = LocalActions.current
    val state by vm.state.collectAsStateWithLifecycle()
    Row(
        modifier = Modifier.padding(horizontal = Dims.ScreenPaddingH, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Button(
            onClick = { vm.buildMix { songs -> actions.play(songs, 0, radio = true) } },
            modifier = Modifier.restorableFocus(sf, "mood/mix", isDefault = isFirst),
            colors = ButtonDefaults.colors(
                containerColor = MusicColors.Accent,
                contentColor = Color.White,
                focusedContainerColor = Color.White,
                focusedContentColor = Color.Black,
            ),
        ) {
            if (state.mix == MixStatus.BUILDING) Spinner(size = 20.dp) else Icon(Icons.Filled.AutoAwesome, null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(if (state.mix == MixStatus.BUILDING) R.string.mood_mix_building else R.string.mood_mix))
        }
        if (top != null) {
            OutlinedButton(
                onClick = { actions.playPlaylist(top.playlistId, shuffle = true) },
                modifier = Modifier.restorableFocus(sf, "mood/top"),
            ) {
                Icon(Icons.Filled.Shuffle, null, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.mood_top_shuffle, top.title), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        val hint = when (state.mix) {
            MixStatus.FAILED -> stringResource(R.string.mood_mix_failed)
            else -> stringResource(R.string.mood_mix_hint)
        }
        Text(hint, style = MaterialTheme.typography.bodyMedium, color = MusicColors.OnSurfaceDim, maxLines = 2)
    }
}

/** The extra shelves that have data, as [Section]s for the shared Shelf composable. */
@Composable
fun moodExtraSections(state: MoodExtrasState): List<Section> = buildList {
    if (state.popular.isNotEmpty()) add(Section(stringResource(R.string.mood_shelf_popular), state.popular))
    if (state.fresh.isNotEmpty()) add(Section(stringResource(R.string.mood_shelf_fresh), state.fresh))
    if (state.moreCurated.isNotEmpty()) add(Section(stringResource(R.string.mood_shelf_more_curated), state.moreCurated))
}
