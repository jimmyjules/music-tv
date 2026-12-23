package dev.musictv.playback

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.metrolist.innertubex.pages.PageContinuation
import com.metrolist.innertubex.pages.SongItem
import com.metrolist.innertubex.pages.moreQueue
import com.metrolist.innertubex.pages.watchQueue
import dev.musictv.AppGraph
import dev.musictv.R
import dev.musictv.data.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * [PlayerController] backed by a Media3 [MediaController] connected to [PlaybackService].
 * Commands issued before the controller is connected are queued and run once it is.
 * Queue growth (playlist continuations, radio/autoplay) is handled here.
 */
class PlayerControllerImpl(context: Context, private val graph: AppGraph) : PlayerController {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(PlayerUiState())
    override val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    private var controller: MediaController? = null
    private var connecting: ListenableFuture<MediaController>? = null
    private val pending = ArrayDeque<(MediaController) -> Unit>()

    @Volatile
    private var settings = Settings()

    /** Where more songs come from once the queue runs low. */
    private class QueueSource(
        var radio: Boolean,
        var playlistId: String? = null,
        var continuation: PageContinuation? = null,
    ) {
        val triedSeeds = HashSet<String>()
    }

    private var source: QueueSource? = null
    private var generation = 0
    private var loadingMore = false
    private var pollJob: Job? = null
    private var errorJob: Job? = null

    init {
        scope.launch { graph.settings.settings.collect { settings = it } }
    }

    // ---- connection -------------------------------------------------------------------------

    private fun withController(action: (MediaController) -> Unit) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { withController(action) }
            return
        }
        val c = controller
        if (c != null && c.isConnected) {
            runSafely(c, action)
        } else {
            pending.addLast(action)
            connect()
        }
    }

    private fun runSafely(c: MediaController, action: (MediaController) -> Unit) {
        try {
            action(c)
        } catch (e: Exception) {
            Log.w(TAG, "player command failed", e)
        }
    }

    private fun connect() {
        if (connecting != null) return
        val token = SessionToken(appContext, ComponentName(appContext, PlaybackService::class.java))
        val future = MediaController.Builder(appContext, token)
            .setListener(controllerListener)
            .buildAsync()
        connecting = future
        future.addListener({
            connecting = null
            val c = try {
                future.get()
            } catch (e: Exception) {
                Log.e(TAG, "MediaController connection failed", e)
                pending.clear()
                showError(appContext.getString(R.string.playback_error_generic))
                return@addListener
            }
            controller = c
            c.addListener(playerListener)
            while (pending.isNotEmpty()) runSafely(c, pending.removeFirst())
            refreshState(rebuildQueue = true)
            // (Re)connected to a session that is already playing: no IS_PLAYING_CHANGED event will follow.
            updatePolling(c.isPlaying)
        }, ContextCompat.getMainExecutor(appContext))
    }

    private val controllerListener = object : MediaController.Listener {
        override fun onDisconnected(controller: MediaController) {
            controller.removeListener(playerListener)
            if (this@PlayerControllerImpl.controller === controller) this@PlayerControllerImpl.controller = null
            pollJob?.cancel()
            _state.update { it.copy(isPlaying = false, isBuffering = false) }
        }

        override fun onExtrasChanged(controller: MediaController, extras: Bundle) {
            extras.getString(PlaybackService.EXTRA_ERROR)?.let(::showError)
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            refreshState(rebuildQueue = events.contains(Player.EVENT_TIMELINE_CHANGED))
            if (events.containsAny(Player.EVENT_TIMELINE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION)) {
                maybeLoadMore()
            }
            if (events.contains(Player.EVENT_IS_PLAYING_CHANGED)) updatePolling(player.isPlaying)
        }
    }

    // ---- state ------------------------------------------------------------------------------

    /**
     * Copies the controller state into [state]. The queue (hundreds of items for radios) is only rebuilt when the
     * timeline changed: onEvents fires for every loading/position/buffering change, which is costly on a Fire TV.
     */
    private fun refreshState(rebuildQueue: Boolean) {
        val c = controller ?: return
        val count = c.mediaItemCount
        val queue = if (rebuildQueue || _state.value.queue.size != count) {
            val seen = HashMap<String, Int>()
            ArrayList<QueueEntry>(count).also { q ->
                for (i in 0 until count) {
                    val item = c.getMediaItemAt(i)
                    val n = seen.merge(item.mediaId, 1, Int::plus) ?: 1
                    q += QueueEntry(uid = "${item.mediaId}#$n", song = MediaItems.toNowPlaying(item))
                }
            }
        } else {
            _state.value.queue
        }
        val duration = c.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
        val now = c.currentMediaItem?.let { MediaItems.toNowPlaying(it, duration) }
        _state.update {
            it.copy(
                nowPlaying = now,
                isPlaying = c.isPlaying,
                isBuffering = c.playbackState == Player.STATE_BUFFERING,
                positionMs = c.currentPosition.coerceAtLeast(0),
                durationMs = duration.takeIf { d -> d > 0 } ?: now?.durationMs ?: 0L,
                queue = queue,
                currentIndex = if (count == 0) -1 else c.currentMediaItemIndex,
                shuffle = c.shuffleModeEnabled,
                repeat = when (c.repeatMode) {
                    Player.REPEAT_MODE_ALL -> RepeatMode.ALL
                    Player.REPEAT_MODE_ONE -> RepeatMode.ONE
                    else -> RepeatMode.OFF
                },
            )
        }
    }

    private fun updatePolling(playing: Boolean) {
        pollJob?.cancel()
        if (!playing) return
        pollJob = scope.launch {
            while (isActive) {
                // Nobody is watching (app in the background, e.g. after Home): don't wake up twice a second for nothing.
                if (_state.subscriptionCount.value == 0) _state.subscriptionCount.first { it > 0 }
                val c = controller ?: break
                val duration = c.duration.takeIf { it != C.TIME_UNSET && it > 0 }
                _state.update {
                    it.copy(positionMs = c.currentPosition.coerceAtLeast(0), durationMs = duration ?: it.durationMs)
                }
                delay(500)
            }
        }
    }

    private fun showError(message: String) {
        _state.update { it.copy(error = message) }
        errorJob?.cancel()
        errorJob = scope.launch {
            delay(6_000)
            _state.update { if (it.error == message) it.copy(error = null) else it }
        }
    }

    // ---- queue building ---------------------------------------------------------------------

    private fun startQueue(items: List<SongItem>, startIndex: Int, shuffle: Boolean? = null) {
        if (items.isEmpty()) return
        val mediaItems = items.map(MediaItems::fromSong)
        val start = startIndex.coerceIn(0, items.lastIndex)
        withController { c ->
            if (shuffle != null) c.shuffleModeEnabled = shuffle
            c.setMediaItems(mediaItems, start, 0L)
            c.prepare()
            c.play()
        }
    }

    override fun playSongs(songs: List<SongItem>, startIndex: Int, radio: Boolean) {
        generation++
        loadingMore = false
        source = QueueSource(radio = radio)
        startQueue(songs, startIndex)
    }

    override fun playRadio(song: SongItem) {
        generation++
        loadingMore = false
        val g = generation
        val mix = "RDAMVM${song.id}"
        val src = QueueSource(radio = true, playlistId = mix).also { it.triedSeeds += song.id }
        source = src
        startQueue(listOf(song), 0)
        loadingMore = true
        scope.launch {
            try {
                val wq = graph.youtube.call { watchQueue(videoId = song.id, playlistId = mix) }.getOrElse {
                    Log.w(TAG, "radio failed", it)
                    return@launch
                }
                if (g != generation) return@launch
                src.continuation = wq.items.continuation
                val more = wq.items.items.filter { it.id != song.id }
                if (more.isNotEmpty()) withController { c -> c.addMediaItems(more.map(MediaItems::fromSong)) }
            } finally {
                if (g == generation) loadingMore = false
            }
        }
    }

    override fun playPlaylist(playlistId: String, shuffle: Boolean) {
        generation++
        loadingMore = false
        // The old queue must not grow (with this generation) while the playlist loads.
        source = null
        val g = generation
        val pid = playlistId.removePrefix("VL")
        scope.launch {
            val wq = graph.youtube.call { watchQueue(playlistId = pid) }.getOrElse {
                Log.w(TAG, "playlist failed", it)
                if (g == generation) showError(appContext.getString(R.string.playback_error_queue))
                return@launch
            }
            if (g != generation) return@launch
            val items = wq.items.items.toMutableList()
            var cont = wq.items.continuation
            if (shuffle) {
                // Load a few more pages so shuffle covers more than the first page.
                repeat(MAX_SHUFFLE_PAGES) {
                    val c = cont ?: return@repeat
                    val page = graph.youtube.call { moreQueue(c, pid) }.getOrNull() ?: run { cont = null; return@repeat }
                    if (g != generation) return@launch
                    val known = items.mapTo(HashSet()) { it.id }
                    items += page.items.filter { it.id !in known }
                    cont = page.continuation
                }
            }
            if (items.isEmpty()) {
                showError(appContext.getString(R.string.playback_error_queue))
                return@launch
            }
            source = QueueSource(radio = false, playlistId = pid, continuation = cont)
            val start = if (shuffle) items.indices.random() else (wq.currentIndex ?: 0)
            startQueue(items, start, shuffle = shuffle)
        }
    }

    /** Appends more songs when ≤3 are left: playlist continuation first, then radio/autoplay. */
    private fun maybeLoadMore() {
        val c = controller ?: return
        val src = source ?: return
        if (loadingMore || c.mediaItemCount == 0 || c.repeatMode != Player.REPEAT_MODE_OFF) return
        val remaining = c.mediaItemCount - 1 - c.currentMediaItemIndex
        if (remaining > PREFETCH_THRESHOLD) return
        val continuation = src.continuation
        val lastId = c.getMediaItemAt(c.mediaItemCount - 1).mediaId
        val canRadio = (src.radio || settings.autoplayRadio) && lastId !in src.triedSeeds
        if (continuation == null && !canRadio) return
        loadingMore = true
        val g = generation
        val existing = (0 until c.mediaItemCount).mapTo(HashSet()) { c.getMediaItemAt(it).mediaId }
        scope.launch {
            try {
                val (songs, next) = if (continuation != null) {
                    val page = graph.youtube.call { moreQueue(continuation, src.playlistId) }.getOrNull()
                    page?.items.orEmpty() to page?.continuation
                } else {
                    src.triedSeeds += lastId
                    val mix = "RDAMVM$lastId"
                    val wq = graph.youtube.call { watchQueue(videoId = lastId, playlistId = mix) }.getOrNull()
                    if (wq != null) {
                        src.radio = true
                        src.playlistId = mix
                    }
                    wq?.items?.items.orEmpty() to wq?.items?.continuation
                }
                if (g != generation) return@launch
                src.continuation = next
                val fresh = songs.filter { it.id !in existing }.distinctBy { it.id }
                if (fresh.isNotEmpty()) {
                    withController { it.addMediaItems(fresh.map(MediaItems::fromSong)) }
                }
            } finally {
                if (g == generation) loadingMore = false
            }
        }
    }

    // ---- simple commands --------------------------------------------------------------------

    override fun playNext(song: SongItem) {
        withController { c ->
            if (c.mediaItemCount == 0) {
                source = QueueSource(radio = false)
                c.setMediaItem(MediaItems.fromSong(song))
                c.prepare()
                c.play()
            } else {
                c.addMediaItem(c.currentMediaItemIndex + 1, MediaItems.fromSong(song))
            }
        }
    }

    override fun addToQueue(song: SongItem) {
        withController { c ->
            if (c.mediaItemCount == 0) {
                source = QueueSource(radio = false)
                c.setMediaItem(MediaItems.fromSong(song))
                c.prepare()
                c.play()
            } else {
                c.addMediaItem(MediaItems.fromSong(song))
            }
        }
    }

    override fun removeFromQueue(index: Int) = withController { c ->
        if (index in 0 until c.mediaItemCount) c.removeMediaItem(index)
    }

    override fun skipToQueueIndex(index: Int) = withController { c ->
        if (index in 0 until c.mediaItemCount) {
            c.seekToDefaultPosition(index)
            if (c.playbackState == Player.STATE_IDLE) c.prepare()
            c.play()
        }
    }

    override fun togglePlayPause() = withController { c ->
        if (c.isPlaying) c.pause() else resume(c)
    }

    override fun play() = withController(::resume)

    private fun resume(c: MediaController) {
        when (c.playbackState) {
            Player.STATE_IDLE -> c.prepare()
            Player.STATE_ENDED -> c.seekToDefaultPosition()
        }
        c.play()
    }

    override fun pause() = withController { it.pause() }
    override fun next() = withController { it.seekToNext() }
    override fun previous() = withController { it.seekToPrevious() }
    override fun seekTo(positionMs: Long) = withController { it.seekTo(positionMs.coerceAtLeast(0)) }

    override fun seekBy(deltaMs: Long) = withController { c ->
        val duration = c.duration.takeIf { it != C.TIME_UNSET && it > 0 }
        var target = (c.currentPosition + deltaMs).coerceAtLeast(0)
        if (duration != null) target = target.coerceAtMost(duration - 1)
        c.seekTo(target)
    }

    override fun toggleShuffle() = withController { it.shuffleModeEnabled = !it.shuffleModeEnabled }

    override fun cycleRepeat() = withController { c ->
        c.repeatMode = when (c.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    override fun stop() {
        generation++
        loadingMore = false
        source = null
        withController { c ->
            c.stop()
            c.clearMediaItems()
        }
    }

    private companion object {
        const val TAG = "PlayerController"
        const val PREFETCH_THRESHOLD = 3
        const val MAX_SHUFFLE_PAGES = 5
    }
}
