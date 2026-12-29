package de.nova.player.tracking

import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import de.nova.player.data.Diagnose
import de.nova.player.data.LibraryChange
import de.nova.player.data.ProgressEntry
import de.nova.player.data.WriteSource
import de.nova.player.source.Sources
import java.net.URI
import java.util.UUID

data class PlaybackEvent(
    val titleKey: String,
    val kind: Kind,
    val title: String,
    val source: SourceId,
    val season: Int,
    val number: Int,
    val episodeKey: String,
    val signal: PlaybackSignal,
    val percent: Int,
    val at: Long
)

class TrackingRecorder(
    private val planForProfile: suspend (String) -> TrackingPlan,
    private val playbackProgressForProfile: suspend (String) -> Boolean,
    private val enqueue: suspend (String, TrackingPlan, TrackingIntent) -> Boolean,
    private val onQueued: (String) -> Unit = {},
    private val now: () -> Long = { System.currentTimeMillis() },
    private val newId: () -> String = { UUID.randomUUID().toString() }
) {
    suspend fun onLibraryChange(profile: String, change: LibraryChange) {
        if (change.source != WriteSource.MANUAL) return
        if (change.saved.isEmpty() && change.removed.isEmpty()) return
        val plan = planForProfile(profile)
        if (!plan.active) return

        var queued = false
        for (entry in change.saved) {
            if (!entry.finished) continue
            val intent = libraryIntent(entry, watch = true) ?: continue
            if (enqueue(profile, plan, intent)) queued = true
        }
        for (entry in change.removed) {
            if (!entry.finished) continue
            val intent = libraryIntent(entry, watch = false) ?: continue
            if (enqueue(profile, plan, intent)) queued = true
        }
        if (queued) onQueued(profile)
    }

    suspend fun onPlayback(profile: String, event: PlaybackEvent) {
        val plan = planForProfile(profile)
        if (!plan.active) return
        if (event.signal != PlaybackSignal.STOP && !playbackProgressForProfile(profile)) return
        val intent = TrackingIntent.Playback(
            titleKey = event.titleKey,
            kind = event.kind,
            title = event.title,
            source = event.source,
            season = event.season,
            number = event.number,
            episodeKey = event.episodeKey,
            eventId = newId(),
            at = event.at,
            signal = event.signal,
            percent = event.percent.coerceIn(0, 100)
        )
        if (enqueue(profile, plan, intent)) onQueued(profile)
    }

    private fun libraryIntent(
        entry: ProgressEntry,
        watch: Boolean
    ): TrackingIntent? {
        val source = runCatching { SourceId.valueOf(entry.source) }.getOrNull()
        val baseKey = source?.let {
            runCatching { Sources.byId(it).titleUrl(entry.url) }.getOrNull()
        }
        if (source == null || baseKey.isNullOrBlank()) {
            logSkippedUrl(entry.url)
            return null
        }
        val originalKind = runCatching { Kind.valueOf(entry.kind) }.getOrNull() ?: return null
        val embeddedFilm = originalKind != Kind.MOVIE && entry.season <= 0 && entry.number > 0
        val titleKey = TrackingKeys.titleKey(baseKey, originalKind, entry.season, entry.number)
        val kind = if (embeddedFilm) TrackingKeys.filmKind(originalKind) else originalKind
        val title = if (embeddedFilm) {
            entry.title.ifBlank { entry.showTitle }
        } else {
            entry.showTitle.ifBlank { entry.title }
        }
        return if (watch) {
            TrackingIntent.Watch(
                titleKey = titleKey,
                kind = kind,
                title = title,
                source = source,
                season = entry.season,
                number = entry.number,
                episodeKey = entry.key,
                eventId = newId(),
                at = now()
            )
        } else {
            TrackingIntent.Unwatch(
                titleKey = titleKey,
                kind = kind,
                title = title,
                source = source,
                season = entry.season,
                number = entry.number,
                episodeKey = entry.key,
                eventId = newId(),
                at = now()
            )
        }
    }

    private fun logSkippedUrl(url: String) {
        val host = runCatching { URI(url).host }.getOrNull()
        Diagnose.log("Tracking", "Titel-URL nicht erkannt: ${host ?: "unbekannt"}")
    }
}
