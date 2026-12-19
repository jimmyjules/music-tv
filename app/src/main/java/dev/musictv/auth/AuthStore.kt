package dev.musictv.auth

import android.content.Context
import androidx.datastore.preferences.core.edit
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

/** Credentials of the signed-in YouTube Music account (cookie based, like the web client). */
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
) {
    val isLoggedIn: Boolean get() = !cookie.isNullOrBlank() && LoginParser.hasAuthCookie(cookie)
}

/**
 * Persists the login. The YouTubeRepository observes [state] and applies it to InnerTube.
 * Never log the cookie.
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
    }

    private val _state = MutableStateFlow(
        runBlocking {
            val p = context.authDataStore.data.first()
            AuthState(
                p[Keys.cookie], p[Keys.visitorData], p[Keys.dataSyncId], p[Keys.name], p[Keys.email], p[Keys.photo],
                p[Keys.authUser], p[Keys.pageId], p[Keys.handle],
            )
        },
    )
    val state: StateFlow<AuthState> = _state.asStateFlow()

    fun update(transform: (AuthState) -> AuthState) {
        val new = transform(_state.value)
        _state.value = new
        scope.launch {
            context.authDataStore.edit { p ->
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
            }
        }
    }

    fun logout() = update { AuthState(visitorData = it.visitorData) }
}
