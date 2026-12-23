package dev.musictv.data.moods

import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.pages.BrowsePage
import com.metrolist.innertubex.pages.PageContinuation
import com.metrolist.innertubex.pages.PlaylistItem
import com.metrolist.innertubex.pages.SearchFilter
import com.metrolist.innertubex.pages.SongItem
import com.metrolist.innertubex.pages.moreSearchResults
import com.metrolist.innertubex.pages.searchPage
import com.metrolist.innertubex.pages.watchQueue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.util.Calendar
import kotlin.math.pow
import kotlin.random.Random

/** What the mix builder needs to know about a mood/genre category page. */
data class MoodCategory(
    val title: String,
    /** YouTube's curated playlists of the category page, best first. */
    val playlists: List<PlaylistItem>,
) {
    companion object {
        /**
         * Takes the playlists of a category page. YouTube's own "Community playlists" shelf on category pages
         * is mostly unrelated filler (live probe Dec 2026: 4 Christmas lists, then ~100 chill/jazz lists), so it is skipped.
         */
        fun from(page: BrowsePage, fallbackTitle: String? = null): MoodCategory? {
            val title = page.title ?: fallbackTitle ?: return null
            val playlists = page.sections
                .filterNot { it.title.orEmpty().contains("community", ignoreCase = true) }
                .flatMap { it.items.filterIsInstance<PlaylistItem>() }
                .distinctBy { it.playlistId }
            return MoodCategory(title, playlists)
        }
    }
}

/**
 * Builds a fresh queue for a mood/genre category from several sources each time:
 * a YouTube radio seeded from a random curated playlist, songs sampled from random curated playlists and
 * from popular/recent community playlists found by searching the category title. All anonymous InnerTube calls.
 */
class CategoryMixBuilder(
    private val innerTube: InnerTube,
    private val random: Random = Random.Default,
) {
    /** Search queries for the category: its title plus a localized alias where YouTube's title is English. */
    fun queries(title: String): List<String> {
        val hl = runCatching { innerTube.locale.hl }.getOrDefault("en")
        val alias = if (hl.startsWith("de")) DE_ALIASES[title.lowercase()] else null
        return listOfNotNull(title, alias).distinct()
    }

    /** "Christmas 2026" – recent community lists usually carry the year in the title. */
    fun freshQuery(title: String): String = "${queries(title).last()} ${currentYear()}"

    suspend fun build(category: MoodCategory, target: Int = MixPlanner.DEFAULT_TARGET): List<SongItem> = withContext(Dispatchers.IO) {
        coroutineScope {
            val qs = queries(category.title)
            val featured = qs.map { q -> async { searchPlaylists(q, SearchFilter.FEATURED_PLAYLISTS) } }
            val community = qs.map { q -> async { searchPlaylists(q, SearchFilter.COMMUNITY_PLAYLISTS) } }
            val fresh = async { searchPlaylists(freshQuery(category.title), SearchFilter.COMMUNITY_PLAYLISTS) }

            val curated = (category.playlists + featured.awaitAll().flatten()).distinctBy { it.playlistId }
            val communityLists = community.awaitAll().let(MixPlanner::interleave).distinctBy { it.playlistId }
            val freshLists = fresh.await().filter { p -> communityLists.none { it.playlistId == p.playlistId } }

            val radioSeed = pickWeighted(curated.ifEmpty { communityLists }, 1)
            val picks = pickWeighted(curated - radioSeed.toSet(), CURATED_PICKS) +
                pickWeighted(communityLists, COMMUNITY_PICKS) +
                pickWeighted(freshLists, FRESH_PICKS)

            val jobs = radioSeed.map { p -> async { MixSource("radio:${p.title}", queue("RDAMPL${p.playlistId}")) } } +
                picks.distinctBy { it.playlistId }.map { p -> async { MixSource(p.title, queue(p.playlistId)) } }
            val sources = jobs.awaitAll()
            MixPlanner.build(sources, target = target, random = random)
        }
    }

    private suspend fun queue(playlistId: String): List<SongItem> =
        runCatching { innerTube.watchQueue(playlistId = playlistId).items.items }.getOrDefault(emptyList())

    private suspend fun searchPlaylists(query: String, filter: SearchFilter): List<PlaylistItem> =
        runCatching { innerTube.searchPage(query, filter).items.filterIsInstance<PlaylistItem>() }.getOrDefault(emptyList())

    /** Picks [k] distinct items, biased towards the start of the list (the most relevant/popular ones). */
    fun <T> pickWeighted(items: List<T>, k: Int): List<T> {
        val pool = items.take(PICK_WINDOW).toMutableList()
        val out = ArrayList<T>(k)
        while (out.size < k && pool.isNotEmpty()) {
            val idx = (random.nextDouble().pow(1.6) * pool.size).toInt().coerceIn(0, pool.lastIndex)
            out += pool.removeAt(idx)
        }
        return out
    }

    companion object {
        const val CURATED_PICKS = 3
        const val COMMUNITY_PICKS = 3
        const val FRESH_PICKS = 1
        private const val PICK_WINDOW = 15

        /** YouTube keeps some category titles English in German ("Christmas"); German searches find German lists. */
        private val DE_ALIASES = mapOf(
            "christmas" to "Weihnachten",
            "holiday" to "Weihnachten",
            "feel good" to "Gute Laune",
            "sleep" to "Schlafen",
        )

        fun currentYear(): Int = Calendar.getInstance().get(Calendar.YEAR)
    }
}

/** Loads playlist shelves for a category page beyond YouTube's own sections. */
class MoodShelvesLoader(private val innerTube: InnerTube) {
    private val helper = CategoryMixBuilder(innerTube)

    /** Popular community playlists for the category title (and its alias), two result pages each. */
    suspend fun popularCommunity(title: String): List<PlaylistItem> = withContext(Dispatchers.IO) {
        coroutineScope {
            helper.queries(title).map { q -> async { searchPaged(q, SearchFilter.COMMUNITY_PLAYLISTS, pages = 2) } }
                .awaitAll().let(MixPlanner::interleave).distinctBy { it.playlistId }
        }
    }

    /** Recent community playlists ("<title> <year>"). */
    suspend fun fresh(title: String): List<PlaylistItem> = withContext(Dispatchers.IO) {
        searchPaged(helper.freshQuery(title), SearchFilter.COMMUNITY_PLAYLISTS, pages = 1)
    }

    /** More curated YouTube Music playlists found by search. */
    suspend fun moreCurated(title: String): List<PlaylistItem> = withContext(Dispatchers.IO) {
        coroutineScope {
            helper.queries(title).map { q -> async { searchPaged(q, SearchFilter.FEATURED_PLAYLISTS, pages = 1) } }
                .awaitAll().let(MixPlanner::interleave).distinctBy { it.playlistId }
        }
    }

    private suspend fun searchPaged(query: String, filter: SearchFilter, pages: Int): List<PlaylistItem> {
        val first = runCatching { innerTube.searchPage(query, filter) }.getOrNull() ?: return emptyList()
        val out = first.items.filterIsInstance<PlaylistItem>().toMutableList()
        var cont: PageContinuation? = first.continuation ?: first.sections.lastOrNull()?.continuation
        repeat(pages - 1) {
            val c = cont ?: return@repeat
            val more = runCatching { innerTube.moreSearchResults(c) }.getOrNull() ?: return@repeat
            out += more.items.filterIsInstance<PlaylistItem>()
            cont = more.continuation
        }
        return out.distinctBy { it.playlistId }
    }
}
