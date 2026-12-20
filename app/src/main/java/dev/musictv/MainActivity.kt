package dev.musictv

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import dev.musictv.data.HomeKeyBehavior
import kotlinx.coroutines.launch
import dev.musictv.ui.MusicTvRoot
import dev.musictv.ui.theme.MusicTvTheme

class MainActivity : ComponentActivity() {
    private var homeKeyBehavior = HomeKeyBehavior.CONTINUE

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            AppGraph.get(this@MainActivity).settings.settings.collect { homeKeyBehavior = it.homeKeyBehavior }
        }
        setContent {
            MusicTvTheme {
                MusicTvRoot()
                dev.musictv.update.UpdateOnStartupDialog()
            }
        }
    }

    /**
     * Called when the user leaves the app on purpose (Home button, opening another app) –
     * not for the screensaver, so music keeps playing there.
     */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val player = AppGraph.get(this).player
        when (homeKeyBehavior) {
            HomeKeyBehavior.CONTINUE -> Unit
            HomeKeyBehavior.PAUSE -> player.pause()
            HomeKeyBehavior.STOP -> player.stop()
        }
    }

    /** Hardware media keys work on every screen. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val player = AppGraph.get(this).player
        val handled = when (event.keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> { if (event.isDown()) player.togglePlayPause(); true }
            KeyEvent.KEYCODE_MEDIA_PLAY -> { if (event.isDown()) player.play(); true }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> { if (event.isDown()) player.pause(); true }
            KeyEvent.KEYCODE_MEDIA_NEXT -> { if (event.isDown()) player.next(); true }
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { if (event.isDown()) player.previous(); true }
            // Fast forward / rewind repeat while held, so seek on every repeat.
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { if (event.action == KeyEvent.ACTION_DOWN) player.seekBy(10_000); true }
            KeyEvent.KEYCODE_MEDIA_REWIND -> { if (event.action == KeyEvent.ACTION_DOWN) player.seekBy(-10_000); true }
            KeyEvent.KEYCODE_MEDIA_STOP -> { if (event.isDown()) player.stop(); true }
            else -> false
        }
        return handled || super.dispatchKeyEvent(event)
    }

    private fun KeyEvent.isDown() = action == KeyEvent.ACTION_DOWN && repeatCount == 0
}
