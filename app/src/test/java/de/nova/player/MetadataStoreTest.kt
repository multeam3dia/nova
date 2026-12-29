package de.nova.player

import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import de.nova.player.metadata.ExternalIds
import de.nova.player.metadata.MetadataOrigin
import de.nova.player.metadata.MetadataReport
import de.nova.player.metadata.MetadataStatus
import de.nova.player.metadata.MetadataStore
import de.nova.player.metadata.TitleMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MetadataStoreTest {

    @Test
    fun recordsAndReportsSurviveReload() {
        var file: String? = null
        fun store() = MetadataStore(read = { file }, write = { file = it })
        val rec = TitleMetadata(
            "https://aniworld.to/anime/titel", "Titel", 2024, Kind.ANIME, SourceId.ANIWORLD, null,
            ExternalIds(imdb = "tt21209876", mal = 52299), MetadataStatus.FILLED,
            MetadataOrigin.MDBLIST, 100, null
        )
        store().put(rec)
        store().putReport(MetadataReport(rec))
        val again = store()
        assertEquals("tt21209876", again.get("https://aniworld.to/anime/titel")?.ids?.imdb)
        assertEquals(52299, again.reports().single().record.ids.mal)
        val report = again.reportText()
        assertTrue(report.contains("Titel"))
        assertTrue(report.contains("anime/titel"))
        assertTrue(report.contains("Animequelle"))
        assertFalse(report.contains("aniworld"))
        assertFalse(report.contains("ANIWORLD"))
    }

    @Test
    fun brokenFileGivesEmptyStore() {
        var file = "{ kaputt"
        val store = MetadataStore(read = { file }, write = { file = it })
        assertNull(store.get("k"))
        store.put(
            TitleMetadata(
                "k", "T", null, Kind.MOVIE, SourceId.FILMO, null, ExternalIds(),
                MetadataStatus.FAILED, MetadataOrigin.SOURCE, 1, null
            )
        )
        assertEquals("k", MetadataStore(read = { file }, write = {}).get("k")?.key)
    }

    @Test
    fun reportIsReplacedByKeyAndListsAreCapped() {
        var file: String? = null
        val store = MetadataStore(read = { file }, write = { file = it })
        fun rec(i: Int) = TitleMetadata(
            "k$i", "T$i", null, Kind.MOVIE, SourceId.FILMO, null,
            ExternalIds(), MetadataStatus.UNRESOLVED, MetadataOrigin.IMDB, i.toLong(), null
        )
        for (i in 0..MetadataStore.MAX_REPORTS) store.putReport(MetadataReport(rec(i)))
        assertEquals(MetadataStore.MAX_REPORTS, store.reports().size)
        assertNull(store.reports().firstOrNull { it.record.key == "k0" })
        store.putReport(MetadataReport(rec(1).copy(status = MetadataStatus.KEPT)))
        assertEquals(MetadataStatus.KEPT, store.reports().first { it.record.key == "k1" }.record.status)
    }
}
