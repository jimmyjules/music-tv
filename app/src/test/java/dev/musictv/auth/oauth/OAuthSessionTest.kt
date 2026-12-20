package dev.musictv.auth.oauth

import dev.musictv.auth.AuthState
import dev.musictv.auth.LoginType
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class OAuthSessionTest {
    private var state = AuthState(visitorData = "v")
    private var now = 1_000_000L
    private val calls = AtomicInteger()
    private var reply: Pair<Int, String> = 200 to """{"access_token":"new","expires_in":3600}"""

    private val okHttp = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
        calls.incrementAndGet()
        Thread.sleep(50)
        val (code, json) = reply
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("x")
            .body(json.toResponseBody("application/json".toMediaType())).build()
    }).build()

    private fun session(scope: kotlinx.coroutines.CoroutineScope) = OAuthSession(
        DeviceAuthClient(okHttp, "cid", "sec", "https://oauth.test"),
        state = { state },
        update = { t -> synchronized(this) { state = t(state) } },
        scope = scope,
        clock = { now },
    )

    @Test
    fun loginTypes() {
        assertNull(AuthState().loginType)
        assertEquals(LoginType.OAUTH, AuthState(refreshToken = "r").loginType)
        assertTrue(AuthState(refreshToken = "r").isLoggedIn)
        assertFalse(AuthState(refreshToken = "r").isCookieLogin)
    }

    @Test
    fun freshTokenIsReturnedWithoutRefresh() = runTest {
        state = AuthState(refreshToken = "r", accessToken = "a", accessTokenExpiresAt = now + 3_600_000)
        assertEquals("a", session(this).accessToken())
        assertEquals(0, calls.get())
    }

    @Test
    fun refreshesAheadOfExpirySingleFlight() = runTest {
        state = AuthState(refreshToken = "r", accessToken = "a", accessTokenExpiresAt = now + 60_000) // within margin
        val s = session(this)
        val tokens = (1..5).map { async { s.accessToken() } }.awaitAll()
        assertEquals(List(5) { "new" }, tokens)
        assertEquals(1, calls.get())
        assertEquals("new", state.accessToken)
        assertEquals(now + 3_600_000, state.accessTokenExpiresAt)
        assertEquals("r", state.refreshToken)
    }

    @Test
    fun invalidGrantLogsOut() = runTest {
        state = AuthState(visitorData = "v", refreshToken = "r", accessToken = "a", accessTokenExpiresAt = 0)
        reply = 400 to """{"error":"invalid_grant"}"""
        val s = session(this)
        assertNull(s.accessToken())
        assertFalse(state.isLoggedIn)
        assertEquals("v", state.visitorData)
        assertTrue(s.sessionExpired.value)
    }

    @Test
    fun storeLoginReplacesCookieAndSignOutClears() = runTest {
        state = AuthState(cookie = "SAPISID=x; __Secure-3PAPISID=y", visitorData = "v")
        val s = session(this)
        s.storeLogin(OAuthTokens("a", "r", 3600), TvAccount("Name", "e@x", "@h", null))
        assertEquals(LoginType.OAUTH, state.loginType)
        assertNull(state.cookie)
        assertEquals("Name", state.accountName)
        s.signOut()
        assertFalse(state.isLoggedIn)
        testScheduler.advanceUntilIdle()
        // Revocation runs in the background on an IO thread.
        val deadline = System.currentTimeMillis() + 5_000
        while (calls.get() == 0 && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertEquals(1, calls.get()) // revoke
    }
}
