package dev.musictv.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.musictv.playback.PlayerController
import dev.musictv.playback.PlayerUiState
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/*
 * The player state ticks every 500 ms while playing (position). Screens that read the whole state would recompose
 * completely twice a second, which is noticeable on a Fire TV Stick. These helpers split the fast-changing position
 * from the rest, so only the progress bar / time text read it.
 */

/** Player state without the position (always 0): changes only on real state changes. */
@Composable
fun rememberPlayerStateWithoutPosition(player: PlayerController): State<PlayerUiState> {
    val flow = remember(player) { player.state.map { it.withoutPosition() }.distinctUntilChanged() }
    return flow.collectAsStateWithLifecycle(player.state.value.withoutPosition())
}

/** Only the playback position in ms. Read its value as late as possible (ideally in a draw or layout lambda). */
@Composable
fun rememberPlayerPosition(player: PlayerController): State<Long> {
    val flow = remember(player) { player.state.map { it.positionMs }.distinctUntilChanged() }
    return flow.collectAsStateWithLifecycle(player.state.value.positionMs)
}

/** The videoId of the current track only (for "now playing" markers in lists). */
@Composable
fun rememberCurrentVideoId(player: PlayerController): State<String?> {
    val flow = remember(player) { player.state.map { it.nowPlaying?.videoId }.distinctUntilChanged() }
    return flow.collectAsStateWithLifecycle(player.state.value.nowPlaying?.videoId)
}

internal fun PlayerUiState.withoutPosition(): PlayerUiState = if (positionMs == 0L) this else copy(positionMs = 0L)
