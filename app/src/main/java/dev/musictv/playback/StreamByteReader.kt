package dev.musictv.playback

import java.io.IOException

/** Random-access byte reader for one track's audio file (direct HTTP or SABR). */
interface StreamByteReader : AutoCloseable {
    /** Opens at [start]; [length] -1 = until end. Returns readable bytes or -1 if unknown. */
    fun open(start: Long, length: Long = -1): Long

    /** Returns bytes read, or -1 at the end of the opened range. */
    fun read(buffer: ByteArray, offset: Int, length: Int): Int

    override fun close()

    companion object {
        /** Picks the transport for [videoId]: SABR when the extractor only gave a SABR bootstrap, else direct ranges. */
        fun create(
            client: okhttp3.OkHttpClient,
            resolver: StreamResolver,
            sabr: SabrDownloads,
            videoId: String,
        ): StreamByteReader {
            val stream = resolver.resolveBlocking(videoId)
            return if (stream.isSabrOnly) SabrStreamReader(sabr, resolver, videoId) else ChunkedStreamReader(client, resolver, videoId)
        }
    }
}

val com.metrolist.innertubex.extraction.ExtractedStream.isSabrOnly: Boolean
    get() = sabrBootstrap != null && !audioUrl.startsWith("http")

/** Reads from a shared [SabrDownload]. */
class SabrStreamReader(
    private val downloads: SabrDownloads,
    private val resolver: StreamResolver,
    private val videoId: String,
) : StreamByteReader {
    private var download: SabrDownload? = null
    private var position = 0L
    private var end = -1L

    override fun open(start: Long, length: Long): Long {
        val stream = resolver.resolveBlocking(videoId)
        val d = downloads.acquire(stream)
        download = d
        val size = d.size
        if (size != null && start > size) throw ChunkedStreamReader.PositionOutOfRangeException(start, size)
        position = start
        end = when {
            length >= 0 -> if (size != null) minOf(start + length, size) else start + length
            size != null -> size
            else -> -1
        }
        return if (end < 0) -1 else end - start
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val d = download ?: throw IOException("not open")
        if (end >= 0 && position >= end) return -1
        val want = if (end >= 0) minOf(length.toLong(), end - position).toInt() else length
        val n = d.read(position, buffer, offset, want)
        if (n > 0) position += n
        return n
    }

    override fun close() {
        download?.release()
        download = null
    }
}
