package dev.musictv.playback

import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.innertubex.extraction.ContentHints
import com.metrolist.innertubex.extraction.ExtractedStream
import com.metrolist.innertubex.extraction.InnerTubeExtractor
import dev.musictv.data.AudioQualitySetting
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

/** Thrown when a videoId cannot be turned into a playable direct stream. */
class StreamUnavailableException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * Resolves videoIds to direct googlevideo stream URLs via InnerTubeX and caches them until shortly
 * before they expire. Pure Kotlin (no Android types) so it can be exercised by JVM tests.
 *
 * HLS is disabled; direct (bounded range) URLs and SABR are allowed. Without a PO-token provider
 * most clients only yield SABR (e.g. VISIONOS), which [SabrDownloads] handles.
 */
class StreamResolver(
    private val extract: suspend (videoId: String, hints: ContentHints, quality: AudioQuality, excludedClients: Set<String>) -> ExtractedStream?,
    private val qualityProvider: () -> AudioQualitySetting = { AudioQualitySetting.HIGH },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    constructor(extractor: InnerTubeExtractor, qualityProvider: () -> AudioQualitySetting) : this(
        extract = { id, hints, q, excluded -> extractor.extract(videoId = id, hints = hints, excludedClients = excluded, audioQuality = q) },
        qualityProvider = qualityProvider,
    )

    private class Entry(val stream: ExtractedStream, val validUntilMs: Long, val quality: AudioQualitySetting)

    private val lock = Any()
    private val cache = LinkedHashMap<String, Entry>(16, 0.75f, true)
    private val inFlight = HashMap<String, CompletableDeferred<ExtractedStream>>()
    private val resolveMutex = Mutex()

    /** Clients whose streams recently broke off mid-track (e.g. SABR attestation), mapped to "avoid until". */
    private val cooldown = HashMap<String, Long>()

    /**
     * Avoid [clientName] for new resolutions for a while: its streams broke off mid-track (typically WEB_REMIX SABR
     * asking for attestation after ~1 MB). Extraction falls back to it anyway if nothing else works.
     */
    fun reportBrokenClient(clientName: String) {
        synchronized(lock) { cooldown[clientName] = clock() + CLIENT_COOLDOWN_MS }
    }

    fun avoidedClients(): Set<String> = synchronized(lock) {
        val now = clock()
        cooldown.entries.removeAll { it.value <= now }
        cooldown.keys.toSet()
    }

    /**
     * A stream of [failed] broke off: avoid its client, drop it from the cache and resolve again. Returns null if no
     * replacement could be resolved. Blocking (called from download threads).
     */
    fun replaceBroken(failed: ExtractedStream, brokenClient: Boolean): ExtractedStream? {
        if (brokenClient) reportBrokenClient(failed.clientName)
        invalidate(failed.videoId)
        return runCatching { resolveBlocking(failed.videoId, forceRefresh = true) }.getOrNull()
    }

    /** Returns a cached stream if still valid, otherwise resolves it. [forceRefresh] bypasses the cache. */
    suspend fun resolve(videoId: String, forceRefresh: Boolean = false): ExtractedStream {
        val quality = qualityProvider()
        if (!forceRefresh) cached(videoId, quality)?.let { return it }
        val (deferred, owner) = synchronized(lock) {
            val existing = inFlight[videoId]
            if (existing != null && !forceRefresh) existing to false
            else CompletableDeferred<ExtractedStream>().also { inFlight[videoId] = it } to true
        }
        if (!owner) return deferred.await()
        // The resolution is shared: cancelling the caller that started it (e.g. a prefetch cancelled
        // because the user skipped onto exactly that track) must not fail the loader waiting on it.
        withContext(NonCancellable + Dispatchers.IO) {
            try {
                val stream = doResolve(videoId, quality)
                synchronized(lock) {
                    cache[videoId] = Entry(stream, validUntil(stream), quality)
                    while (cache.size > MAX_ENTRIES) cache.remove(cache.keys.first())
                }
                deferred.complete(stream)
            } catch (e: Throwable) {
                deferred.completeExceptionally(
                    if (e is CancellationException) StreamUnavailableException("Stream resolution cancelled", e) else e,
                )
            } finally {
                synchronized(lock) { if (inFlight[videoId] === deferred) inFlight.remove(videoId) }
            }
        }
        return deferred.await()
    }

    /** Blocking variant for Media3 loader threads. */
    fun resolveBlocking(videoId: String, forceRefresh: Boolean = false): ExtractedStream =
        runBlocking { resolve(videoId, forceRefresh) }

    fun cached(videoId: String, quality: AudioQualitySetting = qualityProvider()): ExtractedStream? = synchronized(lock) {
        val e = cache[videoId] ?: return null
        if (e.validUntilMs <= clock() || e.quality != quality) {
            cache.remove(videoId); null
        } else e.stream
    }

    fun invalidate(videoId: String) {
        synchronized(lock) { cache.remove(videoId) }
    }

    /** Fire-and-forget pre-resolution; errors are swallowed (they resurface when actually played). */
    suspend fun prefetch(videoId: String) {
        try {
            resolve(videoId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
        }
    }

    private suspend fun doResolve(videoId: String, quality: AudioQualitySetting): ExtractedStream {
        // Serialise extractions: InnerTubeX shares cipher/player config state and the TV has few cores.
        val avoided = avoidedClients()
        val stream = resolveMutex.withLock {
            suspend fun attempt(excluded: Set<String>) = extract(videoId, HINTS, quality.toAudioQuality(), excluded)
            try {
                val preferred = if (avoided.isEmpty()) null else runCatching { attempt(avoided) }.getOrElse {
                    if (it is CancellationException) throw it
                    null
                }
                preferred ?: attempt(emptySet())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                throw StreamUnavailableException("Could not resolve stream: ${e.message ?: e::class.simpleName}", e)
            }
        } ?: throw StreamUnavailableException("No playable stream")
        if (!stream.audioUrl.startsWith("http") && stream.sabrBootstrap == null) {
            throw StreamUnavailableException("No usable transport")
        }
        return stream
    }

    private fun validUntil(stream: ExtractedStream): Long {
        val now = clock()
        val expires = stream.expiresAt?.toEpochMilliseconds()
        return if (expires != null) maxOf(now + 30_000L, expires - EXPIRY_MARGIN_MS) else now + DEFAULT_TTL_MS
    }

    companion object {
        private const val MAX_ENTRIES = 40
        private const val EXPIRY_MARGIN_MS = 10 * 60_000L
        private const val DEFAULT_TTL_MS = 60 * 60_000L
        private const val CLIENT_COOLDOWN_MS = 30 * 60_000L

        val HINTS: ContentHints = ContentHints(wantVideo = false)
            .withStreamCapabilities(allowHls = false, allowSabr = true, allowBoundedRange = true, allowProgressive = false)

        fun AudioQualitySetting.toAudioQuality(): AudioQuality = when (this) {
            AudioQualitySetting.HIGH -> AudioQuality.HIGH
            AudioQualitySetting.MEDIUM -> AudioQuality.MP4
            AudioQualitySetting.LOW -> AudioQuality.LOW
        }
    }
}
