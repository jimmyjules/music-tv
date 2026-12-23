package dev.musictv.auth

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

private val Context.authDataStore by preferencesDataStore(name = "auth")

/** How the user signed in. */
enum class LoginType {
    /** Browser cookies (phone/PC page or on-TV WebView); InnerTube WEB_REMIX requests are authenticated. */
    COOKIE,

    /** Google OAuth device code; only the TV API ([dev.musictv.data.TvApiClient]) is authenticated. */
    OAUTH,
}

/**
 * Credentials of the signed-in account: either browser cookies (like the web client) or Google OAuth tokens
 * from the device-code sign-in. Never log the cookie or the tokens.
 */
data class AuthState(
    val cookie: String? = null,
    val visitorData: String? = null,
    val dataSyncId: String? = null,
    val accountName: String? = null,
    val accountEmail: String? = null,
    val accountPhoto: String? = null,
    /** Index of the Google account in a multi-login cookie jar (`X-Goog-AuthUser`), "0" by default. */
    val authUser: String? = null,
    /** Brand-account page id (`X-Goog-PageId`); null for the personal channel. */
    val pageId: String? = null,
    val accountHandle: String? = null,
    /** OAuth refresh token (device-code sign-in). Its presence means "signed in via OAuth". */
    val refreshToken: String? = null,
    /** Current OAuth access token; refreshed ahead of [accessTokenExpiresAt] by [dev.musictv.auth.oauth.OAuthSession]. */
    val accessToken: String? = null,
    /** Expiry of [accessToken] in epoch milliseconds. */
    val accessTokenExpiresAt: Long? = null,
) {
    val isCookieLogin: Boolean get() = !cookie.isNullOrBlank() && LoginParser.hasAuthCookie(cookie)
    val isOAuthLogin: Boolean get() = !refreshToken.isNullOrBlank()
    val isLoggedIn: Boolean get() = isCookieLogin || isOAuthLogin
    val loginType: LoginType?
        get() = when {
            isOAuthLogin -> LoginType.OAUTH
            isCookieLogin -> LoginType.COOKIE
            else -> null
        }

    override fun toString(): String =
        "AuthState(loginType=$loginType, accountName=${accountName != null}, pageId=${pageId != null})"
}

/**
 * Persists the login. The YouTubeRepository observes [state] and applies it to InnerTube.
 * Never log the cookie or the OAuth tokens.
 */
class AuthStore(private val context: Context, private val scope: CoroutineScope) {
    private object Keys {
        val cookie = stringPreferencesKey("cookie")
        val visitorData = stringPreferencesKey("visitor_data")
        val dataSyncId = stringPreferencesKey("data_sync_id")
        val name = stringPreferencesKey("account_name")
        val email = stringPreferencesKey("account_email")
        val photo = stringPreferencesKey("account_photo")
        val authUser = stringPreferencesKey("auth_user")
        val pageId = stringPreferencesKey("page_id")
        val handle = stringPreferencesKey("account_handle")
        val refreshToken = stringPreferencesKey("oauth_refresh_token")
        val accessToken = stringPreferencesKey("oauth_access_token")
        val accessExpiresAt = longPreferencesKey("oauth_access_expires_at")
    }

    private val _state = MutableStateFlow(
        runBlocking {
            val p = context.authDataStore.data.first()
            AuthState(
                p[Keys.cookie], p[Keys.visitorData], p[Keys.dataSyncId], p[Keys.name], p[Keys.email], p[Keys.photo],
                p[Keys.authUser], p[Keys.pageId], p[Keys.handle],
                p[Keys.refreshToken], p[Keys.accessToken], p[Keys.accessExpiresAt],
            )
        },
    )
    val state: StateFlow<AuthState> = _state.asStateFlow()

    @Synchronized
    fun update(transform: (AuthState) -> AuthState) {
        _state.value = transform(_state.value)
        scope.launch {
            context.authDataStore.edit { p ->
                // Read the latest state inside the (serialized) edit: launches can run out of order on Default, so a
                // value read before edit() could be older than one an earlier-finishing launch already stored.
                val new = _state.value
                fun put(k: androidx.datastore.preferences.core.Preferences.Key<String>, v: String?) {
                    if (v == null) p.remove(k) else p[k] = v
                }
                put(Keys.cookie, new.cookie)
                put(Keys.visitorData, new.visitorData)
                put(Keys.dataSyncId, new.dataSyncId)
                put(Keys.name, new.accountName)
                put(Keys.email, new.accountEmail)
                put(Keys.photo, new.accountPhoto)
                put(Keys.authUser, new.authUser)
                put(Keys.pageId, new.pageId)
                put(Keys.handle, new.accountHandle)
                put(Keys.refreshToken, new.refreshToken)
                put(Keys.accessToken, new.accessToken)
                if (new.accessTokenExpiresAt == null) p.remove(Keys.accessExpiresAt) else p[Keys.accessExpiresAt] = new.accessTokenExpiresAt
            }
        }
    }

    /** Clears every credential (cookie and OAuth tokens). OAuth token revocation is done by OAuthSession.signOut. */
    fun logout() = update { AuthState(visitorData = it.visitorData) }
}
