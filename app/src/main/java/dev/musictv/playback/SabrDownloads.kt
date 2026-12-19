package dev.musictv.playback

import com.metrolist.innertubex.extraction.ExtractedStream
import com.metrolist.innertubex.sabr.ExperimentalSabrApi
import com.metrolist.innertubex.sabr.SabrAudioStream
import com.metrolist.innertubex.sabr.SabrBootstrap
import com.metrolist.innertubex.sabr.SabrChunk
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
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
    private val bootstrap: SabrBootstrap,
    directory: File,
    private val startupTimeoutMs: Long = 20_000,
    private val stallTimeoutMs: Long = 45_000,
) {
    val videoId: String get() = bootstrap.videoId
    val size: Long? = bootstrap.contentLengthBytes?.takeIf { it > 0 }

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

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        scope.launch {
            try {
                SabrAudioStream(httpClient, bootstrap).chunks().collect(::append)
                synchronized(lock) {
                    val end = contiguousEnd()
                    if (size != null && end < size) failure = IOException("SABR stream ended at byte $end of $size")
                    completed = true
                    lock.notifyAll()
                }
            } catch (e: Throwable) {
                synchronized(lock) {
                    if (!closed) failure = e
                    completed = true
                    lock.notifyAll()
                }
            }
        }
    }

    private fun append(chunk: SabrChunk) {
        if (chunk.data.isEmpty()) return
        val end = chunk.endRangeExclusive
        if (size != null && end > size) throw IOException("SABR stream exceeded its declared size")
        synchronized(lock) {
            if (closed) return
            data.seek(chunk.startRange)
            data.write(chunk.data)
            ranges.addMerged(chunk.startRange until end)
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
) {
    private val entries = LinkedHashMap<String, SabrDownload>(8, 0.75f, true)

    init {
        // Drop leftovers from a previous process.
        directory.listFiles()?.forEach { it.delete() }
    }

    /** Returns a retained download for [stream] (caller must [SabrDownload.release]). */
    fun acquire(stream: ExtractedStream): SabrDownload {
        val bootstrap = stream.sabrBootstrap ?: throw IOException("No SABR bootstrap")
        val key = "${stream.videoId}:${stream.itag}"
        val evicted = ArrayList<SabrDownload>()
        val download = synchronized(this) {
            val existing = entries[key]
            val usable = existing?.takeIf { it.failure == null && it.retain() }
            if (usable != null) return usable
            existing?.let { entries.remove(key); evicted += it }
            val d = SabrDownload(httpClient, bootstrap, directory)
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
