package dev.musictv.data

import dev.musictv.auth.AuthState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class LikesTest {
    private val oauth = AuthState(refreshToken = "r")
    private val sent = mutableListOf<Pair<String, Boolean>>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private fun likes(auth: AuthState = oauth, fail: Boolean = false) = Likes(
        auth = { auth },
        send = { id, like, _ -> synchronized(sent) { sent += id to like }; if (fail) throw IOException("boom") },
        scope = scope,
    )

    private fun Likes.awaitResult(block: Likes.((Boolean) -> Unit) -> Unit): Boolean = runBlocking {
        val r = CompletableDeferred<Boolean>()
        block { r.complete(it) }
        withTimeout(5_000) { r.await() }
    }

    @Test
    fun optimisticToggleSendsLikeAndUnlike() {
        val l = likes()
        assertTrue(l.awaitResult { cb -> toggle("v", cb).also { assertTrue(isLiked("v")) } })
        assertTrue(l.isLiked("v"))
        assertTrue(l.awaitResult { cb -> toggle("v", cb) })
        assertFalse(l.isLiked("v"))
        assertEquals(listOf("v" to true, "v" to false), sent)
    }

    @Test
    fun failureRevertsToPreviousState() {
        val l = likes(fail = true)
        assertFalse(l.awaitResult { cb -> toggle("v", cb) })
        assertFalse(l.isLiked("v"))
    }

    @Test
    fun signedOutDoesNothing() {
        val l = likes(auth = AuthState())
        assertFalse(l.awaitResult { cb -> toggle("v", cb) })
        assertFalse(l.isLiked("v"))
        assertTrue(sent.isEmpty())
    }
}
