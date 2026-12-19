package dev.musictv.playback

import com.metrolist.innertubex.extraction.ExtractedStream
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.IOException
import java.io.InputStream

/**
 * Pure-JVM reader for one googlevideo audio stream: resolves via [StreamResolver], reads `[start, end)`
 * in bounded Range chunks and re-resolves once on HTTP 403/410. Used by [YtStreamDataSource] and by tests.
 * Not thread-safe; one instance per open.
 */
class ChunkedStreamReader(
    private val client: OkHttpClient,
    private val resolver: StreamResolver,
    private val videoId: String,
    /** Override for tests; null = [StreamHttp.chunkSize]. */
    private val chunkSizeOverride: Long? = null,
) : StreamByteReader {
    var stream: ExtractedStream? = null
        private set

    /** Total media length, if known. Valid after [open]. */
    var totalLength: Long? = null
        private set

    var position = 0L
        private set
    private var end = UNBOUNDED // exclusive
    private var chunked = false
    private var chunkEnd = 0L
    private var refreshed = false
    private var response: Response? = null
    private var input: InputStream? = null

    /** HTTP status of the most recent chunk response. */
    var lastStatus: Int = 0
        private set

    /**
     * Opens the stream at [start]. [length] = -1 means "until the end".
     * Returns the number of readable bytes or -1 if unknown.
     */
    override fun open(start: Long, length: Long): Long {
        val s = resolver.resolveBlocking(videoId)
        stream = s
        val total = withUrlRefresh { StreamHttp.totalLength(client, stream!!) }
        totalLength = total
        position = start
        if (total != null && start > total) throw PositionOutOfRangeException(start, total)
        end = when {
            length >= 0 -> if (total != null) minOf(start + length, total) else start + length
            total != null -> total
            else -> UNBOUNDED
        }
        chunked = end != UNBOUNDED && StreamHttp.useChunks(s, total)
        if (end == UNBOUNDED || position < end) openChunk()
        return if (end == UNBOUNDED) -1 else end - position
    }

    private fun openChunk() {
        closeResponse()
        val requestEnd: Long? = if (chunked) {
            chunkEnd = minOf(end, position + (chunkSizeOverride ?: StreamHttp.chunkSize(stream!!)))
            chunkEnd - 1
        } else {
            chunkEnd = end
            if (end == UNBOUNDED) null else end - 1
        }
        val r = withUrlRefresh { StreamHttp.openRange(client, stream!!, position, requestEnd) }
        lastStatus = r.code
        response = r
        input = r.body.byteStream()
    }

    private fun <T> withUrlRefresh(block: () -> T): T {
        try {
            return block()
        } catch (e: StreamHttpException) {
            if (!e.isUrlExpired || refreshed) throw e
            refreshed = true
            val old = stream!!
            resolver.invalidate(old.videoId)
            val fresh = resolver.resolveBlocking(old.videoId, forceRefresh = true)
            if (fresh.itag != old.itag) {
                // Cache key and already-extracted bytes belong to the old format; let the player re-prepare.
                throw IOException("Stream format changed after refresh (${old.itag} -> ${fresh.itag})", e)
            }
            stream = fresh
            return block()
        }
    }

    /** Returns bytes read, or -1 at end of the requested range. */
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        while (true) {
            if (end != UNBOUNDED && position >= end) return -1
            val inp = input ?: return -1
            var want = length.toLong()
            if (end != UNBOUNDED) want = minOf(want, end - position)
            if (chunked) want = minOf(want, chunkEnd - position)
            val n = if (want <= 0) -1 else inp.read(buffer, offset, want.toInt())
            if (n > 0) {
                position += n
                return n
            }
            if (chunked && position < end) {
                if (position < chunkEnd) throw IOException("Stream chunk truncated at $position (expected $chunkEnd)")
                openChunk()
                continue
            }
            if (end != UNBOUNDED && position < end) throw IOException("Stream truncated at $position of $end")
            return -1
        }
    }

    override fun close() {
        closeResponse()
    }

    private fun closeResponse() {
        runCatching { input?.close() }
        runCatching { response?.close() }
        input = null
        response = null
    }

    class PositionOutOfRangeException(val position: Long, val total: Long) :
        IOException("Position $position beyond length $total")

    private companion object {
        const val UNBOUNDED = -1L
    }
}
