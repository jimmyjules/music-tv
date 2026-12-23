package dev.musictv.data.moods

import com.metrolist.innertubex.pages.ArtistRef
import com.metrolist.innertubex.pages.SongItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class MixPlannerTest {
    private fun song(id: String, title: String = "Song $id", artist: String = "Artist $id", dur: Int? = 200) =
        SongItem(id = id, title = title, thumbnail = null, artists = listOf(ArtistRef(artist, null)), durationSeconds = dur)

    @Test
    fun dedupeByIdAndByNormalizedTitle() {
        val songs = listOf(
            song("a", "Last Christmas", "Wham!"),
            song("a", "Last Christmas", "Wham!"),
            song("b", "Last Christmas (Remastered 2017)", "Wham!"),
            song("c", "LAST CHRISTMAS - Single Version", "wham"),
            song("d", "Last Christmas", "Taylor Swift"),
            song("e", "Santa Baby feat. Somebody", "Kylie"),
            song("f", "Santa Baby", "Kylie"),
        )
        assertEquals(listOf("a", "d", "e"), MixPlanner.dedupe(songs).map { it.id })
    }

    @Test
    fun capPerArtistKeepsOrder() {
        val songs = listOf(song("1", artist = "X"), song("2", artist = "Y"), song("3", artist = "X"), song("4", artist = "X"), song("5", artist = "Y"))
        assertEquals(listOf("1", "2", "3", "5"), MixPlanner.capPerArtist(songs, 2).map { it.id })
        assertEquals(listOf("1", "2"), MixPlanner.capPerArtist(songs, 1).map { it.id })
    }

    @Test
    fun interleaveRoundRobin() {
        assertEquals(listOf(1, 10, 100, 2, 20, 3), MixPlanner.interleave(listOf(listOf(1, 2, 3), listOf(10, 20), listOf(100))))
        assertEquals(emptyList<Int>(), MixPlanner.interleave(emptyList<List<Int>>()))
    }

    @Test
    fun usableSkipsHourLongCompilations() {
        assertTrue(MixPlanner.isUsable(song("a", dur = 180)))
        assertTrue(MixPlanner.isUsable(song("a", dur = null)))
        assertEquals(false, MixPlanner.isUsable(song("a", dur = 3600)))
        assertEquals(false, MixPlanner.isUsable(song("a", dur = 20)))
    }

    @Test
    fun spreadAvoidsSameArtistInARow() {
        val songs = listOf(song("1", artist = "X"), song("2", artist = "X"), song("3", artist = "Y"), song("4", artist = "Z"))
        val out = MixPlanner.spreadArtists(songs).map { it.artists.first().name }
        assertEquals(4, out.size)
        assertTrue(out.zipWithNext().none { (a, b) -> a == b })
    }

    @Test
    fun buildMixesSourcesCapsAndLimits() {
        val a = MixSource("a", (1..40).map { song("a$it", artist = "A${it % 5}") }) // only 5 artists
        val b = MixSource("b", (1..40).map { song("b$it") })
        val c = MixSource("c", (1..40).map { song("c$it") } + song("a1", artist = "A1"))
        val mix = MixPlanner.build(listOf(a, b, c), target = 50, random = Random(1))
        assertEquals(50, mix.size)
        assertEquals(mix.size, mix.map { it.id }.toSet().size)
        val perArtist = mix.groupingBy { it.artists.first().name }.eachCount()
        assertTrue(perArtist.values.all { it <= MixPlanner.DEFAULT_MAX_PER_ARTIST })
        // every source contributes
        assertTrue(listOf("a", "b", "c").all { p -> mix.any { it.id.startsWith(p) } })
        assertNotEquals(mix.map { it.id }, MixPlanner.build(listOf(a, b, c), target = 50, random = Random(2)).map { it.id })
    }

    @Test
    fun userUploadsOnlyFillUp() {
        val ugc = (1..10).map { song("u$it").copy(musicVideoType = MixPlanner.UGC) }
        val official = (1..10).map { song("o$it") }
        val small = MixPlanner.build(listOf(MixSource("m", ugc + official)), target = 10, random = Random(4))
        assertTrue(small.all { it.id.startsWith("o") })
        val big = MixPlanner.build(listOf(MixSource("m", ugc + official)), target = 15, random = Random(4))
        assertEquals(15, big.size)
    }

    @Test
    fun buildRelaxesCapWhenFewArtists() {
        val one = MixSource("x", (1..30).map { song("x$it", artist = if (it % 2 == 0) "P" else "Q") })
        val mix = MixPlanner.build(listOf(one), target = 50, random = Random(3))
        assertTrue("got ${mix.size}", mix.size in 4..10)
        assertTrue(MixPlanner.build(emptyList(), random = Random(1)).isEmpty())
    }
}
