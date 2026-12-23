package dev.musictv.data.moods

import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.models.YouTubeLocale
import com.metrolist.innertubex.pages.BrowseLink
import com.metrolist.innertubex.pages.browsePage
import com.metrolist.innertubex.pages.moodsAndGenres
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import kotlin.time.measureTimedValue

/** Builds real mixes for the Christmas category (and one ordinary mood). Only runs with LIVE=1. */
class CategoryMixLiveTest {
    private suspend fun category(it: InnerTube, match: (String) -> Boolean): MoodCategory {
        val link = it.moodsAndGenres().sections.flatMap { s -> s.items }.filterIsInstance<BrowseLink>().first { l -> match(l.title) }
        return assertNotNullV(MoodCategory.from(it.browsePage(link.id, link.params), link.title))
    }

    private fun <T> assertNotNullV(v: T?): T { assertNotNull(v); return v!! }

    @Test
    fun christmasMix() = runBlocking {
        assumeTrue(System.getenv("LIVE") == "1")
        for ((hl, gl) in listOf("de" to "DE", "en" to "US")) {
            val it = InnerTube(httpClient = HttpClient(OkHttp)).apply { locale = YouTubeLocale(gl = gl, hl = hl) }
            val cat = category(it) { t -> t.contains("Christmas", true) || t.contains("Weihnacht", true) }
            println("== $hl: ${cat.title} curated=${cat.playlists.size} queries=${CategoryMixBuilder(it).queries(cat.title)}")
            val (a, t1) = measureTimedValue { CategoryMixBuilder(it).build(cat) }
            val (b, t2) = measureTimedValue { CategoryMixBuilder(it).build(cat) }
            println("MIX A ${a.size} in $t1 artists=${a.map { s -> s.artists.firstOrNull()?.name }.toSet().size}")
            a.take(15).forEach { s -> println("   ${s.title} - ${s.artists.joinToString { x -> x.name }}") }
            println("MIX B ${b.size} in $t2 overlap=${a.map { s -> s.id }.intersect(b.map { s -> s.id }.toSet()).size}")
            assertTrue("mix A too small: ${a.size}", a.map { s -> s.id }.toSet().size >= 30)
            assertTrue("mix B too small: ${b.size}", b.map { s -> s.id }.toSet().size >= 30)
            assertNotEquals(a.map { s -> s.id }, b.map { s -> s.id })

            val shelves = MoodShelvesLoader(it)
            val pop = shelves.popularCommunity(cat.title)
            val fresh = shelves.fresh(cat.title)
            val more = shelves.moreCurated(cat.title)
            println("SHELVES popular=${pop.size} fresh=${fresh.size} curated=${more.size}")
            fresh.take(5).forEach { p -> println("   F ${p.title}") }
            assertTrue(pop.size >= 20)
        }
    }

    @Test
    fun chillMix() = runBlocking {
        assumeTrue(System.getenv("LIVE") == "1")
        val it = InnerTube(httpClient = HttpClient(OkHttp)).apply { locale = YouTubeLocale(gl = "DE", hl = "de") }
        val cat = category(it) { t -> t.contains("Chill", true) }
        val mix = CategoryMixBuilder(it).build(cat)
        println("CHILL ${cat.title} curated=${cat.playlists.size} mix=${mix.size}")
        mix.take(10).forEach { s -> println("   ${s.title} - ${s.artists.joinToString { x -> x.name }}") }
        val loader = MoodShelvesLoader(it)
        val fresh = loader.fresh(cat.title)
        println("CHILL fresh=${fresh.size}: ${fresh.take(6).joinToString { p -> p.title }}")
        assertTrue(mix.size >= 30)
    }
}
