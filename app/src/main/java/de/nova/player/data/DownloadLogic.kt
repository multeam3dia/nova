package de.nova.player.data

import de.nova.player.core.Details
import de.nova.player.core.Episode
import de.nova.player.core.Errors
import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import de.nova.player.source.Sources
import java.text.Collator
import java.util.Locale

/** A download error with a text that is safe to show in the app. */
class OfflineException(message: String) : Exception(message)

/** Saved state of an unfinished destination file that can be continued. */
data class DownloadPartial(
    val uri: String? = null,
    val bytes: Long = 0L,
    val segmentsDone: Int = 0,
    val tag: String = ""
)

/** Public folder for offline files: Movies/Nova. */
const val OFFLINE_FOLDER = "Nova"

/** One saved episode or film in the public Movies/Nova folder. */
data class DownloadEntry(
    val key: String,
    val showTitle: String,
    val title: String,
    val kind: Kind,
    val source: SourceId,
    val poster: String? = null,
    val season: Int = 0,
    val number: Int = 0,
    val seasonLabel: String = "",
    val pageUrl: String,
    val localUri: String,
    /** Folder below Movies, e.g. "Nova/Serie/Staffel 1". */
    val relativePath: String,
    val fileName: String,
    val mimeType: String = "video/mp4",
    val sizeBytes: Long = 0L,
    val addedAt: Long = 0L
)

/** A file that is queued or downloading. */
data class DownloadRequest(
    val key: String,
    val showTitle: String,
    val title: String,
    val kind: Kind,
    val source: SourceId,
    val poster: String? = null,
    val season: Int = 0,
    val number: Int = 0,
    val seasonLabel: String = "",
    val pageUrl: String
)

data class DownloadTask(
    val request: DownloadRequest,
    val state: DownloadState,
    val sequence: Long = 0L,
    val partial: DownloadPartial = DownloadPartial()
)

sealed interface DownloadState {
    data object Queued : DownloadState
    data class Running(
        val percent: Int?,
        val loadedBytes: Long = 0L,
        val totalBytes: Long? = null,
        val approxTotal: Boolean = false
    ) : DownloadState
    data class Paused(
        val percent: Int? = null,
        val loadedBytes: Long = 0L,
        val totalBytes: Long? = null,
        val approxTotal: Boolean = false
    ) : DownloadState
    data class Failed(val message: String) : DownloadState
}

/** One progress update of a running download, including the byte counts. */
data class DownloadProgress(
    val percent: Int?,
    val loadedBytes: Long = 0L,
    val totalBytes: Long? = null,
    val approxTotal: Boolean = false
)

/** One task loaded from the saved download queue after an app restart. */
data class QueuedDownload(
    val request: DownloadRequest,
    val sequence: Long,
    val state: DownloadState,
    val partial: DownloadPartial = DownloadPartial()
)

/** The three download choices of one episode. */
enum class DownloadChoice {
    SINGLE,
    REST_OF_SEASON,
    WHOLE_SEASON
}

/** One row of the "Offline" list in "Meine Liste". */
sealed interface OfflineRow {
    val id: String

    data class TitleHeader(
        val showTitle: String,
        val kind: Kind,
        val count: Int,
        val sizeBytes: Long,
        val keys: List<String>,
        override val id: String
    ) : OfflineRow

    data class SeasonHeader(
        val showTitle: String,
        val season: Int,
        val label: String,
        override val id: String
    ) : OfflineRow

    data class Item(val entry: DownloadEntry) : OfflineRow {
        override val id: String = "item:${entry.key}"
    }
}

/** Pure helpers for offline downloads. Unit tests can check them without Android. */
object DownloadLogic {

    private val forbidden = Regex("""[\\/:*?"<>|\p{Cntrl}]""")
    private val spaces = Regex("""\s+""")

    fun sanitizePart(raw: String, fallback: String = "Titel"): String {
        val cleaned = raw.trim()
            .replace(forbidden, " ")
            .replace(spaces, " ")
            .trim()
            .trimEnd('.', ' ')
            .take(80)
            .trim()
            .trimEnd('.', ' ')
        return cleaned.ifEmpty { fallback }
    }

    /** Display line of an episode in the app, e.g. "S1 · E2 · Titel". */
    fun episodeLine(season: Int, number: Int, title: String): String {
        val parts = ArrayList<String>(3)
        if (season > 0) parts.add("S$season")
        if (number > 0) parts.add("E$number")
        parts.add(title)
        return parts.joinToString(" · ")
    }

    /** Folder below Movies, e.g. "Nova/Titel" or "Nova/Titel/Staffel 1". */
    fun folderPath(request: DownloadRequest): String {
        val title = sanitizePart(request.showTitle.ifBlank { request.title })
        val parts = ArrayList<String>(3)
        parts.add(OFFLINE_FOLDER)
        parts.add(title)
        if (request.kind != Kind.MOVIE) {
            parts.add(seasonFolder(request.season, request.seasonLabel))
        }
        return parts.joinToString("/")
    }

    fun seasonFolder(season: Int, seasonLabel: String): String {
        val label = seasonLabel.trim().ifEmpty {
            if (season > 0) "Staffel $season" else "Specials"
        }
        return sanitizePart(label, if (season > 0) "Staffel $season" else "Specials")
    }

    /** File name without extension, named like the app shows the title. */
    fun fileBase(request: DownloadRequest): String {
        if (request.kind == Kind.MOVIE) {
            return sanitizePart(request.title.ifBlank { request.showTitle })
        }
        return sanitizePart(episodeLine(request.season, request.number, request.title))
    }

    fun request(details: Details, episode: Episode, seasonLabel: String): DownloadRequest =
        DownloadRequest(
            key = episode.url,
            showTitle = details.title,
            title = episode.title,
            kind = details.kind,
            source = details.source,
            poster = details.poster,
            season = if (details.single) 0 else episode.season,
            number = episode.number,
            seasonLabel = if (details.single) "" else seasonLabel,
            pageUrl = episode.url
        )

    /** Episodes of the chosen option. [picked] is the episode the user tapped. */
    fun selectEpisodes(
        choice: DownloadChoice,
        episodes: List<Episode>,
        picked: Episode
    ): List<Episode> {
        if (episodes.isEmpty()) return emptyList()
        val index = episodes.indexOfFirst { it.url == picked.url }
            .let { if (it >= 0) it else episodes.indexOfFirst { it.number == picked.number } }
        return when (choice) {
            DownloadChoice.SINGLE -> listOf(if (index >= 0) episodes[index] else picked)
            DownloadChoice.REST_OF_SEASON ->
                if (index >= 0) episodes.drop(index) else listOf(picked)
            DownloadChoice.WHOLE_SEASON -> episodes
        }
    }

    /**
     * Cache pins for saved downloads: title URL to the season URLs whose
     * details and episode lists stay. A title without a download is not in
     * the result, so its cached pages can be removed.
     */
    fun pinnedTitles(
        entries: Collection<DownloadEntry>,
        savedDetails: (String) -> Details?
    ): Map<String, List<String>> {
        val result = LinkedHashMap<String, LinkedHashSet<String>>()
        for (entry in entries) {
            val titleUrl = runCatching { Sources.byId(entry.source).titleUrl(entry.pageUrl) }
                .getOrDefault(entry.pageUrl)
            val seasons = result.getOrPut(titleUrl) { LinkedHashSet() }
            val details = runCatching { savedDetails(titleUrl) }.getOrNull()
            details?.seasons?.forEach { seasons.add(it.url) }
            seasons.add(seasonUrlOf(entry, titleUrl, details))
        }
        return result.mapValues { it.value.toList() }
    }

    private fun seasonUrlOf(entry: DownloadEntry, titleUrl: String, details: Details?): String {
        details?.seasons?.firstOrNull { entry.pageUrl.startsWith(it.url) }?.let { return it.url }
        if (entry.kind == Kind.MOVIE || entry.pageUrl == titleUrl) return titleUrl
        if (entry.seasonLabel.isNotBlank()) {
            details?.seasons?.firstOrNull { it.label == entry.seasonLabel }?.let { return it.url }
        }
        if (entry.season > 0) {
            details?.seasons?.firstOrNull { it.number == entry.season }?.let { return it.url }
        }
        val marker = "/episode-"
        if (entry.pageUrl.contains(marker)) {
            val seasonUrl = entry.pageUrl.substringBeforeLast(marker)
            if (seasonUrl.isNotBlank()) return seasonUrl
        }
        return titleUrl
    }

    /** Requests for [episodes] of one season, skipping already saved files. */
    fun requests(
        details: Details,
        episodes: List<Episode>,
        seasonLabel: String,
        saved: Set<String>
    ): List<DownloadRequest> = episodes
        .filter { it.url !in saved }
        .distinctBy { it.url }
        .map { request(details, it, seasonLabel) }

    fun uniqueFileName(base: String, extension: String, exists: (String) -> Boolean): String {
        val ext = extension.trimStart('.')
        var candidate = "$base.$ext"
        var counter = 2
        while (exists(candidate)) {
            candidate = "$base (${counter}).$ext"
            counter++
        }
        return candidate
    }

    /** MIME type and file extension from the stream type. */
    fun extensionFor(url: String, hls: Boolean, fmp4: Boolean = false): Pair<String, String> {
        if (hls) {
            return if (fmp4) "mp4" to "video/mp4" else "ts" to "video/mp2t"
        }
        val ext = url.substringBefore('?').substringBefore('#')
            .substringAfterLast('.', "").lowercase(Locale.ROOT)
        return when (ext) {
            "mp4", "m4v" -> "mp4" to "video/mp4"
            "mkv" -> "mkv" to "video/x-matroska"
            "webm" -> "webm" to "video/webm"
            "ts" -> "ts" to "video/mp2t"
            "mov" -> "mov" to "video/quicktime"
            else -> "mp4" to "video/mp4"
        }
    }

    /** True when a local playback URL is a saved file instead of a network stream. */
    fun isLocalUri(url: String): Boolean =
        url.startsWith("content://") || url.startsWith("file://")

    /**
     * Rows of the Offline list: one header per title, then a season header for
     * series and anime, then the episodes by season and number.
     */
    fun offlineRows(entries: Collection<DownloadEntry>): List<OfflineRow> {
        if (entries.isEmpty()) return emptyList()
        val order = Collator.getInstance(Locale.GERMAN).apply { strength = Collator.SECONDARY }
        val groups = entries
            .groupBy { "${it.showTitle.trim().lowercase(Locale.ROOT)}|${it.kind.name}|${it.source.name}" }
            .entries
            .sortedWith(
                compareBy<Map.Entry<String, Collection<DownloadEntry>>, String>(order) {
                    it.value.first().showTitle
                }
            )
        val rows = ArrayList<OfflineRow>()
        for ((groupKey, group) in groups) {
            val first = group.first()
            val sorted = group.sortedWith(
                compareBy<DownloadEntry> { if (it.kind == Kind.MOVIE || it.season <= 0) Int.MAX_VALUE else it.season }
                    .thenBy { it.number }
                    .thenBy { it.title.lowercase(Locale.ROOT) }
            )
            rows.add(
                OfflineRow.TitleHeader(
                    showTitle = first.showTitle,
                    kind = first.kind,
                    count = group.size,
                    sizeBytes = group.sumOf { it.sizeBytes },
                    keys = group.map { it.key },
                    id = "title:$groupKey"
                )
            )
            if (first.kind != Kind.MOVIE) {
                var lastSeason: Int? = null
                for (entry in sorted) {
                    if (entry.season != lastSeason) {
                        lastSeason = entry.season
                        rows.add(
                            OfflineRow.SeasonHeader(
                                showTitle = entry.showTitle,
                                season = entry.season,
                                label = seasonFolder(entry.season, entry.seasonLabel),
                                id = "season:$groupKey:${entry.season}"
                            )
                        )
                    }
                    rows.add(OfflineRow.Item(entry))
                }
            } else {
                sorted.forEach { rows.add(OfflineRow.Item(it)) }
            }
        }
        return rows
    }

    /**
     * The next saved episode of the same title, for offline autoplay. Goes
     * through the seasons in order and never crosses to another title.
     */
    fun nextOffline(entries: Collection<DownloadEntry>, currentKey: String): DownloadEntry? {
        val current = entries.firstOrNull { it.key == currentKey } ?: return null
        if (current.kind == Kind.MOVIE) return null
        val same = entries
            .filter {
                it.kind == current.kind &&
                    it.source == current.source &&
                    it.showTitle.trim().equals(current.showTitle.trim(), ignoreCase = true)
            }
            .sortedWith(
                compareBy<DownloadEntry> { if (it.season <= 0) Int.MAX_VALUE else it.season }
                    .thenBy { it.number }
            )
        val index = same.indexOfFirst { it.key == currentKey }
        if (index < 0) return null
        return same.drop(index + 1).firstOrNull()
    }

    fun progressText(state: DownloadState): String = when (state) {
        DownloadState.Queued -> "Wartet"
        is DownloadState.Running ->
            state.percent?.let { "Wird geladen … $it %" } ?: "Wird geladen …"
        is DownloadState.Paused ->
            state.percent?.let { "Pausiert · $it %" } ?: "Pausiert"
        is DownloadState.Failed -> "Fehler: ${state.message}"
    }

    /** Loaded and total size for a running or paused download, when known. */
    fun sizeText(state: DownloadState): String? = when (state) {
        is DownloadState.Running ->
            sizeLine(state.loadedBytes, state.totalBytes, state.approxTotal)
        is DownloadState.Paused ->
            sizeLine(state.loadedBytes, state.totalBytes, state.approxTotal)
        else -> null
    }

    fun sizeLine(loadedBytes: Long, totalBytes: Long?, approxTotal: Boolean): String? {
        if (loadedBytes <= 0L && totalBytes == null) return null
        val loaded = StorageInfo.formatBytes(loadedBytes)
        if (totalBytes != null && totalBytes > 0L) {
            val total = StorageInfo.formatBytes(totalBytes)
            return if (approxTotal) "$loaded von ca. $total" else "$loaded von $total"
        }
        return if (loadedBytes > 0L) "$loaded geladen" else null
    }

    /** Estimated total HLS size from the average segment size so far. */
    fun hlsTotalBytes(
        loadedBytes: Long,
        stepsDone: Int,
        totalSteps: Int
    ): Pair<Long, Boolean>? {
        if (loadedBytes <= 0L || stepsDone <= 0 || totalSteps <= 0) return null
        if (stepsDone >= totalSteps) return loadedBytes to false
        return (loadedBytes * totalSteps / stepsDone) to true
    }

    private const val CHECKPOINT_SEGMENTS = 10
    private const val CHECKPOINT_BYTES = 1024L * 1024L
    private const val CHECKPOINT_MS = 2000L

    /**
     * True when enough progress came together since the last HLS checkpoint.
     * Fewer saves keep slow storage and the database busy less.
     */
    fun shouldSaveHlsCheckpoint(segmentsSince: Int, bytesSince: Long, elapsedMs: Long): Boolean =
        segmentsSince >= CHECKPOINT_SEGMENTS ||
            bytesSince >= CHECKPOINT_BYTES ||
            elapsedMs >= CHECKPOINT_MS

    /** Waiting and running tasks, without paused or failed ones. */
    fun activeTasks(tasks: List<DownloadTask>): List<DownloadTask> =
        tasks.filter {
            it.state is DownloadState.Queued || it.state is DownloadState.Running
        }

    fun hasActive(tasks: List<DownloadTask>): Boolean = activeTasks(tasks).isNotEmpty()

    /**
     * Tasks that were waiting or running before the app closed. Running tasks
     * start again, failed ones stay failed until the user removes or retries
     * them. Keys that are already active are not added twice.
     */
    fun restoredTasks(
        saved: List<QueuedDownload>,
        activeKeys: Set<String>
    ): List<DownloadTask> = saved
        .asSequence()
        .sortedBy { it.sequence }
        .filter { it.request.key !in activeKeys }
        .distinctBy { it.request.key }
        .map { item ->
            val state = when (val saved = item.state) {
                is DownloadState.Failed -> saved
                is DownloadState.Paused -> DownloadState.Paused(
                    percent = saved.percent,
                    loadedBytes = maxOf(saved.loadedBytes, item.partial.bytes),
                    totalBytes = saved.totalBytes,
                    approxTotal = saved.approxTotal
                )
                else -> DownloadState.Queued
            }
            DownloadTask(item.request, state, item.sequence, item.partial)
        }
        .toList()

    /** Identifies one HLS stream so an old partial file never mixes with a new stream. */
    fun hlsTag(finalUrl: String, totalSteps: Int, hasInit: Boolean, fmp4: Boolean): String {
        val base = finalUrl.substringBefore('?').substringBefore('#')
        return "$base|$totalSteps|$hasInit|$fmp4"
    }

    /** Identifies one progressive stream so a resume only appends to the same file. */
    fun progressiveTag(url: String, extension: String, mime: String): String {
        val base = url.substringBefore('?').substringBefore('#')
        return "$base|$extension|$mime"
    }

    /**
     * Plan for continuing an HLS file. When the file is longer than the saved
     * state (a crash after writing a segment but before saving it), the extra
     * bytes are cut off at [truncateTo] and the download continues from there.
     */
    data class HlsResume(val step: Int, val truncateTo: Long? = null)

    /** Returns null when the partial file cannot be continued safely. */
    fun hlsResume(
        partial: DownloadPartial,
        tag: String,
        totalSteps: Int,
        existingBytes: Long
    ): HlsResume? {
        if (partial.uri == null || partial.tag != tag) return null
        if (partial.segmentsDone == 0 && partial.bytes == 0L) {
            // The file was created but no segment was saved yet. Cut off any
            // bytes written after the last checkpoint and start at segment 0.
            return HlsResume(0, truncateTo = if (existingBytes > 0L) 0L else null)
        }
        if (partial.segmentsDone !in 1..totalSteps) return null
        if (partial.bytes <= 0L || existingBytes < partial.bytes) return null
        val truncateTo = if (existingBytes > partial.bytes) partial.bytes else null
        return HlsResume(partial.segmentsDone, truncateTo)
    }

    /** Byte offset for a progressive resume, or 0 to start again. */
    fun progressiveResumeBytes(
        partial: DownloadPartial,
        tag: String,
        existingBytes: Long
    ): Long {
        if (partial.uri == null || partial.tag != tag) return 0L
        if (partial.bytes <= 0L || existingBytes < partial.bytes) return 0L
        return existingBytes
    }

    /** Start byte of an HTTP Content-Range header like "bytes 100-199/200". */
    fun contentRangeStart(header: String?): Long? {
        val value = header?.trim() ?: return null
        val match = Regex("""bytes\s+(\d+)-\d+/(\d+|\*)""", RegexOption.IGNORE_CASE)
            .find(value) ?: return null
        return match.groupValues[1].toLongOrNull()
    }

    /** Default HLS AES-128 IV: the media sequence number as a big-endian 128-bit value. */
    fun sequenceIv(sequence: Long): ByteArray {
        val iv = ByteArray(16)
        var value = sequence
        for (index in 15 downTo 8) {
            iv[index] = (value and 0xFFL).toByte()
            value = value ushr 8
        }
        return iv
    }

    /** Decrypts one fully AES-128-CBC encrypted HLS segment. */
    fun decryptAes128(data: ByteArray, key: ByteArray, iv: ByteArray): ByteArray {
        val cipher = javax.crypto.Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            javax.crypto.Cipher.DECRYPT_MODE,
            javax.crypto.spec.SecretKeySpec(key, "AES"),
            javax.crypto.spec.IvParameterSpec(iv)
        )
        return cipher.doFinal(data)
    }

    fun errorMessage(t: Throwable): String =
        if (t is OfflineException) t.message ?: "Download fehlgeschlagen."
        else Errors.message(t)
}
