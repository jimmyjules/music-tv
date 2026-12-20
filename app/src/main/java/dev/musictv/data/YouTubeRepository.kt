package dev.musictv.data

import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.cipher.PlayerConfigRepository
import com.metrolist.innertubex.cipher.RemotePlayerConfigStore
import com.metrolist.innertubex.cipher.YouTubeCipherService
import com.metrolist.innertubex.extraction.InnerTubeExtractor
import com.metrolist.innertubex.extraction.YtConfigParserImpl
import com.metrolist.innertubex.models.YouTubeLocale
import dev.musictv.auth.AuthStore
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Single entry point to YouTube Music (InnerTubeX).
 *
 * UI/feature code calls the InnerTubeX page extension functions on [innerTube], always through [call]
 * so work runs on IO and failures become [Result]s:
 *
 * ```
 * val home = repo.call { home() }
 * val album = repo.call { albumPage(browseId) }
 * val liked = repo.call { browsePage("FEmusic_liked_videos", setLogin = true) }
 * ```
 */
class YouTubeRepository(
    val httpClient: HttpClient,
    private val authStore: AuthStore,
    private val settings: SettingsStore,
    scope: CoroutineScope,
) {
    val innerTube: InnerTube = InnerTube(httpClient = httpClient)

    private val configStore = RemotePlayerConfigStore(httpClient = httpClient, repository = PlayerConfigRepository.disabled())
    private val cipher = YouTubeCipherService(httpClient, configStore)

    /** Resolves a videoId to a playable stream URL. Used by the playback layer. */
    val extractor: InnerTubeExtractor = InnerTubeExtractor(
        configParser = YtConfigParserImpl(httpClient, innerTube, configStore, cipherService = cipher),
        cipherService = cipher,
        innerTube = innerTube,
    )

    init {
        applyAuth()
        scope.launch {
            combine(authStore.state, settings.settings) { a, s -> a to s }.collect { (auth, s) ->
                applyLocale(s)
                applyAuth(auth)
            }
        }
    }

    private fun applyAuth(auth: dev.musictv.auth.AuthState = authStore.state.value) {
        // Only cookie logins authenticate InnerTube (WEB_REMIX). OAuth bearer tokens are rejected there, so OAuth
        // users stay anonymous here and get their library through TvApiClient.
        val loggedIn = auth.isCookieLogin
        innerTube.replaceSession(
            cookie = auth.cookie?.takeIf { loggedIn },
            visitorData = auth.visitorData?.takeIf { it.isNotBlank() } ?: innerTube.visitorData,
            dataSyncId = auth.dataSyncId?.takeIf { loggedIn },
            authUser = auth.authUser?.takeIf { loggedIn } ?: "0",
            useLoginForBrowse = loggedIn,
            delegatedSessionId = auth.pageId?.takeIf { loggedIn },
        )
    }

    private fun applyLocale(s: Settings) {
        val sys = Locale.getDefault()
        val hl = s.contentLanguage ?: sys.toLanguageTag()
        val gl = s.contentCountry ?: sys.country.ifBlank { null }
        if (gl != null) innerTube.locale = YouTubeLocale(gl = gl, hl = hl)
    }

    /** True when InnerTube requests are authenticated, i.e. for cookie logins only (not for OAuth logins). */
    val isLoggedIn: Boolean get() = authStore.state.value.isCookieLogin

    suspend fun <T> call(block: suspend InnerTube.() -> T): Result<T> = withContext(Dispatchers.IO) {
        runCatching { innerTube.block() }
    }
}
