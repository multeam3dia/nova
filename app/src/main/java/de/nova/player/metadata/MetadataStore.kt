package de.nova.player.metadata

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

    fun get(key: String): TitleMetadata? {
        load()
        return records[key]
    }

    /** Finds other entries of the same source with the same target IMDb/TMDB ID. */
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

    fun put(record: TitleMetadata) {
        load()
        records[record.key] = record
        while (records.size > MAX_RECORDS) {
            val oldest = records.entries.minByOrNull { it.value.checkedAt }?.key ?: break
            records.remove(oldest)
        }
        save()
    }

    fun reports(): List<MetadataReport> {
        load()
        return reportMap.values.sortedByDescending { it.record.checkedAt }
    }

    fun report(key: String): MetadataReport? {
        load()
        return reportMap[key]
    }

    fun putReport(report: MetadataReport) {
        load()
        reportMap[report.record.key] = report
        while (reportMap.size > MAX_REPORTS) {
            val oldest = reportMap.entries.minByOrNull { it.value.record.checkedAt }?.key ?: break
            reportMap.remove(oldest)
        }
        save()
    }

    fun reportText(): String {
        load()
        return pretty.encodeToString(ListSerializer(MetadataReport.serializer()), reports())
    }

    companion object {
        const val MAX_RECORDS = 500
        const val MAX_REPORTS = 200
    }
}
