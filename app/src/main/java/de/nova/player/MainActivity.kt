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
    private var swallowClickUp = false

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val key = event.keyCode
        val isClick = key == KeyEvent.KEYCODE_DPAD_CENTER ||
            key == KeyEvent.KEYCODE_ENTER ||
            key == KeyEvent.KEYCODE_NUMPAD_ENTER
        if (isClick) {
            val now = SystemClock.uptimeMillis()
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (event.repeatCount > 0) return true
                // A second press right after the first counts once. Its DOWN is
                // dropped too, so the app never sees a press without release.
                if (lastClickAt > 0L && now - lastClickAt < CLICK_DEBOUNCE_MS) {
                    swallowClickUp = true
                    return true
                }
                swallowClickUp = false
                clickDownAt = now
            } else if (event.action == KeyEvent.ACTION_UP) {
                if (swallowClickUp) {
                    swallowClickUp = false
                    return true
                }
                val held = now - clickDownAt
                if (held > LONG_PRESS_MS) {
                    // The view already got the DOWN. A swallowed UP could leave
                    // the button pressed. Compose ignores FLAG_CANCELED, so the
                    // UP goes out with a non-click key and releases the state
                    // without a click.
                    val up = KeyEvent(
                        event.downTime,
                        event.eventTime,
                        KeyEvent.ACTION_UP,
                        KeyEvent.KEYCODE_UNKNOWN,
                        0
                    )
                    return super.dispatchKeyEvent(up)
                }
                lastClickAt = now
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onStart() {
        super.onStart()
        (application as NovaApp).downloads.ensureService()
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
