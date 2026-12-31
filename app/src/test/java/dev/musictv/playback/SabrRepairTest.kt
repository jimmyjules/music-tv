package dev.musictv.playback

import com.metrolist.innertubex.extraction.ExtractedStream
import com.metrolist.innertubex.sabr.SabrBootstrap
import com.metrolist.innertubex.sabr.SabrFormatId
import fi.iki.elonen.NanoHTTPD
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.file.Files
import kotlin.random.Random

/** A SABR download that breaks off must continue from a replacement stream instead of failing the player. */
class SabrRepairTest {
    private val media = Random(7).nextBytes(700_000)
    private var rangeRequests = 0
    private lateinit var server: NanoHTTPD
    private val okHttp = OkHttpClient()
    private val http = HttpClient(OkHttp) { engine { preconfigured = okHttp } }
    private val dir = Files.createTempDirectory("sabr-repair").toFile()

    @Before
    fun start() {
        server = object : NanoHTTPD("127.0.0.1", 0) {
            override fun serve(session: IHTTPSession): Response {
                rangeRequests++
                val m = Regex("bytes=(\\d+)-(\\d*)").find(session.headers["range"].orEmpty())
                    ?: return newFixedLengthResponse(Response.Status.BAD_REQUEST, "text/plain", "range")
                val from = m.groupValues[1].toInt()
                val to = m.groupValues[2].toIntOrNull() ?: (media.size - 1)
                val body = media.copyOfRange(from, to + 1)
                return newFixedLengthResponse(Response.Status.PARTIAL_CONTENT, "audio/webm", ByteArrayInputStream(body), body.size.toLong())
                    .apply { addHeader("Content-Range", "bytes $from-$to/${media.size}") }
            }
        }
        server.start(NanoHTTPD.SOCKET_READ_TIMEOUT, true)
    }

    @After
    fun stop() {
        server.stop()
        dir.deleteRecursively()
    }

    private fun stream(url: String, sabr: Boolean) = ExtractedStream(
        videoId = "vid", audioUrl = if (sabr) "sabr://vid" else url, headers = emptyMap(), loudnessDb = null,
        expiresAt = null, contentLengthBytes = media.size.toLong(), itag = 251, mimeType = "audio/webm", codecs = "opus",
        bitrate = 160_000, sampleRate = 48_000, clientName = if (sabr) "WEB_REMIX" else "VISIONOS",
        profileId = "TEST", requireBoundedRange = true, rangeChunkSizeBytes = 128 * 1024,
        sabrBootstrap = if (!sabr) null else SabrBootstrap(
            videoId = "vid", serverAbrStreamingUrl = "http://127.0.0.1:1/sabr", videoPlaybackUstreamerConfig = ByteArray(0),
            clientName = 67, clientVersion = "1", audioFormat = SabrFormatId(251), discardVideoFormat = SabrFormatId(0),
            discardVideoHeight = 0, durationMs = 40_000, contentLengthBytes = media.size.toLong(), mimeType = "audio/webm",
        ),
    )

    private fun readAll(d: SabrDownload): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var pos = 0L
        while (true) {
            val n = d.read(pos, buf, 0, buf.size)
            if (n < 0) break
            out.write(buf, 0, n)
            pos += n
        }
        return out.toByteArray()
    }

    @Test
    fun brokenSabrContinuesFromDirectReplacement() {
        val direct = stream("http://127.0.0.1:${server.listeningPort}/media", sabr = false)
        var repairCalls = 0
        val d = SabrDownload(http, stream("", sabr = true), dir, okHttp, repair = { _, _ -> repairCalls++; direct })
        assertArrayEquals(media, readAll(d))
        assertEquals(1, repairCalls)
        assertEquals(1, d.repairs)
        assertTrue("bounded chunks expected", rangeRequests >= 5)
        d.release()
    }

    @Test
    fun failsWhenNoReplacementOrFormatChanged() {
        val d = SabrDownload(http, stream("", sabr = true), dir, okHttp, repair = { _, _ -> null })
        val e = runCatching { readAll(d) }.exceptionOrNull()
        assertTrue("failure expected, got $e", e is IOException)
        d.release()

        val other = stream("http://127.0.0.1:${server.listeningPort}/media", sabr = false).copy(itag = 140)
        val d2 = SabrDownload(http, stream("", sabr = true), dir, okHttp, repair = { _, _ -> other })
        assertTrue(runCatching { readAll(d2) }.exceptionOrNull() is IOException)
        assertEquals(0, d2.repairs)
        d2.release()
    }
}
