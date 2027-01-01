package de.nova.player

import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import de.nova.player.metadata.ExternalIds
import de.nova.player.metadata.MetadataOrigin
import de.nova.player.metadata.MetadataReport
import de.nova.player.metadata.MetadataStatus
import de.nova.player.metadata.MetadataStore
import de.nova.player.metadata.RatingValue
import de.nova.player.metadata.TitleMetadata
import de.nova.player.metadata.TitleRatings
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

    @Test
    fun ratingsSurviveReloadAndAreCapped() {
        var file: String? = null
        fun store() = MetadataStore(read = { file }, write = { file = it })
        val first = store()
        first.putRatings(
            TitleRatings(
                key = "k",
                imdb = RatingValue(8.7, 2123456),
                tmdb = RatingValue(8.2, 20000),
                anilist = 84,
                source = 7.5,
                updatedAt = 10,
                sourceAge = "FSK 12",
                imdbAge = "FSK 16",
                tmdbAge = "FSK 18"
            )
        )
        first.flush()
        val again = store()
        val rating = again.getRatings("k")
        assertEquals(8.7, rating?.imdb?.value ?: 0.0, 0.0001)
        assertEquals(2123456, rating?.imdb?.count)
        assertEquals(84, rating?.anilist)
        assertEquals(7.5, rating?.source ?: 0.0, 0.0001)
        assertEquals("FSK 12", rating?.sourceAge)
        assertEquals("FSK 16", rating?.imdbAge)
        assertEquals("FSK 18", rating?.tmdbAge)
        assertEquals("k", again.allRatings()["k"]?.key)

        for (i in 0..MetadataStore.MAX_RATINGS) {
            again.putRatings(TitleRatings(key = "r$i", updatedAt = i.toLong() + 100))
        }
        again.flush()
        assertEquals(MetadataStore.MAX_RATINGS, again.allRatings().size)
        assertNull(again.getRatings("k"))
        assertEquals(MetadataStore.MAX_RATINGS, store().allRatings().size)
    }

    @Test
    fun ratingChangesAreBundledIntoOneWrite() {
        var file: String? = null
        var writes = 0
        val store = MetadataStore(
            read = { file },
            write = { text -> file = text; writes += 1 },
            saveDelayMs = 60_000L
        )
        for (i in 1..50) {
            store.putRatings(TitleRatings(key = "r$i", source = 7.5, updatedAt = i.toLong()))
        }
        assertEquals(0, writes)
        store.flush()
        assertEquals(1, writes)
        val again = MetadataStore(read = { file }, write = {})
        assertEquals(50, again.allRatings().size)
        assertEquals(7.5, again.getRatings("r50")?.source ?: 0.0, 0.0001)
        // A second flush without new changes writes nothing.
        store.flush()
        assertEquals(1, writes)
    }

    @Test
    fun waitingRatingChangesAreWrittenAfterTheDelay() {
        var file: String? = null
        var writes = 0
        val store = MetadataStore(
            read = { file },
            write = { text -> file = text; writes += 1 },
            saveDelayMs = 200L
        )
        store.putRatings(TitleRatings(key = "a", updatedAt = 1))
        store.putRatings(TitleRatings(key = "b", updatedAt = 2))
        val end = System.currentTimeMillis() + 3_000L
        while (writes == 0 && System.currentTimeMillis() < end) Thread.sleep(10)
        assertEquals(1, writes)
        assertEquals(2, MetadataStore(read = { file }, write = {}).allRatings().size)
    }

    @Test
    fun metadataSaveAlsoWritesWaitingRatings() {
        var file: String? = null
        var writes = 0
        val store = MetadataStore(
            read = { file },
            write = { text -> file = text; writes += 1 },
            saveDelayMs = 60_000L
        )
        store.putRatings(TitleRatings(key = "r", source = 8.0, updatedAt = 1))
        store.put(
            TitleMetadata(
                "k", "T", null, Kind.MOVIE, SourceId.FILMO, null, ExternalIds(),
                MetadataStatus.FAILED, MetadataOrigin.SOURCE, 1, null
            )
        )
        assertEquals(1, writes)
        val again = MetadataStore(read = { file }, write = {})
        assertEquals(8.0, again.getRatings("r")?.source ?: 0.0, 0.0001)
        assertEquals("k", again.get("k")?.key)
        store.flush()
        assertEquals(1, writes)
    }

    @Test
    fun oldStoreFileWithRatingsStillLoads() {
        val old = """{"records":[],"reports":[],"ratings":[{"key":"k","imdb":{"value":8.7,"count":2123456},"source":7.5,"updatedAt":10,"sourceAge":"FSK 12","imdbAge":"FSK 16","tmdbAge":"FSK 18"}]}"""
        val store = MetadataStore(read = { old }, write = {})
        val rating = store.getRatings("k")
        assertEquals(8.7, rating?.imdb?.value ?: 0.0, 0.0001)
        assertEquals(2123456, rating?.imdb?.count)
        assertEquals("FSK 12", rating?.sourceAge)
        assertEquals("FSK 18", rating?.tmdbAge)
    }
}
