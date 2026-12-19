package dev.musictv.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import okhttp3.OkHttpClient
import java.io.IOException

/** URIs of the form `musictv://yt/<videoId>` are resolved lazily right before playback. */
object YtUris {
    const val SCHEME = "musictv"
    private const val HOST = "yt"
    fun forVideo(videoId: String): Uri = Uri.Builder().scheme(SCHEME).authority(HOST).appendPath(videoId).build()
    fun videoId(uri: Uri): String? = if (uri.scheme == SCHEME) uri.lastPathSegment else null
}

/**
 * Media3 [DataSource] that turns `musictv://yt/<videoId>` into googlevideo bytes.
 * Delegates to [StreamByteReader] (SABR or [ChunkedStreamReader]): resolves (cached) via [StreamResolver], reads bounded Range
 * chunks via OkHttp and, on HTTP 403/410, invalidates the cached URL and re-resolves once.
 */
@UnstableApi
class YtStreamDataSource(
    private val client: OkHttpClient,
    private val resolver: StreamResolver,
    private val sabr: SabrDownloads,
) : BaseDataSource(/* isNetwork = */ true) {

    private var uri: Uri? = null
    private var reader: StreamByteReader? = null
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        val videoId = YtUris.videoId(dataSpec.uri) ?: throw IOException("Not a musictv uri: ${dataSpec.uri}")
        transferInitializing(dataSpec)
        val available = try {
            val r = StreamByteReader.create(client, resolver, sabr, videoId)
            reader = r
            r.open(dataSpec.position, if (dataSpec.length == C.LENGTH_UNSET.toLong()) -1 else dataSpec.length)
        } catch (e: StreamHttpException) {
            throw HttpDataSource.InvalidResponseCodeException(e.code, e.message, e, emptyMap(), dataSpec, ByteArray(0))
        } catch (e: ChunkedStreamReader.PositionOutOfRangeException) {
            throw DataSourceException(e, PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        }
        opened = true
        transferStarted(dataSpec)
        return if (available < 0) C.LENGTH_UNSET.toLong() else available
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val r = reader ?: return C.RESULT_END_OF_INPUT
        val n = try {
            r.read(buffer, offset, length)
        } catch (e: StreamHttpException) {
            throw HttpDataSource.InvalidResponseCodeException(e.code, e.message, e, emptyMap(), DataSpec(uri ?: Uri.EMPTY), ByteArray(0))
        }
        if (n < 0) return C.RESULT_END_OF_INPUT
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        reader?.close()
        reader = null
        if (opened) {
            opened = false
            transferEnded()
        }
    }

    class Factory(
        private val client: OkHttpClient,
        private val resolver: StreamResolver,
        private val sabr: SabrDownloads,
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource = YtStreamDataSource(client, resolver, sabr)
    }

    /** Resolves the stream before the cache layer so the cache key can include the itag. */
    class CacheKeyResolver(private val resolver: StreamResolver) : ResolvingDataSource.Resolver {
        override fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
            val videoId = YtUris.videoId(dataSpec.uri) ?: return dataSpec
            val stream = resolver.resolveBlocking(videoId)
            return dataSpec.buildUpon().setKey("$videoId:${stream.itag}").build()
        }
    }
}

/** Don't let ExoPlayer retry loads that failed because the stream could not be resolved at all. */
@UnstableApi
class YtLoadErrorPolicy : androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy() {
    override fun getRetryDelayMsFor(loadErrorInfo: androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val unresolvable = generateSequence(loadErrorInfo.exception as Throwable) { it.cause?.takeUnless { c -> c === it } }
            .any { it is StreamUnavailableException }
        return if (unresolvable) C.TIME_UNSET else super.getRetryDelayMsFor(loadErrorInfo)
    }
}
