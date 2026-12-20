package dev.musictv.auth.oauth

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/** Code the user types in at [verificationUrl] (google.com/device). */
data class DeviceCode(
    val userCode: String,
    val deviceCode: String,
    val verificationUrl: String,
    val intervalSeconds: Int,
    val expiresInSeconds: Int,
) {
    override fun toString(): String = "DeviceCode(userCode=$userCode, expiresIn=$expiresInSeconds)"
}

/** Tokens from the token endpoint. [refreshToken] is only sent for the first grant (null on refresh). */
data class OAuthTokens(
    val accessToken: String,
    val refreshToken: String?,
    val expiresInSeconds: Long,
) {
    override fun toString(): String = "OAuthTokens(<redacted>, expiresIn=$expiresInSeconds)"
}

sealed interface PollResult {
    data class Authorized(val tokens: OAuthTokens) : PollResult
    /** The user pressed "Deny" on the Google page. */
    data object Denied : PollResult
    /** The code expired before the user confirmed it: request a new one. */
    data object Expired : PollResult
}

/** The OAuth server returned an error ([error] is the OAuth error code, e.g. `invalid_grant`). */
class OAuthException(val error: String, val httpCode: Int) : IOException("OAuth error $error (HTTP $httpCode)") {
    val isInvalidGrant: Boolean get() = error == "invalid_grant"
}

/**
 * Google OAuth 2.0 for "TVs and Limited Input devices" (device authorization grant):
 * [requestCode] -> show the code -> [poll] until the user confirmed it at google.com/device -> [refresh] later.
 * Never logs tokens.
 */
class DeviceAuthClient(
    private val okHttp: OkHttpClient,
    private val clientId: String,
    private val clientSecret: String,
    private val baseUrl: String = "https://oauth2.googleapis.com",
) {
    val isConfigured: Boolean get() = clientId.isNotBlank() && clientSecret.isNotBlank()

    suspend fun requestCode(scope: String = SCOPE): DeviceCode {
        val o = post("/device/code", FormBody.Builder().add("client_id", clientId).add("scope", scope).build())
        return DeviceCode(
            userCode = o.str("user_code") ?: throw IOException("no user_code"),
            deviceCode = o.str("device_code") ?: throw IOException("no device_code"),
            verificationUrl = o.str("verification_url") ?: o.str("verification_uri") ?: DEFAULT_VERIFICATION_URL,
            intervalSeconds = (o["interval"]?.jsonPrimitive?.intOrNull ?: 5).coerceIn(1, 60),
            expiresInSeconds = o["expires_in"]?.jsonPrimitive?.intOrNull ?: 1800,
        )
    }

    /** One token request for [code]; returns null while the user has not confirmed yet. */
    internal suspend fun pollOnce(code: DeviceCode): Pair<PollResult?, Boolean> {
        val body = FormBody.Builder()
            .add("client_id", clientId)
            .add("client_secret", clientSecret)
            .add("device_code", code.deviceCode)
            .add("grant_type", "urn:ietf:params:oauth:grant-type:device_code")
            .build()
        return try {
            PollResult.Authorized(post("/token", body).toTokens()) to false
        } catch (e: OAuthException) {
            when (e.error) {
                "authorization_pending" -> null to false
                "slow_down" -> null to true
                "access_denied" -> PollResult.Denied to false
                "expired_token" -> PollResult.Expired to false
                else -> throw e
            }
        }
    }

    /**
     * Polls the token endpoint every `interval` seconds (+5 s after each `slow_down`) until the user confirmed or
     * denied the code, or it expired. Cancel the calling coroutine to stop. Transient network errors are retried.
     */
    suspend fun poll(code: DeviceCode, now: () -> Long = System::currentTimeMillis): PollResult {
        val deadline = now() + code.expiresInSeconds * 1000L
        var interval = code.intervalSeconds * 1000L
        while (true) {
            delay(interval)
            if (now() >= deadline) return PollResult.Expired
            val (result, slowDown) = try {
                pollOnce(code)
            } catch (e: OAuthException) {
                throw e
            } catch (e: IOException) {
                null to false // network hiccup: try again at the next interval
            }
            if (result != null) return result
            if (slowDown) interval += 5_000L
        }
    }

    /** Gets a fresh access token. Throws [OAuthException] with [OAuthException.isInvalidGrant] if the grant was revoked. */
    suspend fun refresh(refreshToken: String): OAuthTokens {
        val body = FormBody.Builder()
            .add("client_id", clientId)
            .add("client_secret", clientSecret)
            .add("refresh_token", refreshToken)
            .add("grant_type", "refresh_token")
            .build()
        return post("/token", body).toTokens()
    }

    /** Revokes [token] (access or refresh token). Best effort: never throws. */
    suspend fun revoke(token: String) {
        try {
            post("/revoke", FormBody.Builder().add("token", token).build())
        } catch (_: IOException) {
        }
    }

    private fun JsonObject.toTokens() = OAuthTokens(
        accessToken = str("access_token") ?: throw IOException("no access_token"),
        refreshToken = str("refresh_token"),
        expiresInSeconds = this["expires_in"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 3600L,
    )

    private suspend fun post(path: String, body: FormBody): JsonObject = runInterruptible(Dispatchers.IO) {
        val request = Request.Builder().url(baseUrl + path).post(body).build()
        okHttp.newCall(request).execute().use { r ->
            val text = r.body.string()
            val json = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()
            if (!r.isSuccessful) {
                throw OAuthException(json?.str("error") ?: "http_${r.code}", r.code)
            }
            json ?: if (text.isBlank()) JsonObject(emptyMap()) else throw IOException("invalid JSON from OAuth server")
        }
    }

    companion object {
        const val SCOPE = "https://www.googleapis.com/auth/youtube"
        const val DEFAULT_VERIFICATION_URL = "https://www.google.com/device"

        private fun JsonObject.str(key: String): String? = this[key]?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
    }
}
