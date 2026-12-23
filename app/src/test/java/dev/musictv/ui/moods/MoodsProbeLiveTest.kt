package dev.musictv.ui.moods

import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.models.YouTubeLocale
import com.metrolist.innertubex.pages.BrowseLink
import com.metrolist.innertubex.pages.PlaylistItem
import com.metrolist.innertubex.pages.SearchFilter
import com.metrolist.innertubex.pages.SongItem
import com.metrolist.innertubex.pages.browsePage
import com.metrolist.innertubex.pages.moodsAndGenres
import com.metrolist.innertubex.pages.moreSearchResults
import com.metrolist.innertubex.pages.searchPage
import com.metrolist.innertubex.pages.watchQueue
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Exploratory probe of what YouTube Music offers for a mood category. Only runs with LIVE=1. */
class MoodsProbeLiveTest {
    @Test
    fun probe() = runBlocking {
        assumeTrue(System.getenv("LIVE") == "1")
        for ((hl, gl) in listOf("de" to "DE", "en" to "US")) {
            val it = InnerTube(httpClient = HttpClient(OkHttp))
            it.locale = YouTubeLocale(gl = gl, hl = hl)
            println("===== $hl/$gl")
            val moods = it.moodsAndGenres()
            moods.sections.forEach { s -> println("MOODSEC ${s.title}: ${s.items.joinToString { i -> i.title }}") }
            val links = moods.sections.flatMap { s -> s.items }.filterIsInstance<BrowseLink>()
            val xmas = links.firstOrNull { l -> l.title.contains("Weihn", true) || l.title.contains("Christmas", true) || l.title.contains("Holiday", true) || l.title.contains("Feiertag", true) }
            println("XMAS $xmas")
            val probeCats = listOfNotNull(xmas, links.firstOrNull { l -> l.title.contains("Party", true) || l.title.contains("Chill", true) })
            for (cat in probeCats) {
                val page = it.browsePage(cat.id, cat.params)
                println("CAT ${cat.title} pageTitle=${page.title} sections=${page.sections.size} cont=${page.continuation != null}")
                page.sections.forEach { s ->
                    println("  SEC '${s.title}' n=${s.items.size} more=${s.more?.id} types=${s.items.map { i -> i::class.simpleName }.distinct()}")
                    s.items.take(4).forEach { i -> println("     - ${i.title} ${(i as? PlaylistItem)?.let { p -> p.id + " by " + p.author?.name + " | " + p.subtitle }}") }
                }
            }
            val q = xmas?.title ?: "Christmas"
            for (query in listOf(q, "Weihnachten", "Christmas", "Weihnachtslieder neu", "$q 2026", "Christmas 2026")) {
                for (f in listOf(SearchFilter.COMMUNITY_PLAYLISTS, SearchFilter.FEATURED_PLAYLISTS, SearchFilter.SONGS)) {
                    val sp = runCatching { it.searchPage(query, f) }.getOrElse { e -> println("SEARCH $query $f ERR $e"); continue }
                    val cont = sp.continuation ?: sp.sections.lastOrNull()?.continuation
                    val more = cont?.let { c -> runCatching { it.moreSearchResults(c).items.size }.getOrNull() }
                    println("SEARCH '$query' $f n=${sp.items.size} more=$more")
                    sp.items.take(6).forEach { i ->
                        when (i) {
                            is PlaylistItem -> println("     P ${i.title} | ${i.author?.name} | ${i.subtitle} | ${i.id}")
                            is SongItem -> println("     S ${i.title} - ${i.artists.joinToString { a -> a.name }} | ${i.album?.name}")
                            else -> println("     ? ${i.title}")
                        }
                    }
                }
            }
            // radio freshness
            val pl = it.searchPage(q, SearchFilter.FEATURED_PLAYLISTS).items.filterIsInstance<PlaylistItem>().firstOrNull()
            if (pl != null) {
                val a = it.watchQueue(playlistId = "RDAMPL${pl.playlistId}").items
                val b = it.watchQueue(playlistId = "RDAMPL${pl.playlistId}").items
                val plain = it.watchQueue(playlistId = pl.playlistId).items
                val ai = a.items.map { s -> s.id }; val bi = b.items.map { s -> s.id }
                println("RADIO ${pl.title}: a=${ai.size} b=${bi.size} same=${ai == bi} overlap=${ai.intersect(bi.toSet()).size} plainOverlap=${ai.intersect(plain.items.map { s -> s.id }.toSet()).size}/${plain.items.size} cont=${a.continuation != null}")
                a.items.take(8).forEach { s -> println("     R ${s.title} - ${s.artists.joinToString { x -> x.name }}") }
            }
        }
    }
}
