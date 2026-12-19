package dev.musictv.playback

import com.metrolist.innertubex.extraction.ExtractedStream
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException

/** HTTP status error from googlevideo; 403/410 mean the signed URL is no longer valid. */
class StreamHttpException(val code: Int, message: String) : IOException(message) {
    val isUrlExpired: Boolean get() = code == 403 || code == 410
}

/**
 * Plain OkHttp helpers for reading googlevideo audio with bounded `Range` requests.
 * googlevideo throttles (or 403s) unbounded requests for many clients, so – like Metrolist's
 * HttpRangeInputStream – audio is read in chunks of roughly one minute of audio, capped at 1 MiB.
 */
object StreamHttp {
    private val contentRange = Regex("bytes (\\d+)-(\\d+)/(\\d+|\\*)")
    private const val MAX_CHUNK = 1_048_576L
    private const val MIN_CHUNK = 64 * 1024L

    /** Chunk size for bounded requests (adapted from Metrolist `directMediaChunkSize`, GPL-3.0). */
    fun chunkSize(stream: ExtractedStream): Long {
        val limit = if (stream.rangeChunkSizeBytes > 0) stream.rangeChunkSizeBytes.coerceIn(MIN_CHUNK, MAX_CHUNK) else MAX_CHUNK
        val perMinute = stream.bitrate?.takeIf { it > 0 }?.let { it.toLong() / 8L * 60L }
        return if (perMinute != null) minOf(limit, perMinute.coerceAtLeast(MIN_CHUNK)) else limit
    }

    /** Whether reads must use bounded ranges. True whenever we know the size (cheap and avoids throttling). */
    fun useChunks(stream: ExtractedStream, totalLength: Long?): Boolean =
        totalLength != null && totalLength > 0 || stream.requireBoundedRange || stream.useRangeChunks

    /**
     * Opens `[start, endInclusive]` (or `start-` when [endInclusive] is null). Throws [StreamHttpException]
     * for non-2xx responses. Caller must close the returned response.
     */
    fun openRange(client: OkHttpClient, stream: ExtractedStream, start: Long, endInclusive: Long?): Response {
        val request = Request.Builder()
            .url(stream.audioUrl)
            .apply { stream.headers.forEach { (k, v) -> header(k, v) } }
            .header("Accept", "*/*")
            .header("Accept-Encoding", "identity")
            .header("Range", "bytes=$start-${endInclusive ?: ""}")
            .build()
        val response = client.newCall(request).execute()
        if (!response.isSuccessful) {
            val code = response.code
            response.close()
            throw StreamHttpException(code, "HTTP $code for stream ${stream.videoId}")
        }
        if (start > 0 && response.code == 200) {
            response.close()
            throw IOException("Server ignored Range request")
        }
        return response
    }

    /** Total size from a `Content-Range` header, if present. */
    fun totalFromContentRange(response: Response): Long? =
        response.header("Content-Range")?.let { contentRange.matchEntire(it.trim()) }?.groupValues?.get(3)?.toLongOrNull()

    /** Determines the total media length: from the stream, else via a 1-byte probe request. */
    fun totalLength(client: OkHttpClient, stream: ExtractedStream): Long? {
        stream.contentLengthBytes?.takeIf { it > 0 }?.let { return it }
        openRange(client, stream, 0, 0).use { return totalFromContentRange(it) }
    }
}
