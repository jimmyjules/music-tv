package dev.musictv.playback

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dev.musictv.AppGraph
import dev.musictv.MainActivity
import dev.musictv.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Hosts the ExoPlayer + MediaSession. Media3 promotes this service to a foreground service with a
 * media notification while playing, so music keeps going when the user leaves the app or the
 * Fire TV screensaver starts.
 */
@UnstableApi
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private lateinit var player: ExoPlayer
    private lateinit var components: PlaybackComponents
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var prefetchJob: Job? = null

    /** mediaId of the item that failed recently, and how often it was retried. */
    private var retriedMediaId: String? = null
    private var retries = 0
    private var reportedKey: String? = null

    override fun onCreate() {
        super.onCreate()
        components = PlaybackComponents.get(this)
        val graph = AppGraph.get(this)
        val resolver = components.resolver

        val upstream = YtStreamDataSource.Factory(graph.okHttp, resolver, components.sabr)
        val cached = CacheDataSource.Factory()
            .setCache(components.cache)
            .setUpstreamDataSourceFactory(upstream)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        val dataSourceFactory = ResolvingDataSource.Factory(cached, YtStreamDataSource.CacheKeyResolver(resolver))
        val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory, DefaultExtractorsFactory())
            .setLoadErrorHandlingPolicy(YtLoadErrorPolicy())

        // Audio is tiny (~1 MB per minute): buffer generously so short Wi-Fi or server hiccups on a Fire TV Stick
        // don't interrupt playback (Media3's default only keeps 50 s ahead).
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 120_000,
                /* maxBufferMs = */ 300_000,
                /* bufferForPlaybackMs = */ 1_500,
                /* bufferForPlaybackAfterRebufferMs = */ 4_000,
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        player.addListener(playerListener)

        val sessionActivity = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, player)
            .setCallback(sessionCallback)
            .setSessionActivity(sessionActivity)
            .build()

        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this)
                .setChannelName(R.string.playback_channel_name)
                .build(),
        )

        startHistoryLoop()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = session?.player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0 || p.playbackState == Player.STATE_ENDED) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        session?.run {
            player.removeListener(playerListener)
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }

    private val sessionCallback = object : MediaSession.Callback {
        // MediaItems lose their URI when crossing the controller boundary; rebuild it from mediaId.
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> =
            Futures.immediateFuture(mediaItems.map(MediaItems::withPlaybackUri).toMutableList())
    }

    private val playerListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            // A new play of an item (incl. going back to the same song or repeat-one) counts again in the history.
            reportedKey = null
            prefetchNext()
        }

        override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
            prefetchNext()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) {
                // Playback recovered: allow a fresh retry should this item fail again later.
                if (retriedMediaId == player.currentMediaItem?.mediaId) {
                    retriedMediaId = null
                    retries = 0
                }
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            handleError(error)
        }
    }

    private fun handleError(error: PlaybackException) {
        val item = player.currentMediaItem
        val id = item?.mediaId
        Log.w(TAG, "playback error ${error.errorCodeName} for $id", error)
        if (id != null) components.invalidate(id)
        val title = item?.mediaMetadata?.title?.toString().orEmpty()
        if (id != retriedMediaId) {
            retriedMediaId = id
            retries = 0
        }
        if (id != null && retries < MAX_RETRIES) {
            // Re-resolve (cache invalidated above, broken clients are avoided) and resume at the same position.
            // A short pause gives YouTube/Wi-Fi hiccups time to pass instead of skipping the song right away.
            retries++
            val attempt = retries
            scope.launch {
                delay(RETRY_DELAY_MS * attempt)
                if (player.currentMediaItem?.mediaId == id && player.playerError != null) player.prepare()
            }
            return
        }
        retriedMediaId = null
        retries = 0
        if (player.hasNextMediaItem()) {
            publishError(getString(R.string.playback_error_skipping, title))
            player.seekToNextMediaItem()
            player.prepare()
            player.play()
        } else {
            publishError(getString(R.string.playback_error_track, title))
        }
    }

    private fun publishError(message: String) {
        session?.setSessionExtras(
            Bundle().apply {
                putString(EXTRA_ERROR, message)
                putLong(EXTRA_ERROR_AT, System.currentTimeMillis())
            },
        )
    }

    private fun prefetchNext() {
        val nextIndex = player.nextMediaItemIndex
        if (nextIndex == C.INDEX_UNSET) return
        val nextId = player.getMediaItemAt(nextIndex).mediaId
        if (nextId.isBlank()) return
        prefetchJob?.cancel()
        prefetchJob = scope.launch(Dispatchers.IO) {
            delay(1_500) // let the current track start first
            components.preload(nextId)
        }
    }

    /** Reports a song to YouTube history once it played for ~10 s (logged-in users only). */
    private fun startHistoryLoop() {
        scope.launch {
            while (isActive) {
                delay(2_000)
                if (!player.isPlaying) continue
                val item = player.currentMediaItem ?: continue
                // Same song repeated later counts again: key on the item instance position in the timeline.
                val key = "${player.currentMediaItemIndex}:${item.mediaId}"
                if (key == reportedKey || player.currentPosition < 10_000) continue
                reportedKey = key
                val id = item.mediaId
                launch(Dispatchers.IO) { components.history.report(id) }
            }
        }
    }

    companion object {
        private const val TAG = "PlaybackService"
        private const val MAX_RETRIES = 2
        private const val RETRY_DELAY_MS = 1_000L
        const val EXTRA_ERROR = "musictv.error"
        const val EXTRA_ERROR_AT = "musictv.errorAt"
    }
}
