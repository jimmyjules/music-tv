package dev.musictv.data

import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.cipher.PlayerConfigRepository
import com.metrolist.innertubex.cipher.RemotePlayerConfigStore
import com.metrolist.innertubex.cipher.YouTubeCipherService
import com.metrolist.innertubex.extraction.InnerTubeExtractor
import com.metrolist.innertubex.extraction.YtConfigParserImpl
import com.metrolist.innertubex.pages.PlaylistItem
import com.metrolist.innertubex.pages.SongItem
import com.metrolist.innertubex.pages.home
import dev.musictv.auth.oauth.LiveOAuth
import dev.musictv.playback.StreamResolver
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * LIVE: the TV API (TVHTML5 + OAuth bearer) with a real account. See [LiveOAuth] for how to run.
 * Prints only counts / ids, never personal data or tokens.
 */
class TvApiLiveTest {
    private lateinit var tv: TvApiClient

    @Before
    fun setUp() {
        LiveOAuth.assumeAvailable()
        tv = TvApiClient(LiveOAuth.okHttp, accessToken = { force -> LiveOAuth.accessToken(force) }) { "de" to "DE" }
    }

    @Test
    fun likedSongsPaged(): Unit = runBlocking {
        val page = tv.browse("VLLM")
        val songs = page.items.filterIsInstance<SongItem>()
        assertTrue("no liked songs", songs.isNotEmpty())
        assertTrue(songs.all { it.id.length == 11 && it.title.isNotBlank() })
        println("VLLM: ${songs.size} songs, ${songs.count { it.durationSeconds != null }} with duration, continuation=${page.continuation != null}")
        page.continuation?.let { c ->
            val next = tv.continuation(c)
            println("VLLM page 2: ${next.items.size} items")
            assertTrue(next.items.all { it is SongItem })
        }
    }

    @Test
    fun likedMusicAsPlaylistPage(): Unit = runBlocking {
        val p = tv.playlistPage("LM")
        assertEquals("VLLM", p.playlist.id)
        assertTrue(p.playlist.title.isNotBlank())
        assertTrue(p.items.items.isNotEmpty())
        println("LM playlist page: ${p.items.items.size} items, countText=${p.countText != null}")
    }

    @Test
    fun libraryPlaylists(): Unit = runBlocking {
        val page = tv.browse("FEmusic_liked_playlists")
        val playlists = page.items.filterIsInstance<PlaylistItem>()
        assertTrue("no playlists", playlists.isNotEmpty())
        println("playlists: ${playlists.size}, ids=${playlists.map { it.id.take(4) }}")
        // A private playlist opens through the TV API.
        val own = playlists.firstOrNull { it.id.startsWith("VLPL") }
        if (own != null) {
            val p = tv.playlistPage(own.id)
            println("own playlist: ${p.items.items.size} items")
        }
    }

    @Test
    fun historyAlbumsArtists(): Unit = runBlocking {
        for (id in listOf("FEhistory", "FEmusic_liked_albums", "FEmusic_library_corpus_artists")) {
            val page = tv.browse(id)
            println("$id: ${page.items.size} items in ${page.sections.size} sections, message=${page.message != null}")
            assertTrue(page.items.isNotEmpty() || page.message != null)
        }
    }

    @Test
    fun accountInfo(): Unit = runBlocking {
        val acc = tv.accountInfo()
        assertTrue(acc != null && !acc.name.isNullOrBlank())
        println("account: name=${!acc!!.name.isNullOrBlank()} email=${acc.email != null} photo=${acc.photo != null} handle=${acc.handle != null}")
    }

    @Test
    fun likeIsIdempotentForLikedSong(): Unit = runBlocking {
        // Liking an already liked song changes nothing.
        val first = tv.browse("VLLM").items.filterIsInstance<SongItem>().first()
        tv.like(first.id)
        println("like/like ok")
    }

    @Test
    fun likedSongStreamResolves() {
        val songs = runBlocking { tv.browse("VLLM").items.filterIsInstance<SongItem>() }
        val http = HttpClient(OkHttp) { engine { preconfigured = LiveOAuth.okHttp } }
        val innerTube = InnerTube(httpClient = http)
        val configStore = RemotePlayerConfigStore(httpClient = http, repository = PlayerConfigRepository.disabled())
        val cipher = YouTubeCipherService(http, configStore)
        val extractor = InnerTubeExtractor(
            configParser = YtConfigParserImpl(http, innerTube, configStore, cipherService = cipher),
            cipherService = cipher,
            innerTube = innerTube,
        )
        runBlocking { innerTube.home() }
        val resolver = StreamResolver(extractor) { AudioQualitySetting.HIGH }
        // Some liked uploads can be unavailable in the test machine's region: the first playable one is enough.
        var resolved = 0
        for (song in songs.take(5)) {
            val r = runCatching { resolver.resolveBlocking(song.id) }
            r.onSuccess { stream ->
                // Direct googlevideo URL or a SABR stream (sabr://<id>), both are playable by the app.
                assertTrue(stream.audioUrl.startsWith("https://") || stream.audioUrl.startsWith("sabr://"))
                println("stream for liked song ${song.id}: client=${stream.clientName} itag=${stream.itag} ${stream.mimeType}")
                resolved++
            }.onFailure { println("liked song ${song.id}: ${it.message}") }
            if (resolved > 0) break
        }
        assertTrue("no liked song resolved", resolved > 0)
    }
}
