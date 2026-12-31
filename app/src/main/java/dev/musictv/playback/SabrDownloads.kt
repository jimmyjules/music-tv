package dev.musictv.playback

import com.metrolist.innertubex.extraction.ExtractedStream
import com.metrolist.innertubex.sabr.ExperimentalSabrApi
import com.metrolist.innertubex.sabr.SabrAudioStream
import com.metrolist.innertubex.sabr.SabrBootstrap
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.io.RandomAccessFile
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

/**
 * Downloads one SABR audio stream (InnerTubeX [SabrAudioStream]) from the start into a temp file
 * and serves blocking random-access reads from it. The whole track is fetched as fast as the server
 * allows (no playback-position pacing), which keeps seeking trivial: a read past the downloaded
 * bytes simply waits. Songs are a few MB, so this is fine even on a Fire TV Stick.
 *
 * Simplified from Metrolist's SabrInputStream (GPL-3.0).
 */
@OptIn(ExperimentalSabrApi::class)
class SabrDownload(
    httpClient: HttpClient,
    initial: ExtractedStream,
    directory: File,
    private val okHttp: OkHttpClient? = null,
    /** Resolves a replacement after [initial] broke off (null = give up). Blocking. */
    private val repair: ((failed: ExtractedStream, cause: Throwable) -> ExtractedStream?)? = null,
    private val startupTimeoutMs: Long = 20_000,
    private val stallTimeoutMs: Long = 45_000,
) {
    private val bootstrap: SabrBootstrap = initial.sabrBootstrap ?: throw IOException("No SABR bootstrap")
    val videoId: String get() = bootstrap.videoId
    val size: Long? = bootstrap.contentLengthBytes?.takeIf { it > 0 } ?: initial.contentLengthBytes?.takeIf { it > 0 }
    private val itag = initial.itag

    private val lock = Object()
    private val file: File = run {
        directory.mkdirs()
        File.createTempFile("sabr-", ".media", directory)
    }
    private val data = RandomAccessFile(file, "rw")
    private val ranges = mutableListOf<LongRange>()
    private var completed = false
    private var closed = false
    private var refs = 1 // the owning store's reference
    private var lastProgressNanos = System.nanoTime()
    private var receivedAny = false

    @Volatile
    var failure: Throwable? = null
        private set

    /** How often the download switched to a replacement stream after a break-off. */
    @Volatile
    var repairs: Int = 0
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        scope.launch {
            var source = initial
            while (true) {
                try {
                    fetch(httpClient, source)
                    val end = contiguousEnd()
                    if (size != null && end < size) throw IOException("Stream ended at byte $end of $size")
                    synchronized(lock) { completed = true; lock.notifyAll() }
                    return@launch
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    if (synchronized(lock) { closed }) return@launch
                    // SABR without attestation typically stops after ~1 MB: continue from another client/transport
                    // instead of failing the player (which stalls, retries and finally skips the song).
                    val next = if (repairs < MAX_REPAIRS && repair != null) {
                        runCatching { repair.invoke(source, e) }.getOrNull()
                            ?.takeIf { it.itag == itag && (size == null || it.contentLengthBytes == null || it.contentLengthBytes == size) }
                    } else null
                    if (next == null) {
                        synchronized(lock) {
                            failure = e
                            completed = true
                            lock.notifyAll()
                        }
                        return@launch
                    }
                    repairs++
                    source = next
                    synchronized(lock) { lastProgressNanos = System.nanoTime() }
                }
            }
        }
    }

    private suspend fun fetch(httpClient: HttpClient, source: ExtractedStream) {
        val direct = source.audioUrl.startsWith("http")
        if (direct && okHttp != null) {
            fetchDirect(okHttp, source)
        } else {
            val b = source.sabrBootstrap ?: throw IOException("Replacement has no usable transport")
            SabrAudioStream(httpClient, b).chunks().collect { chunk ->
                if (chunk.data.isNotEmpty()) write(chunk.startRange, chunk.data, chunk.data.size)
            }
        }
    }

    /** Fills everything after the contiguous prefix with bounded Range requests (direct googlevideo URL). */
    private fun fetchDirect(client: OkHttpClient, source: ExtractedStream) {
        val total = size ?: source.contentLengthBytes ?: StreamHttp.totalLength(client, source)
            ?: throw IOException("Unknown stream length")
        val chunk = StreamHttp.chunkSize(source)
        val buf = ByteArray(64 * 1024)
        var pos = contiguousEnd()
        while (pos < total) {
            if (synchronized(lock) { closed }) return
            val endInclusive = minOf(total, pos + chunk) - 1
            StreamHttp.openRange(client, source, pos, endInclusive).use { r ->
                val input = r.body.byteStream()
                while (pos <= endInclusive) {
                    val n = input.read(buf, 0, minOf(buf.size.toLong(), endInclusive + 1 - pos).toInt())
                    if (n < 0) throw IOException("Range response truncated at $pos")
                    write(pos, buf, n)
                    pos += n
                }
            }
        }
    }

    private fun write(start: Long, bytes: ByteArray, length: Int) {
        val end = start + length
        if (size != null && end > size) throw IOException("Stream exceeded its declared size")
        synchronized(lock) {
            if (closed) return
            data.seek(start)
            data.write(bytes, 0, length)
            ranges.addMerged(start until end)
            receivedAny = true
            lastProgressNanos = System.nanoTime()
            lock.notifyAll()
        }
    }

    /** Bytes downloaded contiguously from the start. */
    fun contiguousEnd(): Long = synchronized(lock) { ranges.firstOrNull { it.first == 0L }?.let { it.last + 1 } ?: 0L }

    val isComplete: Boolean get() = synchronized(lock) { completed && failure == null }

    /** Blocking read at [position]; returns -1 at end of media. */
    fun read(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        synchronized(lock) {
            if (size != null && position >= size) return -1
            while (true) {
                if (closed) throw IOException("SABR download closed")
                val available = ranges.firstOrNull { position in it }?.let { it.last + 1 - position }
                if (available != null && available > 0) {
                    val n = minOf(available, length.toLong()).toInt()
                    data.seek(position)
                    data.readFully(buffer, offset, n)
                    return n
                }
                failure?.let { throw IOException("SABR stream failed: ${it.message}", it) }
                if (completed) return -1
                val timeout = if (receivedAny) stallTimeoutMs else startupTimeoutMs
                val waitedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - lastProgressNanos)
                if (waitedMs >= timeout) throw SocketTimeoutException("SABR stream stalled")
                try {
                    lock.wait((timeout - waitedMs).coerceIn(1, 1_000))
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw InterruptedIOException("SABR read interrupted")
                }
            }
        }
    }

    fun retain(): Boolean = synchronized(lock) {
        if (closed) false else { refs++; true }
    }

    fun release() {
        val dispose = synchronized(lock) {
            refs--
            if (refs <= 0 && !closed) { closed = true; lock.notifyAll(); true } else false
        }
        if (dispose) {
            scope.cancel()
            synchronized(lock) {
                runCatching { data.close() }
                runCatching { file.delete() }
            }
        }
    }
}

/** Keeps the SABR downloads of the last few tracks (current + preloaded next). */
class SabrDownloads(
    private val httpClient: HttpClient,
    private val directory: File,
    private val maxEntries: Int = 3,
    private val okHttp: OkHttpClient? = null,
    private val repair: ((failed: ExtractedStream, cause: Throwable) -> ExtractedStream?)? = null,
) {
    private val entries = LinkedHashMap<String, SabrDownload>(8, 0.75f, true)

    init {
        // Drop leftovers from a previous process.
        directory.listFiles()?.forEach { it.delete() }
    }

    /** Returns a retained download for [stream] (caller must [SabrDownload.release]). */
    fun acquire(stream: ExtractedStream): SabrDownload {
        if (stream.sabrBootstrap == null) throw IOException("No SABR bootstrap")
        val key = "${stream.videoId}:${stream.itag}"
        val evicted = ArrayList<SabrDownload>()
        val download = synchronized(this) {
            val existing = entries[key]
            val usable = existing?.takeIf { it.failure == null && it.retain() }
            if (usable != null) return usable
            existing?.let { entries.remove(key); evicted += it }
            val d = SabrDownload(httpClient, stream, directory, okHttp, repair)
            entries[key] = d
            while (entries.size > maxEntries) {
                val oldest = entries.keys.first()
                entries.remove(oldest)?.let { evicted += it }
            }
            d.retain()
            d
        }
        evicted.forEach { it.release() }
        return download
    }

    /** Starts downloading in the background (used to preload the next track). */
    fun preload(stream: ExtractedStream) {
        if (stream.sabrBootstrap == null) return
        acquire(stream).release()
    }

    fun invalidate(videoId: String) {
        val removed = synchronized(this) {
            val keys = entries.keys.filter { it.startsWith("$videoId:") }
            keys.mapNotNull { entries.remove(it) }
        }
        removed.forEach { it.release() }
    }
}

private fun MutableList<LongRange>.addMerged(range: LongRange) {
    if (range.isEmpty()) return
    add(range)
    sortBy { it.first }
    val merged = ArrayList<LongRange>(size)
    for (r in this) {
        val prev = merged.lastOrNull()
        if (prev != null && r.first <= prev.last + 1) merged[merged.lastIndex] = prev.first..maxOf(prev.last, r.last)
        else merged += r
    }
    clear()
    addAll(merged)
}

private const val MAX_REPAIRS = 3
