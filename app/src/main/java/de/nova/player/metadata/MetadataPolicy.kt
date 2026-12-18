package de.nova.player.metadata

import de.nova.player.core.Kind

object MetadataPolicy {
    const val RECHECK_MS = 30L * 24 * 60 * 60 * 1000
    const val RETRY_FAILED_MS = 60L * 60 * 1000
    const val RETRY_UNRESOLVED_MS = 24L * 60 * 60 * 1000

    fun isDue(record: TitleMetadata?, now: Long, hasMdbList: Boolean): Boolean {
        if (record == null) return true
        if (record.status == MetadataStatus.CURATED) return true
        val age = now - record.checkedAt
        return when (record.status) {
            MetadataStatus.FAILED -> age >= RETRY_FAILED_MS
            MetadataStatus.KEPT, MetadataStatus.UNRESOLVED -> age >= RETRY_UNRESOLVED_MS
            MetadataStatus.CONFIRMED, MetadataStatus.CORRECTED, MetadataStatus.FILLED -> {
                val missingMal = record.kind == Kind.ANIME && record.ids.mal == null && hasMdbList
                age >= if (missingMal) RETRY_UNRESOLVED_MS else RECHECK_MS
            }
            MetadataStatus.CURATED -> true
        }
    }
}
