package de.nova.player

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import de.nova.player.ui.NovaRoot
import de.nova.player.ui.ProvideTvFlag
import de.nova.player.ui.theme.NovaTheme

class MainActivity : ComponentActivity() {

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
}
