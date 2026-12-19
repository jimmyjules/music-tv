package dev.musictv.ui

import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.pages.SearchFilter
import com.metrolist.innertubex.pages.artistPage
import com.metrolist.innertubex.pages.home
import com.metrolist.innertubex.pages.moodsAndGenres
import com.metrolist.innertubex.pages.moreSearchResults
import com.metrolist.innertubex.pages.moreSections
import com.metrolist.innertubex.pages.searchPage
import com.metrolist.innertubex.pages.ArtistItem
import dev.musictv.ui.common.thumbUrl
import dev.musictv.ui.search.querySuggestions
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Live checks of what the UI relies on. Only runs with LIVE=1. */
class UiLiveTest {
    @Test
    fun uiData() = runBlocking {
        assumeTrue(System.getenv("LIVE") == "1")
        val it = InnerTube(httpClient = HttpClient(OkHttp))
        val sugg = it.querySuggestions("daft pu")
        println("SUGGESTIONS $sugg")
        assertTrue(sugg.isNotEmpty())
        val home = it.home()
        println("HOME chips=${home.chips.map { c -> c.title }} sections=${home.sections.map { s -> s.title + ":" + s.items.size }} cont=${home.continuation != null}")
        home.sections.flatMap { s -> s.items }.take(6).forEach { i -> println("THUMB ${i::class.simpleName} ${i.thumbnail} -> ${thumbUrl(i.thumbnail, 226)}") }
        home.continuation?.let { c -> println("MORE sections=" + it.moreSections(c).sections.size) }
        val songs = it.searchPage("daft punk", SearchFilter.SONGS)
        println("SEARCH songs=${songs.items.size} cont=${songs.continuation != null} secCont=${songs.sections.lastOrNull()?.continuation != null}")
        (songs.continuation ?: songs.sections.lastOrNull()?.continuation)?.let { c -> println("SEARCH more=" + it.moreSearchResults(c).items.size) }
        val all = it.searchPage("daft punk")
        println("SEARCH all sections=${all.sections.map { s -> s.title + ":" + s.items.size }}")
        val artist = all.items.filterIsInstance<ArtistItem>().firstOrNull()
        if (artist != null) {
            val ap = it.artistPage(artist.id)
            println("ARTIST sections=${ap?.sections?.map { s -> s.title + ":" + s.items.size + " more=" + s.more?.id + "/" + (s.more?.params != null) }}")
        }
        val moods = it.moodsAndGenres()
        println("MOODS sections=${moods.sections.map { s -> s.title + ":" + s.items.size }} first=${moods.sections.firstOrNull()?.items?.firstOrNull()}")
    }
}
