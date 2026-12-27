package de.nova.player

import de.nova.player.core.Details
import de.nova.player.core.Episode
import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import de.nova.player.data.ContentCache
import de.nova.player.data.DownloadEntry
import de.nova.player.data.OfflineStartLogic
import de.nova.player.data.ProgressEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineStartLogicTest {

    private fun offer(
        online: Boolean = true,
        elapsedMs: Long = 0L,
        failed: Boolean = false,
        loaded: Boolean = false,
        dismissed: Boolean = false
    ) = OfflineStartLogic.shouldOffer(online, elapsedMs, failed, loaded, dismissed)

    @Test
    fun noNetworkOffersAtOnce() {
        assertTrue(offer(online = false))
    }

    @Test
    fun slowStartOffersAfterTheLimit() {
        assertFalse(offer(elapsedMs = OfflineStartLogic.SLOW_START_MS - 1))
        assertTrue(offer(elapsedMs = OfflineStartLogic.SLOW_START_MS))
    }

    @Test
    fun failureOffersAtOnce() {
        assertTrue(offer(failed = true))
    }

    @Test
    fun loadedStartNeverOffers() {
        assertFalse(offer(online = false, failed = true, loaded = true))
        assertFalse(offer(elapsedMs = OfflineStartLogic.SLOW_START_MS * 2, loaded = true))
    }

    @Test
    fun dismissedDialogStaysAway() {
        assertFalse(offer(online = false, dismissed = true))
        assertFalse(offer(failed = true, dismissed = true))
        assertFalse(offer(elapsedMs = OfflineStartLogic.SLOW_START_MS, dismissed = true))
    }

    @Test
    fun dialogTitleNamesTheCause() {
        assertEquals("Kein Netz", OfflineStartLogic.dialogTitle(online = false, failed = false))
        assertEquals("Kein Netz", OfflineStartLogic.dialogTitle(online = false, failed = true))
        assertEquals("Start nicht möglich", OfflineStartLogic.dialogTitle(online = true, failed = true))
        assertEquals("Verbindung ist langsam", OfflineStartLogic.dialogTitle(online = true, failed = false))
    }

    @Test
    fun preferredSnapshotKindFollowsTheHomeOrder() {
        val order = listOf(Kind.MOVIE, Kind.SERIES, Kind.ANIME)
        assertEquals(
            Kind.SERIES,
            OfflineStartLogic.preferredSnapshotKind(setOf(Kind.SERIES, Kind.ANIME), order)
        )
        assertEquals(
            Kind.ANIME,
            OfflineStartLogic.preferredSnapshotKind(setOf(Kind.SERIES, Kind.ANIME), listOf(Kind.MOVIE, Kind.ANIME))
        )
        assertNull(OfflineStartLogic.preferredSnapshotKind(emptySet(), order))
    }

    private fun download(key: String, show: String, season: Int, number: Int) = DownloadEntry(
        key = key,
        showTitle = show,
        title = "Folge $number",
        kind = Kind.SERIES,
        source = SourceId.SERIENSTREAM,
        season = season,
        number = number,
        pageUrl = key,
        localUri = "content://$key",
        relativePath = "Nova/$show/Staffel $season",
        fileName = "$key.mp4"
    )

    private fun progress(key: String, show: String, finished: Boolean = false) = ProgressEntry(
        key = key,
        title = "Folge",
        showTitle = show,
        url = key,
        source = SourceId.SERIENSTREAM.name,
        kind = Kind.SERIES.name,
        season = 1,
        number = 1,
        positionMs = if (finished) 100 else 10,
        durationMs = 100
    )

    @Test
    fun offlineContinueUsesTheExactSavedEpisode() {
        val entries = listOf(
            download("e1", "Serie", 1, 1),
            download("e2", "Serie", 1, 2)
        )
        val found = OfflineStartLogic.offlineForContinue(
            entries,
            progress("e1", "Serie"),
            mapOf("e1" to progress("e1", "Serie"))
        )
        assertEquals("e1", found?.key)
    }

    @Test
    fun offlineContinueOffersTheNextSavedEpisodeAfterAFinishedOne() {
        val entries = listOf(
            download("e1", "Serie", 1, 1),
            download("e2", "Serie", 1, 2)
        )
        val finished = progress("e1", "Serie", finished = true)
        val found = OfflineStartLogic.offlineForContinue(
            entries,
            finished,
            mapOf("e1" to finished)
        )
        assertEquals("e2", found?.key)
    }

    @Test
    fun offlineContinueFindsAnotherSavedEpisodeOfTheSameTitle() {
        val entries = listOf(
            download("e1", "Serie", 1, 1),
            download("e2", "Serie", 1, 2),
            download("x1", "Andere", 1, 1)
        )
        val entry = progress("e9", "Serie")
        val found = OfflineStartLogic.offlineForContinue(
            entries,
            entry,
            mapOf("e1" to progress("e1", "Serie", finished = true))
        )
        assertEquals("e2", found?.key)
    }

    private var cacheFile: String? = null
    private var clock = 1_000_000L

    private fun cache() = ContentCache(
        read = { cacheFile },
        write = { cacheFile = it },
        now = { clock }
    )

    @Test
    fun offlineDetailsUseTheSavedStateAlsoWhenItIsOld() {
        val cache = cache()
        assertNull(OfflineStartLogic.offlineDetails(cache, "u"))
        cache.putDetails(
            "u",
            Details(title = "Titel", url = "u", source = SourceId.ANIWORLD, kind = Kind.ANIME)
        )
        clock += ContentCache.TTL_MS * 10
        assertNull(cache.details("u"))
        assertEquals("Titel", OfflineStartLogic.offlineDetails(cache, "u")?.title)
    }

    @Test
    fun offlineEpisodesUseTheSavedStateAlsoWhenItIsOld() {
        val cache = cache()
        assertNull(OfflineStartLogic.offlineEpisodes(cache, "s1"))
        cache.putEpisodes("s1", listOf(Episode("Folge 1", "ep1", 1, 1)))
        clock += ContentCache.TTL_MS * 10
        assertNull(cache.episodes("s1"))
        assertEquals(1, OfflineStartLogic.offlineEpisodes(cache, "s1")?.size)
    }

    @Test
    fun offlineContinueWithoutASavedEpisodeStaysEmpty() {
        val entries = listOf(download("x1", "Andere", 1, 1))
        assertNull(
            OfflineStartLogic.offlineForContinue(
                entries,
                progress("e1", "Serie"),
                emptyMap()
            )
        )
        assertNull(
            OfflineStartLogic.offlineForContinue(
                emptyList(),
                progress("e1", "Serie"),
                emptyMap()
            )
        )
    }
}
