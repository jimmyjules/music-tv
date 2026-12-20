package dev.musictv.auth.oauth

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.Assume.assumeTrue
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Credentials for LIVE OAuth tests. Run with `LIVE=1 MUSICTV_OAUTH_DIR=<dir>` where <dir> holds
 * `token.json` (access_token, refresh_token, expires_in), `musictv_oauth_client_id.txt` and
 * `musictv_oauth_client_secret.txt`. Tests are skipped otherwise. Never print the values.
 */
object LiveOAuth {
    val okHttp: OkHttpClient by lazy {
        OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    }

    private val dir: File? get() = System.getenv("MUSICTV_OAUTH_DIR")?.let(::File)

    /** Skips the calling test unless LIVE=1 and all credential files exist. */
    fun assumeAvailable() {
        assumeTrue(System.getProperty("live") == "true" || System.getenv("LIVE") == "1")
        val d = dir
        assumeTrue("MUSICTV_OAUTH_DIR not set", d != null)
        assumeTrue(listOf("token.json", "musictv_oauth_client_id.txt", "musictv_oauth_client_secret.txt").all { File(d, it).isFile })
    }

    val client: DeviceAuthClient by lazy {
        DeviceAuthClient(okHttp, File(dir, "musictv_oauth_client_id.txt").readText().trim(), File(dir, "musictv_oauth_client_secret.txt").readText().trim())
    }

    val refreshToken: String by lazy {
        Json.parseToJsonElement(File(dir, "token.json").readText()).jsonObject["refresh_token"]!!.jsonPrimitive.content
    }

    private var cached: Pair<String, Long>? = null

    /** The stored access token if it is still valid (by file age), else a refreshed one (cached per JVM). */
    @Synchronized
    fun accessToken(force: Boolean = false): String {
        cached?.let { (t, exp) -> if (!force && exp > System.currentTimeMillis() + 60_000) return t }
        val file = File(dir, "token.json")
        val o = Json.parseToJsonElement(file.readText()).jsonObject
        val expiresAt = file.lastModified() + (o["expires_in"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L) * 1000
        if (!force && cached == null && expiresAt > System.currentTimeMillis() + 120_000) {
            val t = o["access_token"]!!.jsonPrimitive.content
            cached = t to expiresAt
            return t
        }
        val tokens = runBlocking { client.refresh(refreshToken) }
        cached = tokens.accessToken to System.currentTimeMillis() + tokens.expiresInSeconds * 1000
        return tokens.accessToken
    }
}
