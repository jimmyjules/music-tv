package dev.musictv.data

import com.metrolist.innertubex.pages.ItemsPage
import com.metrolist.innertubex.pages.PageContinuation
import com.metrolist.innertubex.pages.PlaylistItem
import com.metrolist.innertubex.pages.PlaylistPage
import com.metrolist.innertubex.pages.YTItem
import dev.musictv.auth.oauth.TvAccount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.Locale

/** The TV API answered with an HTTP error. */
class TvApiException(val httpCode: Int, message: String) : IOException(message)

/** Not signed in via OAuth (or the login was revoked). */
class TvNotSignedInException : IOException("Not signed in with Google")

/**
 * InnerTube as the YouTube TV app (client TVHTML5) at www.youtube.com/youtubei/v1, authenticated with the OAuth
 * bearer token of the device-code login. This is the only InnerTube client that accepts those tokens; the YouTube
 * Music clients (WEB_REMIX) reject them, so OAuth users get their library from here.
 *
 * [accessToken] returns a valid token (or null when not signed in); with `force = true` it refreshes first.
 * Client version / user agent follow SmartTube (MediaServiceCore, MIT).
 */
class TvApiClient(
    private val okHttp: OkHttpClient,
    private val accessToken: suspend (force: Boolean) -> String?,
    private val locale: () -> Pair<String, String?> = {
        val l = Locale.getDefault()
        l.toLanguageTag() to l.country.ifBlank { null }
    },
) {
    suspend fun browse(browseId: String, params: String? = null): TvPage = TvParser.parseBrowse(
        post("browse") {
            put("browseId", browseId)
            if (params != null) put("params", params)
        },
    )

    suspend fun continuation(token: String): TvPage = TvParser.parseBrowse(post("browse") { put("continuation", token) })

    /** A playlist incl. private ones and "LM" (liked music). [playlistId] with or without "VL". */
    suspend fun playlistPage(playlistId: String): PlaylistPage {
        val pid = playlistId.removePrefix("VL")
        val page = browse("VL$pid")
        val h = page.header
        val items = page.items
        if (h == null && items.isEmpty()) throw IOException("Playlist not available")
        return PlaylistPage(
            playlist = PlaylistItem(
                id = "VL$pid",
                title = h?.title ?: page.title.orEmpty(),
                thumbnail = h?.thumbnail ?: items.firstOrNull()?.thumbnail,
                subtitle = h?.bylines?.firstOrNull(),
            ),
            description = null,
            countText = h?.bylines?.drop(1)?.joinToString(" • ")?.ifBlank { null },
            items = page.toItemsPage(),
            sections = emptyList(),
        )
    }

    suspend fun like(videoId: String) {
        post("like/like") { putJsonObject("target") { put("videoId", videoId) } }
    }

    suspend fun removeLike(videoId: String) {
        post("like/removelike") { putJsonObject("target") { put("videoId", videoId) } }
    }

    /** Name / e-mail / photo of the signed-in account, or null if the endpoint gives none. */
    suspend fun accountInfo(): TvAccount? = TvParser.parseAccount(post("account/accounts_list") {})

    private suspend fun post(endpoint: String, body: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): JsonObject {
        val (hl, gl) = locale()
        val json = buildJsonObject {
            putJsonObject("context") {
                putJsonObject("client") {
                    put("clientName", CLIENT_NAME)
                    put("clientVersion", CLIENT_VERSION)
                    put("hl", hl)
                    if (gl != null) put("gl", gl)
                    put("platform", "TV")
                }
            }
            body()
        }.toString()
        var token = accessToken(false) ?: throw TvNotSignedInException()
        var attempt = 0
        while (true) {
            val (code, text) = execute(endpoint, json, token)
            if (code in 200..299) {
                return runCatching { Json.parseToJsonElement(text).jsonObject }
                    .getOrElse { throw IOException("Invalid TV API response") }
            }
            // Expired or revoked token: refresh once and retry.
            if (code == 401 && attempt++ == 0) {
                token = accessToken(true) ?: throw TvNotSignedInException()
                continue
            }
            throw TvApiException(code, "TV API $endpoint failed (HTTP $code)")
        }
    }

    private suspend fun execute(endpoint: String, json: String, token: String): Pair<Int, String> =
        runInterruptible(Dispatchers.IO) {
            val request = Request.Builder()
                .url("$BASE_URL$endpoint?prettyPrint=false")
                .post(json.toRequestBody(JSON))
                .header("Authorization", "Bearer $token")
                .header("User-Agent", USER_AGENT)
                .header("Referer", "https://www.youtube.com/tv")
                .header("Origin", "https://www.youtube.com")
                .header("X-YouTube-Client-Name", "7")
                .header("X-YouTube-Client-Version", CLIENT_VERSION)
                .build()
            okHttp.newCall(request).execute().use { it.code to it.body.string() }
        }

    companion object {
        const val BASE_URL = "https://www.youtube.com/youtubei/v1/"
        const val CLIENT_NAME = "TVHTML5"
        const val CLIENT_VERSION = "7.20251201.10.00"
        /** Fire TV Cobalt user agent (as in SmartTube's DefaultHeaders.USER_AGENT_TV). */
        const val USER_AGENT =
            "Mozilla/5.0 (Linux armeabi-v7a; Android 7.1.2; Fire OS 6.0) Cobalt/22.lts.3.306369-gold (unlike Gecko) " +
                "v8/8.8.278.8-jit gles Starboard/13, Amazon_ATV_mediatek8695_2019/NS6294 (Amazon, AFTMM, Wireless) " +
                "com.amazon.firetv.youtube/22.3.r2.v66.0"
        private val JSON = "application/json".toMediaType()
    }
}

/** For the paging view models: items + continuation as InnerTubeX types. */
fun TvPage.toItemsPage(): ItemsPage<YTItem> = ItemsPage(items, continuation?.let { PageContinuation(it) })
