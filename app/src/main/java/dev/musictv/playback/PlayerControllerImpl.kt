package dev.musictv.playback

import android.content.Context
import com.metrolist.innertubex.pages.SongItem
import dev.musictv.AppGraph
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** PLACEHOLDER – to be implemented by the playback work package. */
class PlayerControllerImpl(private val context: Context, private val graph: AppGraph) : PlayerController {
    override val state: StateFlow<PlayerUiState> = MutableStateFlow(PlayerUiState())
    override fun playSongs(songs: List<SongItem>, startIndex: Int, radio: Boolean) {}
    override fun playRadio(song: SongItem) {}
    override fun playPlaylist(playlistId: String, shuffle: Boolean) {}
    override fun playNext(song: SongItem) {}
    override fun addToQueue(song: SongItem) {}
    override fun removeFromQueue(index: Int) {}
    override fun skipToQueueIndex(index: Int) {}
    override fun togglePlayPause() {}
    override fun play() {}
    override fun pause() {}
    override fun next() {}
    override fun previous() {}
    override fun seekTo(positionMs: Long) {}
    override fun seekBy(deltaMs: Long) {}
    override fun toggleShuffle() {}
    override fun cycleRepeat() {}
    override fun stop() {}
}
