package dev.musictv.auth.oauth

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** LIVE: refresh grant against oauth2.googleapis.com. See [LiveOAuth] for how to run. */
class OAuthLiveTest {
    @Before
    fun setUp() = LiveOAuth.assumeAvailable()

    @Test
    fun refreshGivesAccessToken(): Unit = runBlocking {
        val tokens = LiveOAuth.client.refresh(LiveOAuth.refreshToken)
        assertTrue(tokens.accessToken.isNotBlank())
        assertTrue(tokens.expiresInSeconds > 60)
        println("refresh ok, expires in ${tokens.expiresInSeconds}s")
    }

    @Test
    fun requestDeviceCode(): Unit = runBlocking {
        val code = LiveOAuth.client.requestCode()
        assertTrue(code.userCode.isNotBlank())
        assertTrue(code.verificationUrl.contains("google.com/device"))
        println("device code ok: interval=${code.intervalSeconds}s expires=${code.expiresInSeconds}s url=${code.verificationUrl}")
    }
}
