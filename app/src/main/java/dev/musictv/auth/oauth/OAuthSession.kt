package dev.musictv.auth.oauth

import dev.musictv.auth.AuthState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Owns the OAuth tokens of a device-code login: hands out valid access tokens (refreshed [refreshMarginMs] ahead of
 * expiry, single flight), stores new logins and signs out (with best-effort revocation).
 *
 * [state]/[update] are the AuthStore's state and update function (abstracted for tests).
 */
class OAuthSession(
    val client: DeviceAuthClient,
    private val state: () -> AuthState,
    private val update: ((AuthState) -> AuthState) -> Unit,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val refreshMarginMs: Long = 5 * 60_000L,
) {
    private val mutex = Mutex()

    /** Set when the login had to be dropped (refresh token revoked/expired); the UI shows a hint and clears it. */
    private val _expired = MutableStateFlow(false)
    val sessionExpired: StateFlow<Boolean> = _expired.asStateFlow()

    fun clearExpiredHint() {
        _expired.value = false
    }

    /**
     * A valid access token, or null when not signed in via OAuth (or the login was revoked).
     * [forceRefresh] refreshes even if the current token looks valid (e.g. after a 401).
     * Throws IOException on network errors.
     */
    suspend fun accessToken(forceRefresh: Boolean = false): String? {
        val seen = state()
        if (!seen.isOAuthLogin) return null
        if (!forceRefresh && seen.isFresh()) return seen.accessToken
        return mutex.withLock {
            val cur = state()
            if (!cur.isOAuthLogin) return@withLock null
            // Another caller refreshed while we waited for the lock.
            if (cur.accessToken != null && cur.accessToken != seen.accessToken && cur.isFresh()) return@withLock cur.accessToken
            if (!forceRefresh && cur.isFresh()) return@withLock cur.accessToken
            val refreshToken = cur.refreshToken ?: return@withLock null
            val tokens = try {
                client.refresh(refreshToken)
            } catch (e: OAuthException) {
                if (e.isInvalidGrant) {
                    dropLogin(refreshToken)
                    return@withLock null
                }
                throw e
            }
            val expiresAt = clock() + tokens.expiresInSeconds * 1000L
            update { s ->
                // Signed out or replaced in the meantime: don't resurrect the old login.
                if (s.refreshToken != refreshToken) s
                else s.copy(
                    accessToken = tokens.accessToken,
                    accessTokenExpiresAt = expiresAt,
                    refreshToken = tokens.refreshToken ?: s.refreshToken,
                )
            }
            tokens.accessToken
        }
    }

    private fun AuthState.isFresh(): Boolean =
        !accessToken.isNullOrBlank() && (accessTokenExpiresAt ?: 0L) - refreshMarginMs > clock()

    private fun dropLogin(refreshToken: String) {
        update { s -> if (s.refreshToken == refreshToken) AuthState(visitorData = s.visitorData) else s }
        _expired.value = true
    }

    /** Stores a fresh device-code login (replaces any cookie login; a previous OAuth grant is revoked). */
    fun storeLogin(tokens: OAuthTokens, account: TvAccount?) {
        val refresh = tokens.refreshToken ?: throw IllegalArgumentException("no refresh token")
        val expiresAt = clock() + tokens.expiresInSeconds * 1000L
        _expired.value = false
        state().refreshToken?.takeIf { it != refresh }?.let(::revokeInBackground)
        update { s ->
            AuthState(
                visitorData = s.visitorData,
                accountName = account?.name,
                accountEmail = account?.email,
                accountPhoto = account?.photo,
                accountHandle = account?.handle,
                refreshToken = refresh,
                accessToken = tokens.accessToken,
                accessTokenExpiresAt = expiresAt,
            )
        }
    }

    /** Clears the login immediately and revokes the refresh token in the background (best effort). */
    fun signOut() {
        val token = state().refreshToken
        update { AuthState(visitorData = it.visitorData) }
        if (token != null) revokeInBackground(token)
    }

    private fun revokeInBackground(token: String) {
        scope.launch {
            try {
                client.revoke(token)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
            }
        }
    }
}

/** Basic info about the signed-in Google account (from the TV `account/accounts_list` endpoint). */
data class TvAccount(
    val name: String?,
    val email: String?,
    val handle: String?,
    val photo: String?,
) {
    override fun toString(): String = "TvAccount(<redacted>)"
}
