package dev.musictv.ui.search

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.models.YouTubeClient
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

private val Context.searchDataStore by preferencesDataStore(name = "search_history")
private val KEY = stringPreferencesKey("recent")
private const val MAX = 20

/** Locally stored recent searches (newest first). */
class SearchHistory(private val context: Context) {
    val recent: Flow<List<String>> = context.searchDataStore.data.map { p ->
        p[KEY]?.split('\n')?.filter { it.isNotBlank() }.orEmpty()
    }

    suspend fun add(query: String) {
        val q = query.trim().replace('\n', ' ')
        if (q.isEmpty()) return
        context.searchDataStore.edit { p ->
            val cur = p[KEY]?.split('\n')?.filter { it.isNotBlank() }.orEmpty()
            p[KEY] = (listOf(q) + cur.filterNot { it.equals(q, ignoreCase = true) }).take(MAX).joinToString("\n")
        }
    }

    suspend fun clear() = context.searchDataStore.edit { it.remove(KEY) }
}

private val json = Json { ignoreUnknownKeys = true }

/**
 * Query suggestions from YouTube Music (parsing adapted from Metrolist, GPL-3.0).
 * Returns an empty list on any failure.
 */
suspend fun InnerTube.querySuggestions(input: String): List<String> {
    val body = getSearchSuggestions(YouTubeClient.WEB_REMIX, input).bodyAsText()
    val root = json.parseToJsonElement(body).jsonObject
    val contents = root["contents"]?.jsonArray ?: return emptyList()
    return contents.getOrNull(0)?.jsonObject
        ?.get("searchSuggestionsSectionRenderer")?.jsonObject
        ?.get("contents")?.jsonArray
        ?.mapNotNull { c ->
            (c.jsonObject["searchSuggestionRenderer"] as? JsonObject)
                ?.get("suggestion")?.jsonObject
                ?.get("runs")?.jsonArray
                ?.joinToString("") { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull.orEmpty() }
                ?.takeIf { it.isNotBlank() }
        }
        .orEmpty()
        .take(8)
}
