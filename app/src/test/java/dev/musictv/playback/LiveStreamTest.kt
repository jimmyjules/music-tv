package dev.musictv.playback

import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.cipher.PlayerConfigRepository
import com.metrolist.innertubex.cipher.RemotePlayerConfigStore
import com.metrolist.innertubex.cipher.YouTubeCipherService
import com.metrolist.innertubex.extraction.InnerTubeExtractor
import com.metrolist.innertubex.extraction.YtConfigParserImpl
import com.metrolist.innertubex.pages.AlbumItem
import com.metrolist.innertubex.pages.SearchFilter
import com.metrolist.innertubex.pages.home
import com.metrolist.innertubex.pages.moreQueue
import com.metrolist.innertubex.pages.searchPage
import com.metrolist.innertubex.pages.watchQueue
import dev.musictv.data.AudioQualitySetting
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * LIVE network test of the stream path (resolver + chunked range reader), not ExoPlayer.
 * Run: `LIVE=1 ./gradlew :app:testDebugUnitTest --tests 'dev.musictv.playback.LiveStreamTest' --rerun -i`
 */
class LiveStreamTest {
    private lateinit var okHttp: OkHttpClient
    private lateinit var innerTube: InnerTube
    private lateinit var resolver: StreamResolver
    private lateinit var sabr: SabrDownloads

    @Before
    fun setUp() {
        assumeTrue(System.getProperty("live") == "true" || System.getenv("LIVE") == "1")
        okHttp = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
        val http = HttpClient(OkHttp) { engine { preconfigured = okHttp } }
        innerTube = InnerTube(httpClient = http)
        val configStore = RemotePlayerConfigStore(httpClient = http, repository = PlayerConfigRepository.disabled())
        val cipher = YouTubeCipherService(http, configStore)
        val extractor = InnerTubeExtractor(
            configParser = YtConfigParserImpl(http, innerTube, configStore, cipherService = cipher),
            cipherService = cipher,
            innerTube = innerTube,
        )
        resolver = StreamResolver(extractor) { AudioQualitySetting.HIGH }
        sabr = SabrDownloads(http, java.nio.file.Files.createTempDirectory("sabr-test").toFile())
    }

    @Test
    fun resolvesAndDownloadsAudio() {
        // Like the app (home screen first): establishes visitor data for the session.
        runBlocking { innerTube.home() }
        val ids = listOf("dQw4w9WgXcQ", "kJQP7kiw5Fk", "5NV6Rdv1a3I", "fJ9rUzIMcZQ")
        var ok = 0
        for (id in ids) {
            val t0 = System.currentTimeMillis()
            val stream = try {
                resolver.resolveBlocking(id)
            } catch (e: StreamUnavailableException) {
                val d = generateSequence(e as Throwable) { it.cause }.filterIsInstance<com.metrolist.innertubex.extraction.StreamResolveException>().firstOrNull()?.diagnostics
                println("STREAM $id unavailable: ${e.message} " + d?.attempts?.filter { "excluded" !in it.outcome }?.joinToString { it.clientName + ":" + it.profileId + ":" + it.outcome })
                continue
            }
            val resolveMs = System.currentTimeMillis() - t0
            // Second call must be served from the cache.
            assertTrue("cache hit expected", resolver.resolveBlocking(id) === stream)

            // First 256 KB through the same reader the DataSource uses (small chunks => several Range requests).
            val target = 256 * 1024
            val t1 = System.currentTimeMillis()
            val reader = if (stream.isSabrOnly) SabrStreamReader(sabr, resolver, id)
                else ChunkedStreamReader(okHttp, resolver, id, chunkSizeOverride = 96 * 1024L)
            val bytes = reader.use { r ->
                assertEquals(target.toLong(), r.open(0, target.toLong()))
                if (r is ChunkedStreamReader) assertTrue("status ${r.lastStatus}", r.lastStatus == 200 || r.lastStatus == 206)
                readAll(r)
            }
            val readMs = System.currentTimeMillis() - t1
            assertEquals(target, bytes.size)
            val magic = bytes.copyOfRange(0, 4).joinToString("") { "%02x".format(it) }
            println(
                "STREAM $id client=${stream.clientName} profile=${stream.profileId} sabr=${stream.isSabrOnly} itag=${stream.itag} " +
                    "mime=${stream.mimeType} len=${stream.contentLengthBytes} bounded=${stream.requireBoundedRange} " +
                    "chunks=${stream.useRangeChunks}/${stream.rangeChunkSizeBytes} expires=${stream.expiresAt} " +
                    "resolveMs=$resolveMs read256kMs=$readMs magic=$magic",
            )
            // WebM (EBML) or MP4 (ftyp box) header.
            assertTrue("unexpected container $magic", magic == "1a45dfa3" || bytes.copyOfRange(4, 8).decodeToString() == "ftyp")

            // Seek: read from the middle of the file.
            val total = stream.contentLengthBytes
            if (total != null) {
                val again = if (stream.isSabrOnly) SabrStreamReader(sabr, resolver, id) else ChunkedStreamReader(okHttp, resolver, id)
                again.use { r ->
                    r.open(total / 2, 64 * 1024)
                    assertEquals(64 * 1024, readAll(r).size)
                }
                // And the very end of the file.
                val tail = if (stream.isSabrOnly) SabrStreamReader(sabr, resolver, id) else ChunkedStreamReader(okHttp, resolver, id)
                tail.use { r ->
                    r.open(total - 1000, -1)
                    assertEquals(1000, readAll(r).size)
                }
            }
            ok++
        }
        assertTrue("at least 2 of ${ids.size} streams must work, got $ok", ok >= 2)
    }

    /** Without prior browse calls (no visitor data) InnerTubeX typically only yields SABR – exercise that path fully. */
    @Test
    fun coldSessionStreamIncludingSabr() {
        val id = "dQw4w9WgXcQ"
        val stream = resolver.resolveBlocking(id)
        val total = stream.contentLengthBytes ?: error("length expected")
        val t0 = System.currentTimeMillis()
        val all = StreamByteReader.create(okHttp, resolver, sabr, id).use { r ->
            assertEquals(total, r.open(0, -1))
            readAll(r)
        }
        println("COLD $id sabr=${stream.isSabrOnly} profile=${stream.profileId} bytes=${all.size}/$total fullMs=${System.currentTimeMillis() - t0}")
        assertEquals(total.toInt(), all.size)
        // Re-reading a range served from the same SABR download must be identical.
        val mid = StreamByteReader.create(okHttp, resolver, sabr, id).use { r ->
            r.open(total / 3, 4096)
            readAll(r)
        }
        assertTrue(mid.contentEquals(all.copyOfRange((total / 3).toInt(), (total / 3).toInt() + 4096)))
    }

    @Test
    fun albumWatchQueue(): Unit = runBlocking {
        val album = innerTube.searchPage("Daft Punk Random Access Memories", SearchFilter.ALBUMS)
            .items.filterIsInstance<AlbumItem>().first { it.playlistId != null }
        val queue = innerTube.watchQueue(playlistId = album.playlistId)
        println("ALBUM ${album.title} pid=${album.playlistId} items=${queue.items.items.size} cont=${queue.items.continuation != null} idx=${queue.currentIndex}")
        assertTrue(queue.items.items.size >= 5)
        val first = queue.items.items.first()
        val stream = resolver.resolveBlocking(first.id)
        val bytes = StreamByteReader.create(okHttp, resolver, sabr, first.id).use { r ->
            r.open(0, 128 * 1024)
            readAll(r)
        }
        assertEquals(128 * 1024, bytes.size)
        println("ALBUM first=${first.title} itag=${stream.itag}")

        val radio = innerTube.watchQueue(videoId = first.id, playlistId = "RDAMVM${first.id}")
        println("RADIO items=${radio.items.items.size} cont=${radio.items.continuation != null}")
        assertTrue(radio.items.items.size > 5)
        radio.items.continuation?.let { c ->
            val more = innerTube.moreQueue(c, "RDAMVM${first.id}")
            println("RADIO more=${more.items.size}")
            assertTrue(more.items.isNotEmpty())
        }
    }

    @Test
    fun invalidUrlTriggersRefresh() {
        runBlocking { innerTube.home() }
        val id = "dQw4w9WgXcQ"
        val good = resolver.resolveBlocking(id)
        assumeTrue("direct URL needed for this test", !good.isSabrOnly)
        // Poison the cache with a URL that 403s; the reader must re-resolve once and succeed.
        val poisoned = good.copy(audioUrl = good.audioUrl.replace(Regex("([?&]expire=)\\d+"), "$1100").let {
            if (it == good.audioUrl) it.replace(Regex("([?&]sig=)[^&]+"), "$1AAAA") else it
        })
        val fakeResolver = StreamResolver(
            extract = { vid, _, _, _ -> if (vid == id && !served) { served = true; poisoned } else good },
        )
        val bytes = ChunkedStreamReader(okHttp, fakeResolver, id).use { r ->
            r.open(0, 32 * 1024)
            readAll(r)
        }
        assertEquals(32 * 1024, bytes.size)
        assertTrue("re-resolve expected", served)
    }

    @Volatile
    private var served = false

    private fun readAll(r: StreamByteReader): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = r.read(buf, 0, buf.size)
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}
