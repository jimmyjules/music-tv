package dev.musictv.playback

import com.metrolist.innertubex.extraction.ExtractedStream
import dev.musictv.data.AudioQualitySetting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.time.Instant

class StreamResolverTest {
    private var now = 1_000_000_000L
    private var calls = 0
    private var quality = AudioQualitySetting.HIGH

    private fun stream(id: String, expiresAtMs: Long?) = ExtractedStream(
        videoId = id, audioUrl = "https://example.invalid/$id", headers = emptyMap(), loudnessDb = null,
        expiresAt = expiresAtMs?.let { Instant.fromEpochMilliseconds(it) }, contentLengthBytes = 100, itag = 251,
        mimeType = "audio/webm", codecs = "opus", bitrate = 128_000, sampleRate = 48_000, clientName = "TEST",
        profileId = "TEST", requireBoundedRange = false, rangeChunkSizeBytes = 0,
    )

    private val resolver = StreamResolver(
        extract = { id, _, _, _ -> calls++; stream(id, now + 6 * 3_600_000L) },
        qualityProvider = { quality },
        clock = { now },
    )

    @Test
    fun cachesUntilShortlyBeforeExpiry() {
        val a = resolver.resolveBlocking("a")
        assertSame(a, resolver.resolveBlocking("a"))
        assertEquals(1, calls)
        now += 5 * 3_600_000L + 51 * 60_000L // within the 10 min safety margin
        assertNotSame(a, resolver.resolveBlocking("a"))
        assertEquals(2, calls)
    }

    @Test
    fun forceRefreshInvalidateAndQualityChangeBypassCache() {
        resolver.resolveBlocking("a")
        resolver.resolveBlocking("a", forceRefresh = true)
        assertEquals(2, calls)
        resolver.invalidate("a")
        resolver.resolveBlocking("a")
        assertEquals(3, calls)
        quality = AudioQualitySetting.LOW
        resolver.resolveBlocking("a")
        assertEquals(4, calls)
    }

    @Test
    fun cancellingTheStartingCallerDoesNotFailOtherWaiters() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        val r = StreamResolver(
            extract = { id, _, _, _ -> started.complete(Unit); gate.await(); stream(id, null) },
            clock = { now },
        )
        val prefetch = launch(Dispatchers.Default) { r.prefetch("a") }
        started.await()
        val player = async(Dispatchers.Default) { r.resolve("a") }
        delay(50) // let the second caller join the in-flight resolution
        prefetch.cancel()
        gate.complete(Unit)
        assertEquals("a", withTimeout(5_000) { player.await() }.videoId)
        assertNotNull(r.cached("a"))
    }

    @Test
    fun brokenClientIsAvoidedButStillUsedAsLastResort() {
        val seen = mutableListOf<Set<String>>()
        var allowExcluded = true
        val r = StreamResolver(
            extract = { id, _, _, excluded ->
                seen += excluded
                if (excluded.isNotEmpty() && !allowExcluded) error("nothing else") else stream(id, null)
            },
            clock = { now },
        )
        val first = r.resolveBlocking("a")
        assertEquals(setOf<String>(), seen.last())
        assertNotNull(r.replaceBroken(first, brokenClient = true))
        assertEquals(setOf("TEST"), seen.last())
        allowExcluded = false
        r.resolveBlocking("b")
        assertEquals(listOf(setOf("TEST"), emptySet()), seen.takeLast(2))
        now += 31 * 60_000L
        r.resolveBlocking("c")
        assertEquals(emptySet<String>(), seen.last())
    }

    @Test
    fun chunkSizeIsAboutOneMinuteCappedAt1MiB() {
        val s = stream("a", null)
        assertEquals(128_000L / 8 * 60, StreamHttp.chunkSize(s))
        assertTrue(StreamHttp.chunkSize(s.copy(bitrate = 10_000_000)) <= 1_048_576L)
    }
}
