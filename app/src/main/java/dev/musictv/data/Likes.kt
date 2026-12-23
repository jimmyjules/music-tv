package dev.musictv.data

import com.metrolist.innertubex.models.YouTubeClient
import dev.musictv.auth.AuthState
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Like / unlike of songs for signed-in users: OAuth logins through the TV API, cookie logins through InnerTube
 * (WEB_REMIX). The initial like state of a song is not known (it would cost an extra request per track), so songs
 * count as "not liked" until the user (un)likes them in this process.
 *
 * Optimistic: [liked] changes immediately; if the request fails the previous value is restored (unless the user
 * toggled again meanwhile). [onResult] reports success (true also when superseded by a later toggle).
 */
class Likes(
    private val auth: () -> AuthState,
    private val send: suspend (videoId: String, like: Boolean, oauth: Boolean) -> Unit,
    private val scope: CoroutineScope,
) {
    private val _liked = MutableStateFlow<Map<String, Boolean>>(emptyMap())

    /** Known like states (videoId → liked) of songs (un)liked in this process. */
    val liked: StateFlow<Map<String, Boolean>> = _liked.asStateFlow()

    /** Requests are sent one after another, so the last toggle is also the last request the server sees. */
    private val mutex = Mutex()

    val canLike: Boolean get() = auth().isLoggedIn

    fun isLiked(videoId: String): Boolean = _liked.value[videoId] == true

    fun toggle(videoId: String, onResult: (Boolean) -> Unit = {}) = setLiked(videoId, !isLiked(videoId), onResult)

    fun setLiked(videoId: String, like: Boolean, onResult: (Boolean) -> Unit = {}) {
        val a = auth()
        if (!a.isLoggedIn) return onResult(false)
        val before = isLiked(videoId)
        _liked.update { it + (videoId to like) }
        scope.launch {
            val ok = mutex.withLock {
                // Superseded by a later toggle: that one sends the final state.
                if (_liked.value[videoId] != like) return@withLock true
                try {
                    send(videoId, like, a.isOAuthLogin)
                    true
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    false
                }
            }
            if (!ok) _liked.update { m -> if (m[videoId] == like) m + (videoId to before) else m }
            onResult(ok)
        }
    }

    companion object {
        @Volatile private var instance: Likes? = null

        /** Process-wide instance (callbacks run on the main thread). */
        fun get(context: android.content.Context): Likes = instance ?: synchronized(this) {
            instance ?: run {
                val graph = dev.musictv.AppGraph.get(context)
                create(
                    repo = graph.youtube,
                    tvApi = { graph.tvApi },
                    auth = { graph.authStore.state.value },
                    scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
                )
            }.also { instance = it }
        }

        /** Real transport: TV API for OAuth logins, InnerTube like/removelike for cookie logins. */
        fun create(repo: YouTubeRepository, tvApi: () -> TvApiClient, auth: () -> AuthState, scope: CoroutineScope) = Likes(
            auth = auth,
            send = { id, like, oauth ->
                if (oauth) {
                    if (like) tvApi().like(id) else tvApi().removeLike(id)
                } else {
                    val r = repo.call {
                        if (like) likeVideo(YouTubeClient.WEB_REMIX, id) else unlikeVideo(YouTubeClient.WEB_REMIX, id)
                    }.getOrThrow()
                    if (!r.status.isSuccess()) throw java.io.IOException("like failed: HTTP ${r.status.value}")
                }
            },
            scope = scope,
        )
    }
}
