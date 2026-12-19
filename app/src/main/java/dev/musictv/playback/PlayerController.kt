package dev.musictv.playback

import com.metrolist.innertubex.pages.SongItem
import kotlinx.coroutines.flow.StateFlow

/** What the UI needs to know about the current track. */
data class NowPlaying(
    val videoId: String,
    val title: String,
    val artist: String,
    val artworkUrl: String?,
    val durationMs: Long,
    val albumId: String? = null,
    val artistId: String? = null,
)

data class QueueEntry(val uid: String, val song: NowPlaying)

enum class RepeatMode { OFF, ALL, ONE }

data class PlayerUiState(
    val nowPlaying: NowPlaying? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val queue: List<QueueEntry> = emptyList(),
    val currentIndex: Int = -1,
    val shuffle: Boolean = false,
    val repeat: RepeatMode = RepeatMode.OFF,
    val error: String? = null,
)

/**
 * App-wide playback API. Implementation connects to PlaybackService via a Media3 MediaController.
 * All methods are safe to call from the main thread.
 */
interface PlayerController {
    /** Updated at least every 500 ms while playing. */
    val state: StateFlow<PlayerUiState>

    /** Replace the queue with [songs] and start at [startIndex]. If [radio] is true, the queue keeps growing with related songs. */
    fun playSongs(songs: List<SongItem>, startIndex: Int = 0, radio: Boolean = false)

    /** Start a radio (YouTube Music "watch queue") based on a song. */
    fun playRadio(song: SongItem)

    /** Play a whole playlist/album by its playlistId (e.g. "OLAK5uy_…", "PL…", "RDAMVM…"). */
    fun playPlaylist(playlistId: String, shuffle: Boolean = false)

    fun playNext(song: SongItem)
    fun addToQueue(song: SongItem)
    fun removeFromQueue(index: Int)
    fun skipToQueueIndex(index: Int)

    fun togglePlayPause()
    fun play()
    fun pause()
    fun next()
    fun previous()
    fun seekTo(positionMs: Long)
    fun seekBy(deltaMs: Long)
    fun toggleShuffle()
    fun cycleRepeat()
    fun stop()
}
