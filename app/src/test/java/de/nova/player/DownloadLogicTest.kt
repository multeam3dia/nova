package de.nova.player

import de.nova.player.core.Details
import de.nova.player.core.Episode
import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import de.nova.player.data.DownloadChoice
import de.nova.player.data.DownloadEntry
import de.nova.player.data.DownloadLogic
import de.nova.player.data.DownloadRequest
import de.nova.player.data.DownloadState
import de.nova.player.data.OfflineException
import de.nova.player.data.OfflineRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadLogicTest {

    private fun details(
        title: String = "Dark",
        kind: Kind = Kind.SERIES,
        source: SourceId = SourceId.SERIENSTREAM,
        url: String = "https://example.test/serie/dark"
    ) = Details(
        title = title,
        url = url,
        source = source,
        kind = kind,
        poster = "https://example.test/cover.jpg",
        single = kind == Kind.MOVIE
    )

    private fun episode(number: Int, season: Int = 1, title: String = "Folge $number") =
        Episode(title = title, url = "https://example.test/episode-$number", number = number, season = season)

    private fun request(
        key: String = "https://example.test/episode-1",
        showTitle: String = "Dark",
        title: String = "Folge 1",
        kind: Kind = Kind.SERIES,
        season: Int = 1,
        number: Int = 1,
        seasonLabel: String = "Staffel 1"
    ) = DownloadRequest(
        key = key,
        showTitle = showTitle,
        title = title,
        kind = kind,
        source = SourceId.SERIENSTREAM,
        poster = "https://example.test/cover.jpg",
        season = season,
        number = number,
        seasonLabel = seasonLabel,
        pageUrl = key
    )

    private fun entry(
        key: String,
        show: String = "Dark",
        title: String = "Folge 1",
        season: Int = 1,
        number: Int = 1,
        kind: Kind = Kind.SERIES,
        size: Long = 100L,
        label: String = "Staffel 1",
        source: SourceId = SourceId.SERIENSTREAM
    ) = DownloadEntry(
        key = key,
        showTitle = show,
        title = title,
        kind = kind,
        source = source,
        season = season,
        number = number,
        seasonLabel = label,
        pageUrl = key,
        localUri = "content://media/external/video/media/1",
        relativePath = "Nova/$show/Staffel $season",
        fileName = "$title.mp4",
        sizeBytes = size,
        addedAt = 1L
    )

    @Test
    fun sanitizesNamesForPublicFolders() {
        assertEquals("Titel mit Doppelpunkt", DownloadLogic.sanitizePart(" Titel: mit/Doppelpunkt? "))
        assertEquals("Folge 1", DownloadLogic.sanitizePart("Folge 1..."))
        assertEquals("Über uns", DownloadLogic.sanitizePart("Über uns"))
        assertEquals("Titel", DownloadLogic.sanitizePart("   "))
        assertTrue(DownloadLogic.sanitizePart("x".repeat(200)).length <= 80)
    }

    @Test
    fun seriesFolderUsesTitleAndSeasonLabel() {
        val series = request()
        assertEquals("Nova/Dark/Staffel 1", DownloadLogic.folderPath(series))
        assertEquals("S1 · E1 · Folge 1", DownloadLogic.fileBase(series))
        val named = request(seasonLabel = "Specials", season = 0, number = 3, title = "Rückblick")
        assertEquals("Nova/Dark/Specials", DownloadLogic.folderPath(named))
        assertEquals("E3 · Rückblick", DownloadLogic.fileBase(named))
        val fallback = request(seasonLabel = "")
        assertEquals("Nova/Dark/Staffel 1", DownloadLogic.folderPath(fallback))
        val empty = request(seasonLabel = "   ", season = 2)
        assertEquals("Nova/Dark/Staffel 2", DownloadLogic.folderPath(empty))
    }

    @Test
    fun movieFolderHasNoSeasonFolderAndUsesTitle() {
        val movie = request(
            kind = Kind.MOVIE,
            title = "Der Film: Teil 1",
            showTitle = "Der Film: Teil 1",
            season = 0,
            number = 1,
            seasonLabel = ""
        )
        assertEquals("Nova/Der Film Teil 1", DownloadLogic.folderPath(movie))
        assertEquals("Der Film Teil 1", DownloadLogic.fileBase(movie))
    }

    @Test
    fun selectsSingleRestAndWholeSeason() {
        val episodes = listOf(episode(1), episode(2), episode(3), episode(4))
        val picked = episodes[1]
        assertEquals(
            listOf(2),
            DownloadLogic.selectEpisodes(DownloadChoice.SINGLE, episodes, picked).map { it.number }
        )
        assertEquals(
            listOf(2, 3, 4),
            DownloadLogic.selectEpisodes(DownloadChoice.REST_OF_SEASON, episodes, picked)
                .map { it.number }
        )
        assertEquals(
            listOf(1, 2, 3, 4),
            DownloadLogic.selectEpisodes(DownloadChoice.WHOLE_SEASON, episodes, picked)
                .map { it.number }
        )
        // A picked episode that is not in the season list still yields itself.
        val missing = episode(9)
        assertEquals(
            listOf(missing),
            DownloadLogic.selectEpisodes(DownloadChoice.SINGLE, episodes, missing)
        )
        assertTrue(DownloadLogic.selectEpisodes(DownloadChoice.SINGLE, emptyList(), picked).isEmpty())
    }

    @Test
    fun buildsRequestsAndSkipsSavedEpisodes() {
        val d = details()
        val episodes = listOf(episode(1), episode(2), episode(2, title = "Doppelt"))
        val requests = DownloadLogic.requests(d, episodes, "Staffel 1", setOf(episodes[0].url))
        assertEquals(listOf("https://example.test/episode-2"), requests.map { it.key })
        val first = requests.first()
        assertEquals("Dark", first.showTitle)
        assertEquals(Kind.SERIES, first.kind)
        assertEquals(SourceId.SERIENSTREAM, first.source)
        assertEquals("https://example.test/cover.jpg", first.poster)
        assertEquals(1, first.season)
        assertEquals(2, first.number)
        assertEquals("Staffel 1", first.seasonLabel)
        assertEquals(episodes[1].url, first.pageUrl)
        val movie = DownloadLogic.request(
            details(title = "Film", kind = Kind.MOVIE, source = SourceId.FILMO, url = "https://example.test/film"),
            Episode("Film", "https://example.test/film", 1, 0, true),
            ""
        )
        assertEquals(0, movie.season)
        assertEquals("", movie.seasonLabel)
        assertEquals("https://example.test/film", movie.key)
    }

    @Test
    fun uniqueFileNameAppendsCounter() {
        val taken = mutableSetOf("Folge.mp4", "Folge (2).mp4")
        val name = DownloadLogic.uniqueFileName("Folge", "mp4") { it in taken }
        assertEquals("Folge (3).mp4", name)
        assertEquals("Neu.mp4", DownloadLogic.uniqueFileName("Neu", ".mp4") { false })
    }

    @Test
    fun picksExtensionAndMimeFromStream() {
        assertEquals("ts" to "video/mp2t", DownloadLogic.extensionFor("x.m3u8", hls = true))
        assertEquals("mp4" to "video/mp4", DownloadLogic.extensionFor("x.m3u8", hls = true, fmp4 = true))
        assertEquals("mp4" to "video/mp4", DownloadLogic.extensionFor("https://a/b.mp4?token=1", hls = false))
        assertEquals("mkv" to "video/x-matroska", DownloadLogic.extensionFor("https://a/b.MKV", hls = false))
        assertEquals("mp4" to "video/mp4", DownloadLogic.extensionFor("https://a/stream", hls = false))
        assertTrue(DownloadLogic.isLocalUri("file:///storage/emulated/0/Movies/Nova/a.mp4"))
        assertTrue(DownloadLogic.isLocalUri("content://media/external/video/media/42"))
        assertFalse(DownloadLogic.isLocalUri("https://example.test/a.mp4"))
    }

    @Test
    fun offlineRowsGroupByTitleAndSeason() {
        val entries = listOf(
            entry("e3", number = 3, title = "Folge 3"),
            entry("e1", number = 1, title = "Folge 1"),
            entry("e2", number = 2, title = "Folge 2", season = 2, label = "Staffel 2"),
            entry("m1", show = "Alpha", kind = Kind.MOVIE, title = "Alpha", season = 0, number = 1, label = "", size = 50)
        )
        val rows = DownloadLogic.offlineRows(entries)
        val titleHeaders = rows.filterIsInstance<OfflineRow.TitleHeader>()
        assertEquals(listOf("Alpha", "Dark"), titleHeaders.map { it.showTitle })
        assertEquals(3, titleHeaders[1].count)
        assertEquals(300L, titleHeaders[1].sizeBytes)
        assertTrue(titleHeaders[0].keys.containsAll(listOf("m1")))
        val darkRows = rows.dropWhile { !(it is OfflineRow.TitleHeader && it.showTitle == "Dark") }.drop(1)
        val seasonHeaders = darkRows.filterIsInstance<OfflineRow.SeasonHeader>()
        assertEquals(listOf("Staffel 1", "Staffel 2"), seasonHeaders.map { it.label })
        val items = darkRows.filterIsInstance<OfflineRow.Item>().map { it.entry.key }
        assertEquals(listOf("e1", "e3", "e2"), items)
        // Movie groups have no season header.
        val alphaRows = rows.takeWhile { !(it is OfflineRow.TitleHeader && it.showTitle == "Dark") }
        assertTrue(alphaRows.none { it is OfflineRow.SeasonHeader })
        assertEquals(rows.size, rows.map { it.id }.distinct().size)
        assertTrue(DownloadLogic.offlineRows(emptyList()).isEmpty())
    }

    @Test
    fun nextOfflineStaysInSameTitle() {
        val entries = listOf(
            entry("e1", show = "Dark", season = 1, number = 1),
            entry("e2", show = "Dark", season = 1, number = 2),
            entry("e3", show = "Dark", season = 2, number = 1),
            entry("x1", show = "Andere", season = 1, number = 1),
            entry("m1", show = "Dark Film", kind = Kind.MOVIE, season = 0, number = 1)
        )
        assertEquals("e2", DownloadLogic.nextOffline(entries, "e1")?.key)
        assertEquals("e3", DownloadLogic.nextOffline(entries, "e2")?.key)
        assertNull(DownloadLogic.nextOffline(entries, "e3"))
        assertNull(DownloadLogic.nextOffline(entries, "x1"))
        assertNull(DownloadLogic.nextOffline(entries, "m1"))
        assertNull(DownloadLogic.nextOffline(entries, "fehlt"))
    }

    @Test
    fun progressAndErrorTextsArePlain() {
        assertEquals("Wartet", DownloadLogic.progressText(DownloadState.Queued))
        assertEquals("Wird geladen …", DownloadLogic.progressText(DownloadState.Running(null)))
        assertEquals("Wird geladen … 42 %", DownloadLogic.progressText(DownloadState.Running(42)))
        assertEquals("Fehler: Voll", DownloadLogic.progressText(DownloadState.Failed("Voll")))
        assertEquals("Speicher voll.", DownloadLogic.errorMessage(OfflineException("Speicher voll.")))
        val generic = DownloadLogic.errorMessage(IllegalStateException("https://secret.test/x"))
        assertFalse(generic.contains("secret"))
    }
}
