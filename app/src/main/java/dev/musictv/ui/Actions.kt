package dev.musictv.ui

import android.net.Uri
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.navigation.NavHostController
import com.metrolist.innertubex.pages.AlbumItem
import com.metrolist.innertubex.pages.ArtistItem
import com.metrolist.innertubex.pages.ArtistRef
import com.metrolist.innertubex.pages.BrowseLink
import com.metrolist.innertubex.pages.EpisodeItem
import com.metrolist.innertubex.pages.PlaylistItem
import com.metrolist.innertubex.pages.PodcastItem
import com.metrolist.innertubex.pages.SongItem
import com.metrolist.innertubex.pages.YTItem
import dev.musictv.playback.NowPlaying
import dev.musictv.playback.PlayerController

object Routes {
    const val HOME = "home"
    const val SEARCH = "search"
    const val LIBRARY = "library"
    const val SETTINGS = "settings"
    const val ACCOUNT = "account"
    const val LOGIN = "login"
    const val NOW_PLAYING = "now_playing"
    const val ALBUM = "album/{id}"
    const val ARTIST = "artist/{id}"
    const val PLAYLIST = "playlist/{id}"
    const val BROWSE = "browse/{id}?params={params}"

    /** Routes that are reachable from the drawer: Back there moves to the drawer / exits instead of popping. */
    val topLevel = setOf(HOME, SEARCH, LIBRARY, SETTINGS, ACCOUNT)

    fun album(id: String) = "album/${Uri.encode(id)}"
    fun artist(id: String) = "artist/${Uri.encode(id)}"
    fun playlist(id: String) = "playlist/${Uri.encode(id)}"
    fun browse(id: String, params: String? = null) =
        "browse/${Uri.encode(id)}" + (params?.let { "?params=${Uri.encode(it)}" } ?: "")

    /** Picks the right screen for a raw browse ID (e.g. from a "more" button). */
    fun forBrowseId(id: String, params: String? = null): String = when {
        id.startsWith("MPRE") -> album(id)
        id.startsWith("VL") || id.startsWith("PL") || id.startsWith("OLAK") || id.startsWith("RD") || id == "LM" -> playlist(id)
        // With params it is a sub page (e.g. an artist's discography), not the artist itself.
        params != null -> browse(id, params)
        id.startsWith("UC") || id.startsWith("FEmusic_library_privately_owned_artist") -> artist(id)
        else -> browse(id, params)
    }
}

/** What the context menu was opened for. */
data class MenuRequest(val item: YTItem)

fun EpisodeItem.asSong() = SongItem(id = id, title = title, thumbnail = thumbnail, artists = listOfNotNull(author), durationSeconds = durationSeconds)

fun NowPlaying.asSong() = SongItem(
    id = videoId,
    title = title,
    thumbnail = artworkUrl,
    artists = listOf(ArtistRef(artist, artistId)),
    album = null,
    durationSeconds = (durationMs / 1000).toInt().takeIf { it > 0 },
)

/** App-wide UI actions; provided via [LocalActions]. */
class UiActions(
    val nav: NavHostController,
    val player: PlayerController,
    private val menu: MutableState<MenuRequest?>,
) {
    fun navigate(route: String) {
        // Album/artist/playlist pages that are already on the back stack (artist → album → same artist …) are
        // returned to instead of stacked again: keeps the stack (and the view models it holds) bounded.
        val target = DetailRoute.parse(route)
        if (target != null) {
            val stack = nav.currentBackStack.value
            val existing = stack.lastOrNull { target.matches(it.destination.route, it.arguments?.getString("id")) }
            if (existing != null) {
                while (nav.currentBackStackEntry !== existing && nav.popBackStack()) Unit
                return
            }
        }
        nav.navigate(route) { launchSingleTop = true }
    }

    /** Leaving Now Playing for a detail page replaces it, so play → artist → play … doesn't pile up players. */
    private fun navigateFromPlayer(route: String) {
        if (nav.currentBackStackEntry?.destination?.route == Routes.NOW_PLAYING) nav.popBackStack()
        navigate(route)
    }

    fun openNowPlaying() = navigate(Routes.NOW_PLAYING)

    /** Plays [songs] from [index] and opens Now Playing. */
    fun play(songs: List<SongItem>, index: Int, radio: Boolean = false) {
        if (songs.isEmpty()) return
        player.playSongs(songs, index.coerceIn(0, songs.lastIndex), radio)
        openNowPlaying()
    }

    fun playPlaylist(playlistId: String, shuffle: Boolean = false) {
        player.playPlaylist(playlistId, shuffle)
        openNowPlaying()
    }

    fun radio(song: SongItem) {
        player.playRadio(song)
        openNowPlaying()
    }

    /**
     * Opens an item. Songs are played together with the other songs of [context] (e.g. the shelf or list
     * they were shown in), starting at the selected one.
     */
    fun open(item: YTItem, context: List<YTItem> = listOf(item), radio: Boolean = false) {
        when (item) {
            is SongItem, is EpisodeItem -> {
                val songs = context.mapNotNull { (it as? SongItem) ?: (it as? EpisodeItem)?.asSong() }
                val idx = songs.indexOfFirst { it.id == item.id }.coerceAtLeast(0)
                play(songs.ifEmpty { listOfNotNull(item as? SongItem ?: (item as EpisodeItem).asSong()) }, idx, radio)
            }
            is AlbumItem -> navigate(Routes.album(item.id))
            is ArtistItem -> navigate(Routes.artist(item.id))
            is PlaylistItem -> navigate(Routes.playlist(item.id))
            is PodcastItem -> navigate(Routes.browse(item.id))
            is BrowseLink -> navigate(Routes.forBrowseId(item.id, item.params))
        }
    }

    fun showMenu(item: YTItem) {
        if (item is BrowseLink) return
        menu.value = MenuRequest(item)
    }

    fun goArtist(id: String) = navigateFromPlayer(Routes.artist(id))
    fun goAlbum(id: String) = navigateFromPlayer(Routes.album(id))
}

/** A filled album/artist/playlist route, e.g. "artist/UC…" (id URL-encoded as built by [Routes]). */
internal data class DetailRoute(val pattern: String, val id: String) {
    fun matches(entryRoute: String?, entryId: String?): Boolean = entryRoute == pattern && entryId == id

    companion object {
        private val patterns = listOf(Routes.ALBUM, Routes.ARTIST, Routes.PLAYLIST)

        fun parse(route: String): DetailRoute? {
            val pattern = patterns.firstOrNull { route.startsWith(it.substringBefore('{')) } ?: return null
            val raw = route.removePrefix(pattern.substringBefore('{'))
            if (raw.isEmpty() || '/' in raw || '?' in raw) return null
            return DetailRoute(pattern, Uri.decode(raw))
        }
    }
}

val LocalActions = staticCompositionLocalOf<UiActions> { error("UiActions not provided") }
