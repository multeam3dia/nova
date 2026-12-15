package de.nova.player.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Serializable
data class LibraryBackup(
    val format: Int,
    val exportedAt: Long = 0,
    val progress: List<ProgressEntry> = emptyList(),
    val watchlist: List<WatchEntry> = emptyList()
)

/** Reads and writes the backup file with watchlist and progress. */
object BackupLogic {

    const val FORMAT = 1
    const val MIME = "application/json"

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(
        progress: Collection<ProgressEntry>,
        watchlist: Collection<WatchEntry>,
        now: Long
    ): String = json.encodeToString(
        LibraryBackup.serializer(),
        LibraryBackup(
            format = FORMAT,
            exportedAt = now,
            progress = progress.sortedBy { it.key },
            watchlist = watchlist.sortedBy { it.url }
        )
    )

    /**
     * Reads a backup file. Entries without a link or title are dropped. The old
     * library.json format is accepted too, so an old file still works.
     */
    fun parse(text: String): LibraryBackup? {
        val backup = runCatching {
            json.decodeFromString(LibraryBackup.serializer(), text)
        }.getOrNull()
        if (backup != null) {
            if (backup.format != FORMAT) return null
            return backup.copy(
                progress = backup.progress.filter { it.key.isNotBlank() && it.url.isNotBlank() },
                watchlist = backup.watchlist.filter { it.url.isNotBlank() && it.title.isNotBlank() }
            )
        }
        val legacy = LegacyLibrary.parse(text) ?: return null
        val progress = legacy.progress.values.filter { it.key.isNotBlank() && it.url.isNotBlank() }
        val watchlist = legacy.watchlist.values.filter { it.url.isNotBlank() && it.title.isNotBlank() }
        // The old format has no version field. An empty object is not a backup.
        if (progress.isEmpty() && watchlist.isEmpty()) return null
        return LibraryBackup(
            format = FORMAT,
            exportedAt = 0,
            progress = progress,
            watchlist = watchlist
        )
    }

    /** A file name the user can find again, e.g. nova-sicherung-2026-12-15.json. */
    fun fileName(now: Long): String {
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date(now))
        return "nova-sicherung-$day.json"
    }
}
