package dev.musictv.playback

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import dev.musictv.AppGraph
import dev.musictv.data.AudioQualitySetting
import kotlinx.coroutines.launch
import java.io.File

/**
 * Process-wide playback singletons (SimpleCache must exist only once per folder, and the
 * resolver cache should survive service restarts).
 */
@UnstableApi
class PlaybackComponents private constructor(context: Context) {
    private val graph = AppGraph.get(context)

    @Volatile
    private var quality: AudioQualitySetting = AudioQualitySetting.HIGH

    val resolver: StreamResolver = StreamResolver(graph.youtube.extractor) { quality }

    val cache: SimpleCache by lazy {
        SimpleCache(
            File(context.cacheDir, "audio"),
            LeastRecentlyUsedCacheEvictor(CACHE_BYTES),
            StandaloneDatabaseProvider(context),
        )
    }

    val sabr: SabrDownloads by lazy { SabrDownloads(graph.httpClient, File(context.cacheDir, "sabr")) }

    /** Forget everything cached for [videoId] (URL and SABR download). */
    fun invalidate(videoId: String) {
        resolver.invalidate(videoId)
        sabr.invalidate(videoId)
    }

    /** Resolve [videoId] ahead of time and, for SABR, start downloading it. */
    suspend fun preload(videoId: String) {
        resolver.prefetch(videoId)
        resolver.cached(videoId)?.let { runCatching { sabr.preload(it) } }
    }

    val history: HistoryReporter by lazy { HistoryReporter(graph.youtube) }

    init {
        graph.appScope.launch { graph.settings.settings.collect { quality = it.audioQuality } }
    }

    companion object {
        private const val CACHE_BYTES = 100L * 1024 * 1024

        @Volatile
        private var instance: PlaybackComponents? = null

        fun get(context: Context): PlaybackComponents =
            instance ?: synchronized(this) {
                instance ?: PlaybackComponents(context.applicationContext).also { instance = it }
            }
    }
}
