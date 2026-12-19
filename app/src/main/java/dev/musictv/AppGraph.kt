package dev.musictv

import android.content.Context
import dev.musictv.auth.AuthStore
import dev.musictv.data.SettingsStore
import dev.musictv.data.YouTubeRepository
import dev.musictv.playback.PlayerController
import dev.musictv.playback.PlayerControllerImpl
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Minimal service locator. Everything app-wide lives here and is created lazily.
 * Access via `AppGraph.get(context)` or `(application as MusicTvApp).graph`.
 */
class AppGraph(val context: Context) {
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val okHttp: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    val httpClient: HttpClient by lazy {
        HttpClient(OkHttp) {
            engine { preconfigured = okHttp }
            // Required by InnerTubeX: authenticated (cookie) POSTs serialize their bodies through this client.
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }
    }

    val settings: SettingsStore by lazy { SettingsStore(context) }
    val authStore: AuthStore by lazy { AuthStore(context, appScope) }
    val youtube: YouTubeRepository by lazy { YouTubeRepository(httpClient, authStore, settings, appScope) }
    val player: PlayerController by lazy { PlayerControllerImpl(context, this) }

    companion object {
        fun get(context: Context): AppGraph = (context.applicationContext as MusicTvApp).graph
    }
}
