package de.nova.player.metadata

import de.nova.player.data.TitleDiagnose
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

class MetadataStore(
    private val read: () -> String?,
    private val write: (String) -> Unit,
    private val trace: (String) -> Unit = {},
    private val saveDelayMs: Long = DEFAULT_SAVE_DELAY_MS
) {
    @Serializable
    private data class StoreFile(
        val records: List<TitleMetadata> = emptyList(),
        val reports: List<MetadataReport> = emptyList(),
        val ratings: List<TitleRatings> = emptyList()
    )

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val pretty = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }

    private var loaded = false
    private val records = LinkedHashMap<String, TitleMetadata>()
    private val reportMap = LinkedHashMap<String, MetadataReport>()
    private val ratingMap = LinkedHashMap<String, TitleRatings>()
    private var dirty = false
    private var savePending = false

    private fun load() {
        if (loaded) return
        loaded = true
        val raw = read() ?: return
        val file = runCatching { json.decodeFromString<StoreFile>(raw) }.getOrNull() ?: return
        for (r in file.records) records[r.key] = r
        for (r in file.reports) reportMap[r.record.key] = r
        for (r in file.ratings) ratingMap[r.key] = r
        trace("Speicher: ${records.size} Datensätze geladen (Grenze $MAX_RECORDS)")
    }

    /** Writes the current state now. Caller holds the lock. */
    private fun saveNow() {
        write(
            json.encodeToString(
                StoreFile(
                    records.values.toList(),
                    reportMap.values.toList(),
                    ratingMap.values.toList()
                )
            )
        )
        dirty = false
    }

    /**
     * Marks the state for a save soon. Rating changes in the wait window
     * share one full write. Caller holds the lock.
     */
    private fun saveSoon() {
        dirty = true
        if (saveDelayMs <= 0L) {
            saveNow()
            return
        }
        if (savePending) return
        savePending = true
        SAVE_SCHEDULER.schedule({ flush() }, saveDelayMs, TimeUnit.MILLISECONDS)
    }

    /** Writes rating changes that wait for the bundled save. */
    @Synchronized
    fun flush() {
        savePending = false
        if (!dirty) return
        try {
            saveNow()
        } catch (t: Throwable) {
            dirty = true
            trace("Speicher: Schreiben fehlgeschlagen (${t.javaClass.simpleName})")
        }
    }

    @Synchronized
    fun get(key: String): TitleMetadata? {
        load()
        return records[key]
    }

    /** IMDb ID of a saved title, or null when it is missing. */
    @Synchronized
    fun imdbId(key: String): String? {
        load()
        val record = records[key] ?: return null
        return record.ids.imdb?.takeIf { MetadataMatcher.isValidImdb(it) }
            ?: record.sourceImdb?.takeIf { MetadataMatcher.isValidImdb(it) }
    }

    /** Finds other entries of the same source with the same target IMDb/TMDB ID. */
    @Synchronized
    fun findCollisions(record: TitleMetadata): List<TitleMetadata> {
        load()
        val target = record.collisionIds ?: record.ids
        return records.values.filter { other ->
            other.key != record.key &&
                other.source == record.source &&
                other.status != MetadataStatus.FAILED &&
                sharedTarget(other.collisionIds ?: other.ids, target)
        }
    }

    private fun sharedTarget(a: ExternalIds, b: ExternalIds): Boolean {
        val aImdb = a.imdb?.takeIf { MetadataMatcher.isValidImdb(it) }
        val bImdb = b.imdb?.takeIf { MetadataMatcher.isValidImdb(it) }
        if (aImdb != null && bImdb != null && aImdb == bImdb) return true
        return a.tmdb != null && b.tmdb != null && a.tmdb == b.tmdb
    }

    @Synchronized
    fun put(record: TitleMetadata) {
        load()
        records[record.key] = record
        var removed = 0
        while (records.size > MAX_RECORDS) {
            val oldest = records.entries.minByOrNull { it.value.checkedAt }?.key ?: break
            records.remove(oldest)
            removed += 1
        }
        if (removed > 0) {
            trace("Speicher: $removed alte Datensätze entfernt (Grenze $MAX_RECORDS)")
        }
        saveNow()
    }

    @Synchronized
    fun reports(): List<MetadataReport> {
        load()
        return reportMap.values.sortedByDescending { it.record.checkedAt }
    }

    @Synchronized
    fun report(key: String): MetadataReport? {
        load()
        return reportMap[key]
    }

    @Synchronized
    fun putReport(report: MetadataReport) {
        load()
        reportMap[report.record.key] = report
        while (reportMap.size > MAX_REPORTS) {
            val oldest = reportMap.entries.minByOrNull { it.value.record.checkedAt }?.key ?: break
            reportMap.remove(oldest)
        }
        saveNow()
    }

    @Synchronized
    fun getRatings(key: String): TitleRatings? {
        load()
        return ratingMap[key]
    }

    @Synchronized
    fun allRatings(): Map<String, TitleRatings> {
        load()
        return ratingMap.toMap()
    }

    @Synchronized
    fun putRatings(value: TitleRatings) {
        load()
        ratingMap[value.key] = value
        while (ratingMap.size > MAX_RATINGS) {
            val oldest = ratingMap.entries.minByOrNull { it.value.updatedAt }?.key ?: break
            ratingMap.remove(oldest)
        }
        saveSoon()
    }

    @Synchronized
    fun reportText(): String {
        load()
        val raw = pretty.encodeToString(ListSerializer(MetadataReport.serializer()), reports())
        return TitleDiagnose.neutralizeSources(raw)
    }

    companion object {
        const val MAX_RECORDS = 500
        const val MAX_REPORTS = 200
        const val MAX_RATINGS = 500

        /** Wait for more rating changes before one bundled write. */
        const val DEFAULT_SAVE_DELAY_MS = 1_000L

        private val SAVE_SCHEDULER: ScheduledExecutorService =
            Executors.newSingleThreadScheduledExecutor { runnable ->
                Thread(runnable, "nova-metadata-save").apply { isDaemon = true }
            }
    }
}
