package dev.musictv.auth.oauth

import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceAuthClientTest {
    private val requests = mutableListOf<Pair<String, String>>()
    private val responses = ArrayDeque<Pair<Int, String>>()

    private val okHttp = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
        val req = chain.request()
        val body = Buffer().also { req.body?.writeTo(it) }.readUtf8()
        requests += req.url.encodedPath to body
        val (code, json) = responses.removeFirst()
        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code).message("x")
            .body(json.toResponseBody("application/json".toMediaType())).build()
    }).build()

    private val client = DeviceAuthClient(okHttp, "cid", "secret", baseUrl = "https://oauth.test")

    @Test
    fun requestCode() = runTest {
        responses += 200 to """{"device_code":"dc","user_code":"ABCD-EFGH","expires_in":1800,"interval":5,
            "verification_url":"https://www.google.com/device"}"""
        val code = client.requestCode()
        assertEquals("ABCD-EFGH", code.userCode)
        assertEquals("dc", code.deviceCode)
        assertEquals(5, code.intervalSeconds)
        assertEquals("/device/code", requests.single().first)
        assertTrue(requests.single().second.contains("scope=https%3A%2F%2Fwww.googleapis.com%2Fauth%2Fyoutube"))
    }

    @Test
    fun pollRespectsPendingAndSlowDown() = runTest {
        responses += 428 to """{"error":"authorization_pending"}"""
        responses += 403 to """{"error":"slow_down"}"""
        responses += 200 to """{"access_token":"at","refresh_token":"rt","expires_in":3599}"""
        val code = DeviceCode("U", "dc", "https://www.google.com/device", intervalSeconds = 5, expiresInSeconds = 1800)
        val start = testScheduler.currentTime
        val r = client.poll(code) { testScheduler.currentTime }
        assertEquals(PollResult.Authorized(OAuthTokens("at", "rt", 3599)), r)
        // 5 s, 5 s, then 10 s after slow_down
        assertEquals(20_000L, testScheduler.currentTime - start)
        assertTrue(requests.all { it.second.contains("grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Adevice_code") })
    }

    @Test
    fun pollDeniedAndExpired() = runTest {
        val code = DeviceCode("U", "dc", "u", intervalSeconds = 1, expiresInSeconds = 1800)
        responses += 403 to """{"error":"access_denied"}"""
        assertEquals(PollResult.Denied, client.poll(code) { testScheduler.currentTime })
        responses += 400 to """{"error":"expired_token"}"""
        assertEquals(PollResult.Expired, client.poll(code) { testScheduler.currentTime })
        // Local deadline: no request after expiry.
        val short = DeviceCode("U", "dc", "u", intervalSeconds = 5, expiresInSeconds = 3)
        val before = requests.size
        assertEquals(PollResult.Expired, client.poll(short) { testScheduler.currentTime })
        assertEquals(before, requests.size)
    }

    @Test
    fun refreshInvalidGrant() = runTest {
        responses += 400 to """{"error":"invalid_grant","error_description":"Token has been expired or revoked."}"""
        val e = runCatching { client.refresh("rt") }.exceptionOrNull()
        assertTrue(e is OAuthException && e.isInvalidGrant)
        responses += 200 to """{"access_token":"at2","expires_in":3599,"scope":"x","token_type":"Bearer"}"""
        assertEquals(OAuthTokens("at2", null, 3599), client.refresh("rt"))
        assertTrue(requests.last().second.contains("grant_type=refresh_token"))
    }
}
