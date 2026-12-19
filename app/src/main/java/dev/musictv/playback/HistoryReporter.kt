package dev.musictv.playback

import android.util.Log
import com.metrolist.innertubex.extraction.generateClientPlaybackNonce
import com.metrolist.innertubex.models.YouTubeClient
import com.metrolist.innertubex.models.response.PlayerResponse
import dev.musictv.data.YouTubeRepository
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json

/**
 * Best-effort "add to YouTube Music history" for logged-in users: fetches the WEB_REMIX playback
 * tracking URL for the song and calls `registerPlayback` (approach adapted from Metrolist's
 * YouTubePlaybackTracking, GPL-3.0). Never throws.
 */
class HistoryReporter(private val repo: YouTubeRepository) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun report(videoId: String, playlistId: String? = null) {
        if (!repo.isLoggedIn) return
        try {
            val it = repo.innerTube
            if (!it.hasSapCookieAuth()) return
            val cpn = generateClientPlaybackNonce()
            val response = it.player(YouTubeClient.WEB_REMIX, videoId = videoId, playlistId = playlistId)
            if (!response.status.isSuccess()) return
            val player = json.decodeFromString(PlayerResponse.serializer(), response.bodyAsText())
            val url = player.playbackTracking?.videostatsPlaybackUrl?.baseUrl ?: return
            if (!url.startsWith("https://")) return
            val r = it.registerPlayback(YouTubeClient.WEB_REMIX, url = url, cpn = cpn, playlistId = playlistId)
            Log.d(TAG, "registerPlayback status=${r.status.value}")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.w(TAG, "history report failed: ${e::class.simpleName}")
        }
    }

    private companion object {
        const val TAG = "HistoryReporter"
    }
}
