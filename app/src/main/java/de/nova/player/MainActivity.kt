package de.nova.player

import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import de.nova.player.ui.NovaRoot
import de.nova.player.ui.ProvideTvFlag
import de.nova.player.ui.theme.NovaTheme

class MainActivity : ComponentActivity() {

    // A held OK key must not press a button again and again. A quick double
    // press counts once. A long hold counts as no press.
    private var lastClickAt = 0L
    private var clickDownAt = 0L

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val key = event.keyCode
        val isClick = key == KeyEvent.KEYCODE_DPAD_CENTER ||
            key == KeyEvent.KEYCODE_ENTER ||
            key == KeyEvent.KEYCODE_NUMPAD_ENTER
        if (isClick) {
            val now = SystemClock.uptimeMillis()
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (event.repeatCount > 0) return true
                clickDownAt = now
            } else if (event.action == KeyEvent.ACTION_UP) {
                val held = now - clickDownAt
                if (held > LONG_PRESS_MS) return true
                if (now - lastClickAt < CLICK_DEBOUNCE_MS) return true
                lastClickAt = now
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, true)
        setContent {
            NovaTheme {
                ProvideTvFlag {
                    NovaRoot()
                }
            }
        }
    }

    companion object {
        private const val CLICK_DEBOUNCE_MS = 350L
        private const val LONG_PRESS_MS = 700L
    }
}
