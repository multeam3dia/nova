package de.nova.player.player

import androidx.media3.common.PlaybackException
import androidx.media3.common.Player

internal fun playbackStateLabel(state: Int): String = when (state) {
    Player.STATE_IDLE -> "IDLE"
    Player.STATE_BUFFERING -> "BUFFERING"
    Player.STATE_READY -> "READY"
    Player.STATE_ENDED -> "ENDED"
    else -> "unbekannt ($state)"
}

internal fun pauseReasonLabel(reason: Int): String = when (reason) {
    Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST -> "Benutzer"
    Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS -> "Audio-Fokus verloren"
    Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY -> "Audio-Ausgang getrennt"
    Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE -> "Fernbedienung"
    Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM -> "Ende der Wiedergabe"
    Player.PLAY_WHEN_READY_CHANGE_REASON_SUPPRESSED_TOO_LONG ->
        "Wiedergabe zu lange unterdrückt"
    else -> "unbekannt ($reason)"
}

@Suppress("DEPRECATION")
internal fun suppressionReasonLabel(reason: Int): String = when (reason) {
    Player.PLAYBACK_SUPPRESSION_REASON_NONE -> "keine Unterdrückung"
    Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS ->
        "Audio-Fokus vorübergehend verloren"
    Player.PLAYBACK_SUPPRESSION_REASON_UNSUITABLE_AUDIO_ROUTE ->
        "Audio-Ausgang ungeeignet"
    Player.PLAYBACK_SUPPRESSION_REASON_UNSUITABLE_AUDIO_OUTPUT ->
        "Audio-Ausgabe ungeeignet"
    else -> "unbekannt ($reason)"
}

internal fun playbackErrorReason(error: PlaybackException): String = when (error.errorCode) {
    PlaybackException.ERROR_CODE_IO_UNSPECIFIED -> "Netzwerk- oder Quellenfehler"
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ->
        "Netzwerkverbindung fehlgeschlagen"
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
        "Zeitüberschreitung der Netzwerkverbindung"
    PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> "Ungültiger HTTP-Status"
    PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> "Datei nicht gefunden"
    PlaybackException.ERROR_CODE_IO_NO_PERMISSION -> "Keine Berechtigung für die Quelle"
    PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE ->
        "Leseposition außerhalb des Bereichs"
    PlaybackException.ERROR_CODE_TIMEOUT -> "Zeitüberschreitung"
    PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED ->
        "Wiedergabeliste fehlerhaft"
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED -> "Container fehlerhaft"
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ->
        "Container nicht unterstützt"
    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED -> "Decoder konnte nicht starten"
    PlaybackException.ERROR_CODE_DECODING_FAILED -> "Dekodierung fehlgeschlagen"
    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ->
        "Format nicht unterstützt"
    else -> {
        val raw = error.errorCodeName.lowercase()
        val clean = raw.removePrefix("error_code_")
            .replace('_', ' ')
            .replace("code", "art")
        "Fehlerart $clean"
    }
}

internal fun playbackCauseChain(error: Throwable, limit: Int = 4): String {
    val parts = mutableListOf<String>()
    var cause = error.cause
    while (cause != null && parts.size < limit) {
        val message = cause.message.orEmpty()
        parts += if (message.isBlank()) {
            cause.javaClass.simpleName
        } else {
            "${cause.javaClass.simpleName}: $message"
        }
        cause = cause.cause
    }
    return if (parts.isEmpty()) "keine" else parts.joinToString(" -> ")
}

internal fun playbackPauseLine(
    reason: Int,
    positionMs: Long,
    durationMs: Long,
    state: Int
): String = "Wiedergabe pausiert: Grund=${pauseReasonLabel(reason)}, " +
    "Position=${positionMs.coerceAtLeast(0L)} ms, Dauer=${durationMs.coerceAtLeast(0L)} ms, " +
    "Zustand=${playbackStateLabel(state)}"

internal fun playbackResumeLine(
    reason: Int,
    positionMs: Long,
    durationMs: Long,
    state: Int
): String = "Wiedergabe fortgesetzt: Grund=${pauseReasonLabel(reason)}, " +
    "Position=${positionMs.coerceAtLeast(0L)} ms, Dauer=${durationMs.coerceAtLeast(0L)} ms, " +
    "Zustand=${playbackStateLabel(state)}"

internal fun playbackHeldLine(
    reason: Int,
    positionMs: Long,
    durationMs: Long,
    state: Int
): String = "Wiedergabe angehalten: " +
    "Grund=${suppressionReasonLabel(reason)}, " +
    "Position=${positionMs.coerceAtLeast(0L)} ms, Dauer=${durationMs.coerceAtLeast(0L)} ms, " +
    "Zustand=${playbackStateLabel(state)}"

internal fun playbackBufferStartLine(
    positionMs: Long,
    durationMs: Long,
    playWhenReady: Boolean,
    state: Int
): String = "Puffer start: Grund=Warten auf Daten, " +
    "Position=${positionMs.coerceAtLeast(0L)} ms, Dauer=${durationMs.coerceAtLeast(0L)} ms, " +
    "playWhenReady=$playWhenReady, Zustand=${playbackStateLabel(state)}"

internal fun playbackBufferEndLine(
    positionMs: Long,
    durationMs: Long,
    playWhenReady: Boolean,
    state: Int,
    bufferedMs: Long
): String = "Puffer Ende: Grund=${playbackStateLabel(state)}, " +
    "Pufferzeit=${bufferedMs.coerceAtLeast(0L)} ms, " +
    "Position=${positionMs.coerceAtLeast(0L)} ms, Dauer=${durationMs.coerceAtLeast(0L)} ms, " +
    "playWhenReady=$playWhenReady"

internal fun playbackErrorLine(
    error: PlaybackException,
    positionMs: Long,
    durationMs: Long,
    state: Int,
    playWhenReady: Boolean,
    bufferedMs: Long?
): String {
    val buffer = if (bufferedMs != null) "ja (seit ${bufferedMs.coerceAtLeast(0L)} ms)" else "nein"
    return "Wiedergabefehler: Grund=${playbackErrorReason(error)} " +
        "(Kennung ${error.errorCode}), " +
        "Meldung=${error.javaClass.simpleName}: ${error.message.orEmpty()}, " +
        "Ursache=${playbackCauseChain(error)}, " +
        "Position=${positionMs.coerceAtLeast(0L)} ms, Dauer=${durationMs.coerceAtLeast(0L)} ms, " +
        "Zustand=${playbackStateLabel(state)}, playWhenReady=$playWhenReady, Puffer=$buffer"
}
