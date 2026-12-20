package dev.musictv.data

import com.metrolist.innertubex.pages.AlbumItem
import com.metrolist.innertubex.pages.ArtistItem
import com.metrolist.innertubex.pages.ArtistRef
import com.metrolist.innertubex.pages.PlaylistItem
import com.metrolist.innertubex.pages.Section
import com.metrolist.innertubex.pages.SongItem
import com.metrolist.innertubex.pages.YTItem
import dev.musictv.auth.oauth.TvAccount
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/** Header of a playlist page (left column of the TV playlist screen). */
data class TvPlaylistHeader(
    val title: String?,
    val thumbnail: String?,
    /** Byline texts, e.g. "Auto playlist", "Name", "26 songs". */
    val bylines: List<String>,
)

/** A parsed TV (TVHTML5) browse or continuation response. */
data class TvPage(
    val title: String?,
    val sections: List<Section>,
    /** Token for the next page ([TvApiClient.continuation]); null at the end. */
    val continuation: String?,
    /** Message shown instead of content, e.g. "History is paused" or "Albums you add appear here". */
    val message: String?,
    val header: TvPlaylistHeader? = null,
) {
    val items: List<YTItem> get() = sections.flatMap { it.items }
}

/**
 * Turns TVHTML5 InnerTube responses (tvBrowseRenderer, tileRenderer, ...) into InnerTubeX models.
 * Pure functions on JSON so they can be tested offline with captured fixtures.
 */
object TvParser {
    fun parseBrowse(root: JsonObject): TvPage {
        val collector = Collector()
        root.obj("contents")?.let { collector.walk(it, inHorizontalList = false) }
        root.obj("continuationContents")?.let { collector.walk(it, inHorizontalList = false) }
        return collector.page()
    }

    fun parseAccount(root: JsonObject): TvAccount? {
        val items = root.arr("contents")
            ?.mapNotNull { it.obj("accountSectionListRenderer") }
            ?.flatMap { it.arr("contents").orEmpty() }
            ?.mapNotNull { it.obj("accountItemSectionRenderer") }
            ?.flatMap { it.arr("contents").orEmpty() }
            ?.mapNotNull { it.obj("accountItem") }
            .orEmpty()
        val acc = items.firstOrNull { it.prim("isSelected")?.booleanOrNull == true } ?: items.firstOrNull() ?: return null
        return TvAccount(
            name = text(acc["accountName"]),
            email = text(acc["accountByline"])?.takeIf { '@' in it && !it.startsWith("@") },
            handle = text(acc["channelHandle"]),
            photo = bestThumbnail(acc.obj("accountPhoto")),
        )
    }

    private class Collector {
        var title: String? = null
        var message: String? = null
        var continuation: String? = null
        var header: TvPlaylistHeader? = null
        val sections = mutableListOf<Section>()
        private var currentTitle: String? = null
        private var current = mutableListOf<YTItem>()

        fun page(): TvPage {
            flush()
            return TvPage(title, sections.toList(), continuation, message, header)
        }

        private fun flush() {
            if (current.isNotEmpty()) sections += Section(currentTitle, current.toList())
            current = mutableListOf()
        }

        fun walk(e: JsonElement, inHorizontalList: Boolean) {
            when (e) {
                is JsonArray -> e.forEach { walk(it, inHorizontalList) }
                is JsonObject -> walkObject(e, inHorizontalList)
                else -> {}
            }
        }

        private fun walkObject(o: JsonObject, inHorizontalList: Boolean) {
            for ((key, value) in o) {
                when (key) {
                    in SKIP_KEYS -> {}
                    "tileRenderer" -> (value as? JsonObject)?.let { tile(it) }?.let { current += it }
                    "shelfRenderer" -> {
                        val shelf = value as? JsonObject ?: continue
                        flush()
                        currentTitle = text(shelf["title"]) ?: shelf.obj("headerRenderer")?.let { h ->
                            text(h.obj("shelfHeaderRenderer")?.get("title"))
                        }
                        walk(shelf, inHorizontalList)
                        flush()
                        currentTitle = null
                    }
                    "horizontalListRenderer" -> walk(value, inHorizontalList = true)
                    "tvSecondaryNavSectionRenderer" -> {
                        // Library chips: only the selected tab carries content; the others only reload tokens.
                        val tabs = (value as? JsonObject)?.arr("tabs").orEmpty().mapNotNull { it.obj("tabRenderer") }
                        val selected = tabs.firstOrNull { it.prim("selected")?.booleanOrNull == true } ?: tabs.firstOrNull()
                        selected?.let { t ->
                            if (title == null) title = text(t["title"])
                            t["content"]?.let { walk(it, inHorizontalList) }
                        }
                    }
                    "entityMetadataRenderer" -> (value as? JsonObject)?.let { m ->
                        if (header == null) {
                            header = TvPlaylistHeader(
                                title = text(m["title"]),
                                thumbnail = bestThumbnail(m.obj("thumbnail")),
                                bylines = m.arr("bylines").orEmpty().flatMap { b -> lineTexts(b.obj("lineRenderer")) },
                            )
                            if (title == null) title = header?.title
                        }
                    }
                    "genericPromoRenderer" -> (value as? JsonObject)?.let { p ->
                        if (message == null) message = text(p["bodyText"]) ?: text(p["title"])
                    }
                    "tvSurfaceHeaderRenderer" -> (value as? JsonObject)?.let { h ->
                        if (title == null) title = text(h["title"])
                    }
                    "nextContinuationData" -> if (!inHorizontalList && continuation == null) {
                        continuation = (value as? JsonObject)?.prim("continuation")?.contentOrNull
                    }
                    else -> walk(value, inHorizontalList)
                }
            }
        }
    }

    /** One tile -> song, playlist, album or artist; null for navigation tiles (e.g. "History" in the library). */
    fun tile(t: JsonObject): YTItem? {
        val meta = t.obj("metadata")?.obj("tileMetadataRenderer")
        val title = text(meta?.get("title")) ?: return null
        val lines = meta?.arr("lines").orEmpty().map { lineTexts(it.obj("lineRenderer")) }
        val header = t.obj("header")?.obj("tileHeaderRenderer")
        val thumb = bestThumbnail(header?.obj("thumbnail"))
        val cmd = t.obj("onSelectCommand")
        val contentType = t.prim("contentType")?.contentOrNull

        val watch = cmd?.obj("watchEndpoint")
        if (watch != null && (contentType == null || contentType == "TILE_CONTENT_TYPE_VIDEO")) {
            val videoId = watch.prim("videoId")?.contentOrNull ?: t.prim("contentId")?.contentOrNull ?: return null
            val artist = lines.firstOrNull()?.firstOrNull()
            val duration = header?.arr("thumbnailOverlays").orEmpty()
                .firstNotNullOfOrNull { text(it.obj("thumbnailOverlayTimeStatusRenderer")?.get("text")) }
            return SongItem(
                id = videoId,
                title = title,
                thumbnail = thumb,
                artists = listOfNotNull(artist?.let { ArtistRef(it, null) }),
                durationSeconds = duration?.let(::parseDuration),
                musicVideoType = watch.obj("watchEndpointMusicSupportedConfigs")
                    ?.obj("watchEndpointMusicConfig")?.prim("musicVideoType")?.contentOrNull,
            )
        }
        val subtitle = lines.flatten().joinToString(" • ").ifBlank { null }
        val browseId = cmd?.obj("browseEndpoint")?.prim("browseId")?.contentOrNull
        val watchPlaylist = cmd?.obj("watchPlaylistEndpoint")?.prim("playlistId")?.contentOrNull
            ?: watch?.prim("playlistId")?.contentOrNull?.takeIf { contentType == "TILE_CONTENT_TYPE_PLAYLIST" }
        return when {
            browseId != null && browseId.startsWith("VL") ->
                PlaylistItem(id = browseId, title = title, thumbnail = thumb, subtitle = subtitle)
            browseId != null && browseId.startsWith("MPRE") ->
                AlbumItem(id = browseId, title = title, thumbnail = thumb,
                    artists = listOfNotNull(lines.firstOrNull()?.firstOrNull()?.let { ArtistRef(it, null) }))
            browseId != null && browseId.startsWith("UC") ->
                ArtistItem(id = browseId, title = title, thumbnail = thumb, subtitle = subtitle)
            watchPlaylist != null ->
                PlaylistItem(id = "VL$watchPlaylist", title = title, thumbnail = thumb, subtitle = subtitle)
            else -> null
        }
    }

    /** "3:15" / "1:02:03" -> seconds. */
    fun parseDuration(s: String): Int? {
        val parts = s.trim().split(':')
        if (parts.size !in 2..3) return null
        var total = 0
        for (p in parts) total = total * 60 + (p.trim().toIntOrNull() ?: return null)
        return total
    }

    /** Texts of a lineRenderer's items without the spacer items ("  ", "•"). */
    private fun lineTexts(line: JsonObject?): List<String> =
        line?.arr("items").orEmpty().mapNotNull { text(it.obj("lineItemRenderer")?.get("text")) }
            .map { it.replace('\u00a0', ' ').trim() }
            .filter { it.isNotEmpty() && it != "•" && it != "·" }

    /** simpleText or joined runs. */
    fun text(e: JsonElement?): String? {
        val o = e as? JsonObject ?: return (e as? JsonPrimitive)?.contentOrNull
        o.prim("simpleText")?.contentOrNull?.let { return it.trim().ifEmpty { null } }
        val runs = o.arr("runs") ?: return null
        return runs.joinToString("") { it.obj()?.prim("text")?.contentOrNull.orEmpty() }.trim().ifEmpty { null }
    }

    private fun bestThumbnail(o: JsonObject?): String? {
        val thumbs = o?.arr("thumbnails").orEmpty().mapNotNull { it.obj() }
        val best = thumbs.maxByOrNull { (it.prim("width")?.intOrNull ?: 0) * (it.prim("height")?.intOrNull ?: 0) } ?: return null
        val url = best.prim("url")?.contentOrNull ?: return null
        return if (url.startsWith("//")) "https:$url" else url
    }

    /** Subtrees that never contain list content (menus, tracking, focus/long-press commands, entity updates). */
    private val SKIP_KEYS = setOf(
        "responseContext", "frameworkUpdates", "trackingParams", "clickTrackingParams", "loggingDirectives",
        "onFocusCommand", "onLongPressCommand", "menu", "accessibility", "reloadContinuationData",
    )

    private fun JsonElement.obj(): JsonObject? = this as? JsonObject
    private fun JsonElement.obj(key: String): JsonObject? = (this as? JsonObject)?.get(key) as? JsonObject
    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
    private fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray
    private fun JsonObject.prim(key: String): JsonPrimitive? = this[key] as? JsonPrimitive
}
