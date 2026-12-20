package dev.musictv.data

import com.metrolist.innertubex.pages.AlbumItem
import com.metrolist.innertubex.pages.ArtistItem
import com.metrolist.innertubex.pages.PlaylistItem
import com.metrolist.innertubex.pages.SongItem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Offline tests with trimmed, anonymized fixtures captured from live TVHTML5 responses (src/test/resources/tv). */
class TvParserTest {
    private fun fixture(name: String): JsonObject =
        Json.parseToJsonElement(javaClass.getResource("/tv/$name")!!.readText()).jsonObject

    @Test
    fun likedMusicPlaylist() {
        val page = TvParser.parseBrowse(fixture("liked_vllm.json"))
        val songs = page.items.filterIsInstance<SongItem>()
        assertEquals(3, songs.size)
        assertEquals(page.items.size, songs.size)
        val first = songs[0]
        assertEquals("tstVideo001", first.id)
        assertEquals("Test Song 1", first.title)
        assertEquals(listOf("Test Artist 1"), first.artists.map { it.name })
        assertEquals(195, first.durationSeconds) // 3:15
        assertEquals("https://i.ytimg.com/vi/tstVideo001/hqdefault.jpg", first.thumbnail)
        assertEquals("MUSIC_VIDEO_TYPE_UGC", first.musicVideoType)
        assertEquals("TEST_CONTINUATION_VLLM", page.continuation)
        val header = page.header!!
        assertEquals("Musik, die ich mag", header.title)
        assertTrue(header.bylines.any { it.contains("Songs") })
        assertNull(page.message)
    }

    @Test
    fun likedMusicContinuation() {
        val page = TvParser.parseBrowse(fixture("liked_vllm_continuation.json"))
        assertEquals(listOf("tstVideo011", "tstVideo012"), page.items.map { it.id })
        assertTrue(page.items.all { it is SongItem && it.durationSeconds != null })
        assertNull(page.continuation) // last page
    }

    @Test
    fun libraryPlaylistsOnlySelectedTab() {
        val page = TvParser.parseBrowse(fixture("library_playlists.json"))
        val playlists = page.items.filterIsInstance<PlaylistItem>()
        assertEquals(3, playlists.size)
        assertEquals(page.items.size, playlists.size)
        assertEquals(listOf("VLLM", "VLPLtestPlaylist01", "VLRDATtestMix0001"), playlists.map { it.id })
        assertEquals("LM", playlists[0].playlistId)
        assertEquals("My Test Playlist", playlists[1].title)
        assertEquals("Playlists", page.title)
        // The grid's continuation, not the other tabs' reload tokens.
        assertEquals("TEST_CONTINUATION_PLAYLISTS", page.continuation)
    }

    @Test
    fun emptyTabsAndPausedHistoryGiveMessage() {
        val albums = TvParser.parseBrowse(fixture("library_albums_empty.json"))
        assertTrue(albums.items.isEmpty())
        assertTrue(!albums.message.isNullOrBlank())
        assertNull(albums.continuation)
        val history = TvParser.parseBrowse(fixture("history_paused.json"))
        assertTrue(history.items.isEmpty())
        assertEquals("Wiedergabeverlauf ist pausiert", history.message)
        assertEquals("Verlauf (pausiert)", history.title)
    }

    @Test
    fun accountInfo() {
        val acc = TvParser.parseAccount(fixture("accounts_list.json"))!!
        assertEquals("Test User", acc.name)
        assertEquals("test.user@example.com", acc.email)
        assertEquals("@testuser", acc.handle)
        assertEquals("https://example.com/photo-176.jpg", acc.photo)
    }

    @Test
    fun shelvesAlbumsArtistsAndHorizontalContinuations() {
        val json = """
        {"contents":{"tvBrowseRenderer":{"content":{"tvSurfaceContentRenderer":{"content":{"sectionListRenderer":{
          "contents":[
            {"shelfRenderer":{"title":{"runs":[{"text":"Today"}]},"content":{"horizontalListRenderer":{
              "items":[
                {"tileRenderer":{"contentType":"TILE_CONTENT_TYPE_VIDEO","contentId":"aaaaaaaaaaa",
                  "header":{"tileHeaderRenderer":{"thumbnail":{"thumbnails":[{"url":"//i.ytimg.com/a.jpg","width":10,"height":10}]},
                    "thumbnailOverlays":[{"thumbnailOverlayTimeStatusRenderer":{"text":{"simpleText":"1:02:03"}}}]}},
                  "metadata":{"tileMetadataRenderer":{"title":{"simpleText":"Song A"},
                    "lines":[{"lineRenderer":{"items":[{"lineItemRenderer":{"text":{"simpleText":"Artist A"}}}]}}]}},
                  "onSelectCommand":{"watchEndpoint":{"videoId":"aaaaaaaaaaa"}}}},
                {"tileRenderer":{"contentType":"TILE_CONTENT_TYPE_PLAYLIST",
                  "metadata":{"tileMetadataRenderer":{"title":{"simpleText":"Album B"},
                    "lines":[{"lineRenderer":{"items":[{"lineItemRenderer":{"text":{"simpleText":"Artist B"}}}]}}]}},
                  "onSelectCommand":{"browseEndpoint":{"browseId":"MPREb_test"}}}},
                {"tileRenderer":{"contentType":"TILE_CONTENT_TYPE_CHANNEL",
                  "metadata":{"tileMetadataRenderer":{"title":{"simpleText":"Artist C"}}},
                  "onSelectCommand":{"browseEndpoint":{"browseId":"UCtest"}}}},
                {"tileRenderer":{"metadata":{"tileMetadataRenderer":{"title":{"simpleText":"History"}}},
                  "onSelectCommand":{"browseEndpoint":{"browseId":"FEhistory"}}}}
              ],
              "continuations":[{"nextContinuationData":{"continuation":"SHELF_TOKEN"}}]}}}},
            {"shelfRenderer":{"title":{"simpleText":"Yesterday"},"content":{"horizontalListRenderer":{"items":[
                {"tileRenderer":{"contentType":"TILE_CONTENT_TYPE_VIDEO","metadata":{"tileMetadataRenderer":{"title":{"simpleText":"Song D"}}},
                  "onSelectCommand":{"watchEndpoint":{"videoId":"ddddddddddd"}}}}]}}}}
          ],
          "continuations":[{"nextContinuationData":{"continuation":"PAGE_TOKEN"}}]}}}}}}}
        """.trimIndent()
        val page = TvParser.parseBrowse(Json.parseToJsonElement(json).jsonObject)
        assertEquals(listOf("Today", "Yesterday"), page.sections.map { it.title })
        val (song, album, artist) = page.sections[0].items
        song as SongItem
        assertEquals(3723, song.durationSeconds)
        assertEquals("https://i.ytimg.com/a.jpg", song.thumbnail)
        assertEquals("MPREb_test", (album as AlbumItem).id)
        assertEquals("Artist B", album.artists.single().name)
        assertEquals("UCtest", (artist as ArtistItem).id)
        assertEquals(3, page.sections[0].items.size) // navigation tile dropped
        assertEquals("PAGE_TOKEN", page.continuation)
    }

    @Test
    fun durations() {
        assertEquals(75, TvParser.parseDuration("1:15"))
        assertEquals(3601, TvParser.parseDuration("1:00:01"))
        assertNull(TvParser.parseDuration("live"))
    }
}
