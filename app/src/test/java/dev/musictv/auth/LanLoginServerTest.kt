package dev.musictv.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class LanLoginServerTest {
    private fun post(port: Int, body: String): Pair<Int, String> {
        val c = URL("http://127.0.0.1:$port/login").openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        c.outputStream.use { it.write(body.toByteArray()) }
        val code = c.responseCode
        val text = (if (code < 400) c.inputStream else c.errorStream).bufferedReader().readText()
        return code to text
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    @Test
    fun pinBodyLimitAndSubmit() {
        var received: String? = null
        val server = LanLoginServer.start("127.0.0.1", "<html>page</html>") { received = it; "ok" }
        try {
            val port = server.listeningPort
            val page = URL("http://127.0.0.1:$port/").readText()
            assertEquals("<html>page</html>", page)

            val bad = post(port, "pin=0000&data=x")
            assertEquals(403, bad.first)
            assertTrue(bad.second.contains("bad_pin") || server.pin == "0000")

            // The server answers 413 and closes the connection; depending on timing the client
            // sees the 413 or fails while still writing the body. Both mean "rejected".
            val big = runCatching { post(port, "pin=${server.pin}&data=" + "a".repeat(1200 * 1024)) }
            assertTrue(big.isFailure || big.getOrNull()?.first == 413)
            assertEquals(null, received)

            val ok = post(port, "pin=${server.pin}&data=${enc("SID=1; SAPISID=<script>")}")
            assertEquals(200, ok.first)
            assertEquals("{\"code\":\"ok\"}", ok.second)
            assertEquals("SID=1; SAPISID=<script>", received)
        } finally {
            server.stop()
        }
    }

    @Test
    fun locksAfterTooManyWrongPins() {
        var locked = false
        val server = LanLoginServer.start("127.0.0.1", "p") { "ok" }
        server.onLocked = { locked = true }
        try {
            val wrong = if (server.pin == "1111") "2222" else "1111"
            repeat(LanLoginServer.MAX_PIN_FAILURES) { post(server.listeningPort, "pin=$wrong&data=x") }
            assertTrue(locked)
            val after = post(server.listeningPort, "pin=${server.pin}&data=x")
            assertTrue(after.second.contains("locked"))
        } finally {
            server.stop()
        }
    }
}
