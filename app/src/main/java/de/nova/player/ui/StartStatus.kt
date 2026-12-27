package de.nova.player.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.mapSaver
import androidx.compose.runtime.setValue

/** Start state of the home screen, so Nova notices an offline or slow start. */
internal class StartStatus {
    /** Time the home screen opened, 0 until then. */
    var openedAt by mutableStateOf(0L)

    /** True after the start page loaded once. */
    var loaded by mutableStateOf(false)

    /** True when the first start page load failed. */
    var failed by mutableStateOf(false)

    /** True after the user answered the offline dialog. */
    var dismissed by mutableStateOf(false)

    fun markOpened(now: Long = System.currentTimeMillis()) {
        if (openedAt == 0L) openedAt = now
    }

    fun markLoaded() {
        loaded = true
        failed = false
    }

    fun markFailed() {
        if (!loaded) failed = true
    }

    companion object {
        /** Keeps the start state across a rotation, so the dialog does not return. */
        val Saver: Saver<StartStatus, Any> = mapSaver(
            save = { status ->
                mapOf(
                    "openedAt" to status.openedAt,
                    "loaded" to status.loaded,
                    "failed" to status.failed,
                    "dismissed" to status.dismissed
                )
            },
            restore = { saved ->
                StartStatus().also { status ->
                    status.openedAt = (saved["openedAt"] as? Long) ?: 0L
                    status.loaded = (saved["loaded"] as? Boolean) ?: false
                    status.failed = (saved["failed"] as? Boolean) ?: false
                    status.dismissed = (saved["dismissed"] as? Boolean) ?: false
                }
            }
        )
    }
}
