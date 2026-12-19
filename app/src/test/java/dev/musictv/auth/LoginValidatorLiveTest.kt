package dev.musictv.auth

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Live: a fake cookie must be rejected cleanly (no crash, no false positive). Runs only with LIVE=1. */
class LoginValidatorLiveTest {
    @Test
    fun invalidCookieIsRejected() = runBlocking {
        assumeTrue(System.getProperty("live") == "true" || System.getenv("LIVE") == "1")
        val v = LoginValidator(HttpClient(OkHttp))
        val result = v.check(ParsedLogin(cookie = "SID=invalid; HSID=x; SSID=y; APISID=a; SAPISID=abc/def; __Secure-3PAPISID=abc/def"))
        println("LIVE invalid-cookie result=$result")
        assertEquals(LoginCheck.Invalid(LoginCheck.Reason.REJECTED), result)
    }
}
