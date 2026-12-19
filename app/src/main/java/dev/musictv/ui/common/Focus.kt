package dev.musictv.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import kotlinx.coroutines.delay

/** requestFocus that never throws (node not attached yet etc.). Retries for a few frames. */
suspend fun FocusRequester.safeRequest(attempts: Int = 10): Boolean {
    repeat(attempts) {
        val ok = runCatching { requestFocus() }.getOrDefault(false)
        if (ok) return true
        delay(32)
    }
    return false
}

/**
 * Remembers which element of a screen had focus (by a string key) so that coming back
 * to the screen (e.g. after a detail page or Now Playing) focuses the same element again.
 * The first element registered with `isDefault = true` gets focus on first entry.
 */
@Stable
class ScreenFocus(saved: String?) {
    var lastKey by mutableStateOf(saved)
        internal set
    var hasFocus by mutableStateOf(false)
        internal set
    internal val requester = FocusRequester()
    internal var defaultKey: String? = null

    internal fun target(): String? = lastKey ?: defaultKey

    companion object {
        val saver = Saver<ScreenFocus, String>(save = { it.lastKey ?: "" }, restore = { ScreenFocus(it.ifEmpty { null }) })
    }
}

@Composable
fun rememberScreenFocus(): ScreenFocus = rememberSaveable(saver = ScreenFocus.saver) { ScreenFocus(null) }

/** Attach to every focusable element that should be restorable. */
fun Modifier.restorableFocus(sf: ScreenFocus, key: String, isDefault: Boolean = false): Modifier {
    if (isDefault && sf.defaultKey == null) sf.defaultKey = key
    val target = sf.target()
    return (if (key == target) this.focusRequester(sf.requester) else this)
        .onFocusChanged {
            if (it.isFocused) {
                sf.lastKey = key
                sf.hasFocus = true
            } else if (sf.lastKey == key) {
                // The last focused element lost focus (moved to the drawer, or it left the composition).
                sf.hasFocus = false
            }
        }
}

/** Requests the restorable focus once [ready] is true. Falls back to [fallback] if the saved element is gone. */
@Composable
fun InitialFocus(sf: ScreenFocus, ready: Boolean, fallback: FocusRequester? = null) {
    LaunchedEffect(ready) {
        if (!ready) return@LaunchedEffect
        delay(16)
        if (sf.hasFocus) return@LaunchedEffect
        val ok = sf.target() != null && sf.requester.safeRequest(8)
        if (!ok) {
            // Saved element not composed (anymore): forget it and try default, then the fallback.
            if (sf.lastKey != null && sf.defaultKey != null) {
                sf.lastKey = null
                delay(32)
                if (sf.requester.safeRequest(5)) return@LaunchedEffect
            }
            fallback?.safeRequest(5)
        }
    }
}
