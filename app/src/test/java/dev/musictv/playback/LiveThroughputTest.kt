package dev.musictv.playback

import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.cipher.PlayerConfigRepository
import com.metrolist.innertubex.cipher.RemotePlayerConfigStore
import com.metrolist.innertubex.cipher.YouTubeCipherService
import com.metrolist.innertubex.extraction.InnerTubeExtractor
import com.metrolist.innertubex.extraction.YtConfigParserImpl
import com.metrolist.innertubex.pages.home
import com.metrolist.innertubex.pages.watchQueue
import dev.musictv.data.AudioQualitySetting
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * LIVE diagnostic: downloads whole tracks of a radio through the app's readers and compares the
 * download speed with the playback speed (bitrate). A ratio below ~1.5x or long single stalls mean
 * the player will rebuffer.
 */
class LiveThroughputTest {
    private lateinit var okHttp: OkHttpClient
    private lateinit var innerTube: InnerTube
    private lateinit var resolver: StreamResolver
    private lateinit var sabr: SabrDownloads
    private lateinit var extractor: InnerTubeExtractor

    @Before
    fun setUp() {
        assumeTrue(System.getenv("LIVE") == "1")
        okHttp = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
        val http = HttpClient(OkHttp) { engine { preconfigured = okHttp } }
        innerTube = InnerTube(httpClient = http)
        val configStore = RemotePlayerConfigStore(httpClient = http, repository = PlayerConfigRepository.disabled())
        val cipher = YouTubeCipherService(http, configStore)
        extractor = InnerTubeExtractor(
            configParser = YtConfigParserImpl(http, innerTube, configStore, cipherService = cipher),
            cipherService = cipher,
            innerTube = innerTube,
        )
        resolver = StreamResolver(extractor) { AudioQualitySetting.HIGH }
        sabr = SabrDownloads(
            http, java.nio.file.Files.createTempDirectory("sabr-tp").toFile(), okHttp = okHttp,
            repair = { failed, cause ->
                println("TP REPAIR ${failed.videoId} client=${failed.clientName} cause=${cause.message}")
                resolver.replaceBroken(failed, brokenClient = with(PlaybackComponents) { cause.isAttestationFailure() })
            },
        )
    }

    @Test
    fun radioThroughput() {
        if (System.getenv("COLD") != "1") runBlocking { innerTube.home() }
        val seed = System.getenv("SEED") ?: "kJQP7kiw5Fk"
        val ids = runBlocking { innerTube.watchQueue(videoId = seed, playlistId = "RDAMVM$seed") }
            .items.items.map { it.id }.take((System.getenv("N") ?: "6").toInt())
        for (id in ids) {
            val t0 = System.nanoTime()
            val stream = try { resolver.resolveBlocking(id) } catch (e: Exception) { println("TP $id RESOLVE FAIL ${e.message}"); continue }
            val resolveMs = (System.nanoTime() - t0) / 1_000_000
            val total = stream.contentLengthBytes ?: -1
            val bitrate = stream.bitrate ?: 0
            val t1 = System.nanoTime()
            var maxGapMs = 0L
            var bytes = 0L
            var firstByteMs = -1L
            var err: String? = null
            try {
                StreamByteReader.create(okHttp, resolver, sabr, id).use { r ->
                    r.open(0, -1)
                    val buf = ByteArray(32 * 1024)
                    var last = System.nanoTime()
                    while (true) {
                        val n = r.read(buf, 0, buf.size)
                        val now = System.nanoTime()
                        if (n < 0) break
                        if (firstByteMs < 0) firstByteMs = (now - t1) / 1_000_000 else maxGapMs = maxOf(maxGapMs, (now - last) / 1_000_000)
                        last = now
                        bytes += n
                    }
                }
            } catch (e: Exception) { err = "${e::class.simpleName}: ${e.message}" }
            val ms = (System.nanoTime() - t1) / 1_000_000
            val audioSec = if (bitrate > 0) bytes * 8.0 / bitrate else 0.0
            val ratio = if (ms > 0) audioSec / (ms / 1000.0) else 0.0
            println(
                "TP $id client=${stream.clientName} sabr=${stream.isSabrOnly} itag=${stream.itag} br=$bitrate " +
                    "bytes=$bytes/$total resolveMs=$resolveMs firstByteMs=$firstByteMs dlMs=$ms maxGapMs=$maxGapMs " +
                    "speed=${"%.1f".format(ratio)}x err=$err",
            )
        }
    }

    /** Cold session: which clients yield what, and does excluding WEB_REMIX give a full download? */
    @Test
    fun coldClientProbe() {
        val ids = listOf("kJQP7kiw5Fk", "dQw4w9WgXcQ", "fJ9rUzIMcZQ", "AMTAQ-AJS4Y")
        for (excl in listOf(emptySet(), setOf("WEB_REMIX"))) for (id in ids) {
            val s = runCatching {
                runBlocking { extractor.extract(videoId = id, hints = StreamResolver.HINTS, excludedClients = excl, audioQuality = com.metrolist.innertubex.extraction.AudioQuality.HIGH) }
            }.getOrElse { println("PROBE excl=$excl $id FAIL ${it.message}"); null } ?: continue
            val r = StreamResolver(extract = { _, _, _, _ -> s })
            val t = System.nanoTime()
            val res = runCatching {
                StreamByteReader.create(okHttp, r, sabr, id).use { rd ->
                    rd.open(0, -1); val b = ByteArray(32768); var n = 0L
                    while (true) { val k = rd.read(b, 0, b.size); if (k < 0) break; n += k }; n
                }
            }
            println("PROBE excl=$excl $id client=${s.clientName} profile=${s.profileId} sabr=${s.isSabrOnly} itag=${s.itag} len=${s.contentLengthBytes} got=${res.getOrNull()} ms=${(System.nanoTime()-t)/1000000} err=${res.exceptionOrNull()?.message}")
            sabr.invalidate(id)
        }
    }

    /** Forces a WEB_REMIX SABR stream (breaks off without attestation) and checks the download repairs itself. */
    @Test
    fun forcedWebRemixSabrIsRepaired() {
        val id = System.getenv("SEED") ?: "dQw4w9WgXcQ"
        val forced = runBlocking {
            extractor.extract(videoId = id, hints = StreamResolver.HINTS, excludedClients = setOf("VISIONOS"),
                audioQuality = com.metrolist.innertubex.extraction.AudioQuality.HIGH)
        } ?: error("no stream")
        println("TP FORCED client=${forced.clientName} sabr=${forced.isSabrOnly} itag=${forced.itag} len=${forced.contentLengthBytes}")
        assumeTrue(forced.isSabrOnly)
        val d = sabr.acquire(forced)
        val t = System.nanoTime()
        var pos = 0L
        val buf = ByteArray(32768)
        while (true) { val n = d.read(pos, buf, 0, buf.size); if (n < 0) break; pos += n }
        println("TP FORCED got=$pos/${forced.contentLengthBytes} repairs=${d.repairs} ms=${(System.nanoTime() - t) / 1_000_000} avoided=${resolver.avoidedClients()}")
        org.junit.Assert.assertEquals(forced.contentLengthBytes, pos)
        d.release()
    }
}
