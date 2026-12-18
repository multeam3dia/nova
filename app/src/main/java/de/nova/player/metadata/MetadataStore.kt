package de.nova.player.metadata

import de.nova.player.core.Kind
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class MetadataStore(
    private val read: () -> String?,
    private val write: (String) -> Unit
) {
    @Serializable
    private data class StoreFile(
        val records: List<TitleMetadata> = emptyList(),
        val reports: List<MetadataReport> = emptyList()
    )

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val pretty = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }

    private var loaded = false
    private val records = LinkedHashMap<String, TitleMetadata>()
    private val reportMap = LinkedHashMap<String, MetadataReport>()

    private fun load() {
        if (loaded) return
        loaded = true
        val raw = read() ?: return
        val file = runCatching { json.decodeFromString<StoreFile>(raw) }.getOrNull() ?: return
        for (r in file.records) records[r.key] = r
        for (r in file.reports) reportMap[r.record.key] = r
    }

    private fun save() {
        write(json.encodeToString(StoreFile(records.values.toList(), reportMap.values.toList())))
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

    /** All valid IMDb IDs of saved titles of one catalog. */
    @Synchronized
    fun imdbIds(kind: Kind): Set<String> {
        load()
        val out = HashSet<String>()
        for (record in records.values) {
            if (record.kind != kind) continue
            val imdb = record.ids.imdb?.takeIf { MetadataMatcher.isValidImdb(it) }
                ?: record.sourceImdb?.takeIf { MetadataMatcher.isValidImdb(it) }
            if (imdb != null) out.add(imdb)
        }
        return out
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
        while (records.size > MAX_RECORDS) {
            val oldest = records.entries.minByOrNull { it.value.checkedAt }?.key ?: break
            records.remove(oldest)
        }
        save()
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
        save()
    }

    @Synchronized
    fun reportText(): String {
        load()
        return pretty.encodeToString(ListSerializer(MetadataReport.serializer()), reports())
    }

    companion object {
        const val MAX_RECORDS = 500
        const val MAX_REPORTS = 200
    }
}
