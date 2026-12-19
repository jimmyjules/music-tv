package dev.musictv.playback

import android.os.Bundle
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.metrolist.innertubex.pages.SongItem

/** Conversion between InnerTubeX songs, Media3 items and UI models. */
object MediaItems {
    const val EXTRA_ALBUM_ID = "musictv.albumId"
    const val EXTRA_ARTIST_ID = "musictv.artistId"
    const val EXTRA_DURATION_MS = "musictv.durationMs"

    private val googleImageSize = Regex("=([wsh]\\d+[^/]*)$")

    /** Requests a TV-sized artwork from googleusercontent / ytimg URLs. */
    fun largeArtwork(url: String?, size: Int = 544): String? {
        if (url.isNullOrBlank()) return null
        return when {
            url.contains("googleusercontent.com") || url.contains("ggpht.com") ->
                if (googleImageSize.containsMatchIn(url)) url.replace(googleImageSize, "=w$size-h$size-l90-rj") else "$url=w$size-h$size-l90-rj"
            url.contains("i.ytimg.com") -> url.replace(Regex("/(default|mqdefault|sddefault)\\.jpg"), "/hqdefault.jpg")
            else -> url
        }
    }

    fun fromSong(song: SongItem): MediaItem {
        val durationMs = (song.durationSeconds ?: 0) * 1000L
        val artist = song.artists.joinToString(", ") { it.name }
        val extras = Bundle().apply {
            song.album?.id?.let { putString(EXTRA_ALBUM_ID, it) }
            song.artists.firstOrNull { it.id != null }?.id?.let { putString(EXTRA_ARTIST_ID, it) }
            putLong(EXTRA_DURATION_MS, durationMs)
        }
        val meta = MediaMetadata.Builder()
            .setTitle(song.title)
            .setArtist(artist)
            .setAlbumTitle(song.album?.name)
            .setArtworkUri(largeArtwork(song.thumbnail)?.toUri())
            .setIsPlayable(true)
            .setIsBrowsable(false)
            .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
            .apply { if (durationMs > 0) setDurationMs(durationMs) }
            .setExtras(extras)
            .build()
        return MediaItem.Builder()
            .setMediaId(song.id)
            .setUri(YtUris.forVideo(song.id))
            .setMediaMetadata(meta)
            .build()
    }

    /** Re-attaches the playback URI (stripped when items cross the MediaController/Session boundary). */
    fun withPlaybackUri(item: MediaItem): MediaItem =
        if (item.localConfiguration != null || item.mediaId.isBlank()) item
        else item.buildUpon().setUri(YtUris.forVideo(item.mediaId)).build()

    fun toNowPlaying(item: MediaItem, durationOverrideMs: Long = 0): NowPlaying {
        val m = item.mediaMetadata
        val extras = m.extras
        return NowPlaying(
            videoId = item.mediaId,
            title = m.title?.toString().orEmpty(),
            artist = m.artist?.toString().orEmpty(),
            artworkUrl = m.artworkUri?.toString(),
            durationMs = durationOverrideMs.takeIf { it > 0 } ?: m.durationMs ?: extras?.getLong(EXTRA_DURATION_MS) ?: 0L,
            albumId = extras?.getString(EXTRA_ALBUM_ID),
            artistId = extras?.getString(EXTRA_ARTIST_ID),
        )
    }
}
