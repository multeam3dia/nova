package de.nova.player.ui

import android.app.Activity
import android.app.AppOpsManager
import android.app.PictureInPictureParams
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.util.Rational
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import de.nova.player.data.isTelevision
import de.nova.player.player.PictureInPicture

/** Shares the running player with MainActivity for picture-in-picture. */
object PipSession {
    /** True when leaving the app should open the small window. */
    @Volatile
    var enterOnLeave: Boolean = false

    /** Aspect ratio of the current video for the small window. */
    @Volatile
    var aspectRatio: Float = PictureInPicture.DEFAULT_ASPECT_RATIO

    /** True while the activity runs in the small window. */
    var inPip by mutableStateOf(false)

    /** Called when the player screen closes. */
    fun clearPlayer() {
        enterOnLeave = false
        aspectRatio = PictureInPicture.DEFAULT_ASPECT_RATIO
    }
}

/**
 * True when this phone can show PiP and the user allows it for the app.
 * A TV never gets PiP, so the app works there without it.
 */
fun Context.pictureInPictureAvailable(isTv: Boolean): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
    val hasFeature = packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
    if (!PictureInPicture.supported(Build.VERSION.SDK_INT, hasFeature, isTv || isTelevision())) {
        return false
    }
    val ops = getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
    @Suppress("DEPRECATION")
    val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        ops.unsafeCheckOpNoThrow(
            AppOpsManager.OPSTR_PICTURE_IN_PICTURE,
            Process.myUid(),
            packageName
        )
    } else {
        ops.checkOpNoThrow(
            AppOpsManager.OPSTR_PICTURE_IN_PICTURE,
            Process.myUid(),
            packageName
        )
    }
    return mode == AppOpsManager.MODE_ALLOWED
}

/** Parameters for the small window in the aspect ratio range Android accepts. */
@androidx.annotation.RequiresApi(Build.VERSION_CODES.O)
fun pictureInPictureParams(aspectRatio: Float, autoEnter: Boolean): PictureInPictureParams {
    val denominator = 100_000
    val builder = PictureInPictureParams.Builder()
        .setAspectRatio(
            Rational(PictureInPicture.aspectNumerator(aspectRatio, denominator), denominator)
        )
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        builder.setAutoEnterEnabled(autoEnter)
    }
    return builder.build()
}

/** Updates the window size and, on Android 12+, the automatic start. */
fun Activity.updatePictureInPictureParams(aspectRatio: Float, autoEnter: Boolean) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    runCatching { setPictureInPictureParams(pictureInPictureParams(aspectRatio, autoEnter)) }
}

/**
 * Enters PiP when the user leaves the app. Android 8 to 11 need this call
 * from onUserLeaveHint; Android 12+ enters on its own.
 */
fun Activity.enterPictureInPictureIfAllowed(): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
    if (PipSession.inPip || !PipSession.enterOnLeave) return false
    return runCatching {
        enterPictureInPictureMode(
            pictureInPictureParams(PipSession.aspectRatio, autoEnter = false)
        )
    }.getOrDefault(false)
}
