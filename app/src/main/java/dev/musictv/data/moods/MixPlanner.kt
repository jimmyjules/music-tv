package dev.musictv.data.moods

import com.metrolist.innertubex.pages.SongItem
import kotlin.random.Random

/** Songs from one origin (a playlist, a radio …) that feed a dynamic mix. */
data class MixSource(val name: String, val songs: List<SongItem>)

/**
 * Pure mixing logic for the "Dynamic mix" of a mood/genre category: shuffle each source, interleave them,
 * drop duplicates (same videoId or same song under another upload), skip very long/short tracks
 * and cap the number of songs per artist so the result feels varied. User uploads (UGC) are only used as filler.
 */
object MixPlanner {
    const val DEFAULT_TARGET = 50
    const val DEFAULT_MAX_PER_ARTIST = 2
    const val UGC = "MUSIC_VIDEO_TYPE_UGC"
    private const val MIN_SECONDS = 60
    private const val MAX_SECONDS = 10 * 60

    private val bracketed = Regex("""[(\[][^)\]]*[)\]]""")
    private val featPart = Regex("""\s(feat\.?|ft\.?|featuring|with)\s.*$""")
    private val nonAlnum = Regex("""[^\p{L}\p{N}]+""")

    /** Normalized "title|artist" so that re-uploads/remasters of the same song collapse into one. */
    fun songKey(s: SongItem): String {
        val title = s.title.lowercase()
            .replace(bracketed, " ")
            .substringBefore(" - ")
            .replace(featPart, "")
            .replace(nonAlnum, "")
        return "$title|${artistKey(s)}"
    }

    fun artistKey(s: SongItem): String {
        val a = s.artists.firstOrNull() ?: return ""
        return a.id ?: a.name.lowercase().replace(nonAlnum, "")
    }

    /** Hour-long compilations and snippets do not belong in a mix. Unknown durations are kept. */
    fun isUsable(s: SongItem): Boolean = s.durationSeconds?.let { it in MIN_SECONDS..MAX_SECONDS } ?: true

    /** Keeps the first occurrence of every videoId and every [songKey]. */
    fun dedupe(songs: List<SongItem>): List<SongItem> {
        val ids = HashSet<String>()
        val keys = HashSet<String>()
        return songs.filter { ids.add(it.id) && keys.add(songKey(it)) }
    }

    /** Keeps at most [max] songs per (first) artist, preserving order. */
    fun capPerArtist(songs: List<SongItem>, max: Int): List<SongItem> {
        val count = HashMap<String, Int>()
        return songs.filter { s ->
            val k = artistKey(s)
            if (k.isEmpty()) return@filter true
            val n = count.getOrElse(k) { 0 }
            if (n >= max) false else { count[k] = n + 1; true }
        }
    }

    /** Round-robin over [lists]: a1, b1, c1, a2, b2, … */
    fun <T> interleave(lists: List<List<T>>): List<T> {
        val out = ArrayList<T>(lists.sumOf { it.size })
        val max = lists.maxOfOrNull { it.size } ?: 0
        for (i in 0 until max) for (l in lists) if (i < l.size) out += l[i]
        return out
    }

    /** Reorders so that the same artist does not play twice in a row where that can be avoided. */
    fun spreadArtists(songs: List<SongItem>): List<SongItem> {
        val rest = songs.toMutableList()
        val out = ArrayList<SongItem>(songs.size)
        while (rest.isNotEmpty()) {
            val last = out.lastOrNull()?.let(::artistKey)
            val idx = rest.indexOfFirst { last == null || artistKey(it) != last || artistKey(it).isEmpty() }.takeIf { it >= 0 } ?: 0
            out += rest.removeAt(idx)
        }
        return out
    }

    /**
     * Builds the mix: each source shuffled, interleaved, filtered, deduplicated and artist-capped, at most [target] songs.
     * If the cap leaves too few songs, it is relaxed step by step (sources with only a handful of artists).
     */
    fun build(
        sources: List<MixSource>,
        target: Int = DEFAULT_TARGET,
        maxPerArtist: Int = DEFAULT_MAX_PER_ARTIST,
        random: Random = Random.Default,
    ): List<SongItem> {
        val mixed = interleave(sources.filter { it.songs.isNotEmpty() }.shuffled(random).map { it.songs.shuffled(random) })
        // User uploads (lyric videos, covers, re-uploads) only fill up when official tracks run out.
        val unique = dedupe(mixed.filter(::isUsable)).partition { it.musicVideoType != UGC }.let { (a, b) -> a + b }
        var cap = maxPerArtist
        var result = capPerArtist(unique, cap)
        while (result.size < target && cap < maxPerArtist + 3 && result.size < unique.size) {
            cap++
            result = capPerArtist(unique, cap)
        }
        return spreadArtists(result.take(target))
    }
}
