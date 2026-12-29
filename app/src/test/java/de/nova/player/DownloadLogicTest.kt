package de.nova.player

import de.nova.player.core.Details
import de.nova.player.core.Episode
import de.nova.player.core.Kind
import de.nova.player.core.Season
import de.nova.player.core.SourceId
import de.nova.player.data.DownloadChoice
import de.nova.player.data.DownloadEntry
import de.nova.player.data.DownloadLogic
import de.nova.player.data.DownloadPartial
import de.nova.player.data.DownloadRequest
import de.nova.player.data.DownloadState
import de.nova.player.data.DownloadTask
import de.nova.player.data.OfflineException
import de.nova.player.data.OfflineRow
import de.nova.player.data.QueuedDownload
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
    fun pinnedTitlesGroupDownloadsByTitleAndSeason() {
        val series = entry("s1e1").copy(
            pageUrl = "https://serienstream.to/serie/dark/staffel-1/episode-1",
            season = 1,
            seasonLabel = "Staffel 1"
        )
        val seriesSeason2 = series.copy(
            key = "s2e1",
            pageUrl = "https://serienstream.to/serie/dark/staffel-2/episode-1",
            season = 2,
            seasonLabel = "Staffel 2"
        )
        val movie = entry("m1").copy(
            kind = Kind.MOVIE,
            source = SourceId.FILMO,
            season = 0,
            seasonLabel = "",
            pageUrl = "https://filmo.to/movies/bad-day"
        )
        val title = "https://serienstream.to/serie/dark"
        val details = details().copy(
            seasons = listOf(
                Season("Staffel 1", "https://serienstream.to/serie/dark/staffel-1", 1),
                Season("Staffel 2", "https://serienstream.to/serie/dark/staffel-2", 2),
                Season("Staffel 3", "https://serienstream.to/serie/dark/staffel-3", 3)
            )
        )
        val pins = DownloadLogic.pinnedTitles(listOf(series, seriesSeason2, movie)) { url ->
            if (url == title) details else null
        }
        assertEquals(setOf(title, "https://filmo.to/movies/bad-day"), pins.keys)
        assertEquals(
            setOf(
                "https://serienstream.to/serie/dark/staffel-1",
                "https://serienstream.to/serie/dark/staffel-2",
                "https://serienstream.to/serie/dark/staffel-3"
            ),
            pins[title]?.toSet()
        )
        assertEquals(
            listOf("https://filmo.to/movies/bad-day"),
            pins["https://filmo.to/movies/bad-day"]
        )
        // Without cached details the season URL still comes from the episode URL.
        val fallback = DownloadLogic.pinnedTitles(listOf(series)) { null }
        assertEquals(
            mapOf(title to listOf("https://serienstream.to/serie/dark/staffel-1")),
            fallback
        )
        assertTrue(DownloadLogic.pinnedTitles(emptyList()) { null }.isEmpty())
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
        assertEquals("Pausiert", DownloadLogic.progressText(DownloadState.Paused()))
        assertEquals("Pausiert · 40 %", DownloadLogic.progressText(DownloadState.Paused(percent = 40)))
        assertEquals("Speicher voll.", DownloadLogic.errorMessage(OfflineException("Speicher voll.")))
        val generic = DownloadLogic.errorMessage(IllegalStateException("https://secret.test/x"))
        assertFalse(generic.contains("secret"))
    }

    @Test
    fun restoredTasksKeepOrderAndRestartRunning() {
        val requests = (1..6).map { i -> request(key = "k$i", title = "Folge $i") }
        val partial = DownloadPartial("content://partial/1", bytes = 50, tag = "same")
        val saved = listOf(
            QueuedDownload(requests[3], sequence = 40, state = DownloadState.Running(55)),
            QueuedDownload(requests[0], sequence = 10, state = DownloadState.Queued, partial = partial),
            QueuedDownload(requests[1], sequence = 20, state = DownloadState.Failed("Netz weg")),
            QueuedDownload(requests[2], sequence = 30, state = DownloadState.Running(null)),
            QueuedDownload(requests[4], sequence = 50, state = DownloadState.Queued),
            QueuedDownload(requests[4], sequence = 60, state = DownloadState.Queued)
        )
        val restored = DownloadLogic.restoredTasks(saved, activeKeys = setOf("k5"))
        assertEquals(listOf("k1", "k2", "k3", "k4"), restored.map { it.request.key })
        assertEquals(listOf(10L, 20L, 30L, 40L), restored.map { it.sequence })
        assertEquals(DownloadState.Queued, restored[0].state)
        val failed = restored[1].state
        assertTrue(failed is DownloadState.Failed && failed.message == "Netz weg")
        assertEquals(DownloadState.Queued, restored[2].state)
        assertEquals(DownloadState.Queued, restored[3].state)
        assertEquals(partial, restored[0].partial)
        assertTrue(DownloadLogic.restoredTasks(emptyList(), emptySet()).isEmpty())
    }

    @Test
    fun restoredPausedTasksStayPaused() {
        val requests = (1..2).map { i -> request(key = "p$i", title = "Folge $i") }
        val partial = DownloadPartial("content://partial/9", bytes = 500, segmentsDone = 2, tag = "t")
        val saved = listOf(
            QueuedDownload(
                requests[0], sequence = 10,
                state = DownloadState.Paused(percent = 30, loadedBytes = 400, totalBytes = 1000),
                partial = partial
            ),
            QueuedDownload(requests[1], sequence = 20, state = DownloadState.Queued)
        )
        val restored = DownloadLogic.restoredTasks(saved, emptySet())
        val paused = restored[0].state
        assertTrue(paused is DownloadState.Paused)
        assertEquals(500L, (paused as DownloadState.Paused).loadedBytes)
        assertFalse(DownloadLogic.hasActive(listOf(DownloadTask(requests[0], paused))))
        assertEquals(DownloadState.Queued, restored[1].state)
    }

    @Test
    fun sizeTextAndHlsEstimateShowLoadedAndTotal() {
        assertEquals("500 Bytes von 1000 Bytes", DownloadLogic.sizeText(
            DownloadState.Running(50, loadedBytes = 500, totalBytes = 1000)
        ))
        assertTrue(DownloadLogic.sizeText(
            DownloadState.Running(null, loadedBytes = 1000, totalBytes = 3000, approxTotal = true)
        )!!.contains("ca."))
        assertEquals("500 Bytes geladen", DownloadLogic.sizeText(
            DownloadState.Running(null, loadedBytes = 500)
        ))
        assertNull(DownloadLogic.sizeText(DownloadState.Queued))
        assertEquals(1500L to true, DownloadLogic.hlsTotalBytes(500, 1, 3))
        assertEquals(1000L to false, DownloadLogic.hlsTotalBytes(1000, 3, 3))
        assertNull(DownloadLogic.hlsTotalBytes(0, 0, 3))
    }

    @Test
    fun activeTasksSkipFailedAndFinishedEntries() {
        val requests = (1..4).map { i -> request(key = "a$i", title = "Folge $i") }
        val tasks = listOf(
            DownloadTask(requests[0], DownloadState.Queued),
            DownloadTask(requests[1], DownloadState.Running(25)),
            DownloadTask(requests[2], DownloadState.Failed("Voll")),
            DownloadTask(requests[3], DownloadState.Running(null))
        )
        assertEquals(listOf("a1", "a2", "a4"), DownloadLogic.activeTasks(tasks).map { it.request.key })
        assertTrue(DownloadLogic.hasActive(tasks))
        assertFalse(DownloadLogic.hasActive(tasks.filter { it.state is DownloadState.Failed }))
        assertTrue(DownloadLogic.activeTasks(emptyList()).isEmpty())
    }

    @Test
    fun resumeHelpersOnlyAcceptMatchingPartial() {
        val partial = DownloadPartial("content://partial/1", bytes = 100, segmentsDone = 2, tag = "t")
        assertEquals(DownloadLogic.HlsResume(2), DownloadLogic.hlsResume(partial, "t", 5, 100))
        assertEquals(
            DownloadLogic.HlsResume(5),
            DownloadLogic.hlsResume(partial.copy(segmentsDone = 5), "t", 5, 100)
        )
        assertEquals(
            DownloadLogic.HlsResume(2, truncateTo = 100),
            DownloadLogic.hlsResume(partial, "t", 5, 140)
        )
        assertNull(DownloadLogic.hlsResume(partial, "andere", 5, 100))
        assertNull(DownloadLogic.hlsResume(partial, "t", 5, 99))
        assertNull(DownloadLogic.hlsResume(partial.copy(segmentsDone = 6), "t", 5, 100))
        assertNull(DownloadLogic.hlsResume(partial.copy(uri = null), "t", 5, 100))
        assertNull(DownloadLogic.hlsResume(partial.copy(bytes = 0), "t", 5, 100))
        val empty = DownloadPartial("content://partial/1", bytes = 0, segmentsDone = 0, tag = "t")
        assertEquals(DownloadLogic.HlsResume(0, truncateTo = 0), DownloadLogic.hlsResume(empty, "t", 5, 188))
        assertEquals(DownloadLogic.HlsResume(0), DownloadLogic.hlsResume(empty, "t", 5, 0))
        assertNull(DownloadLogic.hlsResume(empty, "andere", 5, 188))
        assertEquals(120L, DownloadLogic.progressiveResumeBytes(partial, "t", 120))
        assertEquals(0L, DownloadLogic.progressiveResumeBytes(partial, "t", 99))
        assertEquals(0L, DownloadLogic.progressiveResumeBytes(partial, "andere", 100))
        assertEquals(0L, DownloadLogic.progressiveResumeBytes(partial.copy(bytes = 0), "t", 100))
        assertEquals(100L, DownloadLogic.contentRangeStart("bytes 100-199/200"))
        assertNull(DownloadLogic.contentRangeStart("bytes */200"))
        assertEquals(
            "https://example.test/a.m3u8|5|true|true",
            DownloadLogic.hlsTag("https://example.test/a.m3u8?token=1", 5, true, true)
        )
        assertEquals(
            "https://example.test/film.mp4|mp4|video/mp4",
            DownloadLogic.progressiveTag("https://example.test/film.mp4?t=2", "mp4", "video/mp4")
        )
    }

    @Test
    fun hlsCheckpointWaitsForEnoughProgress() {
        assertFalse(DownloadLogic.shouldSaveHlsCheckpoint(0, 0L, 0L))
        assertFalse(DownloadLogic.shouldSaveHlsCheckpoint(9, 1024L * 1024L - 1, 1999L))
        assertTrue(DownloadLogic.shouldSaveHlsCheckpoint(10, 0L, 0L))
        assertTrue(DownloadLogic.shouldSaveHlsCheckpoint(1, 1024L * 1024L, 0L))
        assertTrue(DownloadLogic.shouldSaveHlsCheckpoint(1, 0L, 2000L))
    }

    @Test
    fun decryptsAes128SegmentAndDerivesSequenceIv() {
        val iv = DownloadLogic.sequenceIv(257)
        assertEquals(1, iv[14].toInt())
        assertEquals(1, iv[15].toInt())
        assertEquals(0, iv[0].toInt())
        val plain = "Ein verschlüsselter HLS-Abschnitt".toByteArray()
        val cipher = javax.crypto.Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            javax.crypto.Cipher.ENCRYPT_MODE,
            javax.crypto.spec.SecretKeySpec(ByteArray(16) { it.toByte() }, "AES"),
            javax.crypto.spec.IvParameterSpec(iv)
        )
        val encrypted = cipher.doFinal(plain)
        org.junit.Assert.assertArrayEquals(
            plain,
            DownloadLogic.decryptAes128(encrypted, ByteArray(16) { it.toByte() }, iv)
        )
    }

    @Test fun hdFilmeDownloadUsesSourceAndCanonicalTitle() {
        val url = "https://hdfilme.to/filme1/949-heat-stream"
        val details = Details(
            title = "Heat", url = url, source = SourceId.HD_FILME, kind = Kind.MOVIE,
            single = true, seasons = listOf(Season("Film", url, 1))
        )
        val request = DownloadLogic.request(details, Episode("Heat", url, 1, 0, true), "")
        assertEquals(SourceId.HD_FILME, request.source)
        assertEquals(Kind.MOVIE, request.kind)
        assertEquals(url, request.key)
        val entry = DownloadEntry(
            key = url, showTitle = "Heat", title = "Heat", kind = Kind.MOVIE,
            source = SourceId.HD_FILME, pageUrl = url, localUri = "content://heat",
            relativePath = "Nova/Heat", fileName = "Heat.mp4"
        )
        val pins = DownloadLogic.pinnedTitles(listOf(entry)) { key -> if (key == url) details else null }
        assertEquals(setOf(url), pins.keys)
        assertEquals(listOf(url), pins[url])
    }
}
