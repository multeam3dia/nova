package de.nova.player

import de.nova.player.data.BackupLogic
import de.nova.player.data.BackupSettings
import de.nova.player.data.ProgressEntry
import de.nova.player.data.Settings
import de.nova.player.data.WatchEntry
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupLogicTest {

    private fun progress(key: String) = ProgressEntry(
        key = key,
        title = "Folge 1",
        showTitle = "Serie",
        url = key,
        source = "ANIWORLD",
        kind = "ANIME",
        season = 1,
        number = 1,
        positionMs = 600_000,
        durationMs = 1_440_000,
        updatedAt = 100
    )

    private fun watch(url: String) = WatchEntry(
        url = url,
        title = "Titel",
        source = "FILMO",
        kind = "MOVIE",
        addedAt = 200
    )

    @Test
    fun roundTripKeepsProgressAndWatchlist() {
        val text = BackupLogic.encode(
            listOf(progress("e1"), progress("e2")),
            listOf(watch("m1")),
            now = 123456L
        )
        val backup = BackupLogic.parse(text)
        assertNotNull(backup)
        assertEquals(2, backup!!.progress.size)
        assertEquals(1, backup.watchlist.size)
        assertEquals(123456L, backup.exportedAt)
        assertEquals("Serie", backup.progress.first().showTitle)
        assertEquals("Titel", backup.watchlist.first().title)
    }

    @Test
    fun readLimitedReadsSmallFilesAndRejectsBigOnes() {
        val small = "{\"format\":1}".toByteArray(Charsets.UTF_8).inputStream()
        assertEquals("{\"format\":1}", BackupLogic.readLimited(small, maxBytes = 100))
        val big = ByteArray(101) { 'a'.code.toByte() }.inputStream()
        assertNull(BackupLogic.readLimited(big, maxBytes = 100))
        val exact = ByteArray(100) { 'a'.code.toByte() }.inputStream()
        assertEquals(100, BackupLogic.readLimited(exact, maxBytes = 100)?.length)
    }

    @Test
    fun emptyBackupIsValid() {
        val text = BackupLogic.encode(emptyList(), emptyList(), now = 1L)
        val backup = BackupLogic.parse(text)
        assertNotNull(backup)
        assertTrue(backup!!.progress.isEmpty())
        assertTrue(backup.watchlist.isEmpty())
    }

    @Test
    fun brokenTextAndUnknownFormatGiveNull() {
        assertNull(BackupLogic.parse("{ kaputt"))
        assertNull(BackupLogic.parse("{}"))
        assertNull(BackupLogic.parse("""{"format":99}"""))
    }

    @Test
    fun oldLibraryFileIsAccepted() {
        val old = """
            {
              "progress": {
                "e1": {
                  "key": "e1", "title": "Folge 1", "showTitle": "Serie", "url": "e1",
                  "source": "ANIWORLD", "kind": "ANIME", "season": 1, "number": 1,
                  "positionMs": 600000, "durationMs": 1440000, "updatedAt": 5
                }
              },
              "watchlist": {
                "m1": {
                  "url": "m1", "title": "Film", "source": "FILMO",
                  "kind": "MOVIE", "addedAt": 6
                }
              }
            }
        """.trimIndent()
        val backup = BackupLogic.parse(old)
        assertNotNull(backup)
        assertEquals(listOf("e1"), backup!!.progress.map { it.key })
        assertEquals(listOf("m1"), backup.watchlist.map { it.url })
    }

    @Test
    fun invalidEntriesAreDropped() {
        val text = """
            {
              "format": 1,
              "progress": [
                {"key": "", "title": "x", "showTitle": "x", "url": "u", "source": "ANIWORLD", "kind": "ANIME"},
                {"key": "k", "title": "x", "showTitle": "x", "url": "u", "source": "ANIWORLD", "kind": "ANIME"}
              ],
              "watchlist": [
                {"url": "m1", "title": " ", "source": "FILMO", "kind": "MOVIE"},
                {"url": "m2", "title": "Film", "source": "FILMO", "kind": "MOVIE"}
              ]
            }
        """.trimIndent()
        val backup = BackupLogic.parse(text)
        assertNotNull(backup)
        assertEquals(listOf("k"), backup!!.progress.map { it.key })
        assertEquals(listOf("m2"), backup.watchlist.map { it.url })
    }

    @Test
    fun settingsTravelWithTheBackup() {
        val settings = BackupSettings(
            track = "Englisch",
            subtitleSize = "Groß",
            subtitleOutline = false,
            subtitlePosition = "Mitte",
            nightAudio = true,
            playerResize = "ZOOM",
            newEpisodesHours = 6,
            extraMovieSource = false,
            skipServicesEnabled = true,
            externalMetadataEnabled = true,
            dnsProvider = "cloudflare",
            savedListName = "FAVORITEN",
            continueLimitList = 40,
            continueLimitPopular = 20
        )
        val text = BackupLogic.encode(
            listOf(progress("e1")),
            listOf(watch("m1")),
            now = 1L,
            settings = settings
        )
        val backup = BackupLogic.parse(text)
        assertNotNull(backup)
        assertEquals(settings, backup!!.settings)
    }

    @Test
    fun settingsCarryDownloadAndSkipAuto() {
        val types = setOf(de.nova.player.skip.SkipType.INTRO.name, de.nova.player.skip.SkipType.CREDITS.name)
        val expectedTypes = de.nova.player.skip.SkipType.entries
            .filter { it.name in types }
            .joinToString(",") { it.name }
        val settings = BackupLogic.settingsOf(isTv = false, settings = Settings(
            directDownload = true,
            skipAutoEnabled = true,
            skipAutoCountdownSeconds = 8,
            skipAutoTypes = types
        ))
        assertEquals(true, settings.directDownload)
        assertEquals(true, settings.skipAutoEnabled)
        assertEquals(8, settings.skipAutoCountdownSeconds)
        assertEquals(expectedTypes, settings.skipAutoTypes)
        val text = BackupLogic.encode(emptyList(), emptyList(), 1L, settings)
        assertEquals(settings, BackupLogic.parse(text)!!.settings)
    }

    @Test
    fun mergeTakesOnlyNewerOrNewProgress() {
        val local = mapOf(
            "a" to progress("a").copy(updatedAt = 200),
            "b" to progress("b").copy(updatedAt = 100),
            "d" to progress("d").copy(updatedAt = 100)
        )
        val incoming = listOf(
            progress("a").copy(updatedAt = 150),
            progress("b").copy(updatedAt = 300),
            progress("b").copy(updatedAt = 250),
            progress("c").copy(updatedAt = 50),
            progress("d").copy(updatedAt = 100)
        )
        val merged = BackupLogic.mergeProgress(local, incoming)
        assertEquals(setOf("b", "c"), merged.map { it.key }.toSet())
        assertEquals(300L, merged.first { it.key == "b" }.updatedAt)
    }

    @Test
    fun mergeTakesOnlyNewerOrNewWatchlistTitles() {
        val local = mapOf(
            "m1" to watch("m1").copy(addedAt = 200)
        )
        val incoming = listOf(
            watch("m1").copy(addedAt = 150),
            watch("m2").copy(addedAt = 50)
        )
        assertEquals(
            listOf("m2"),
            BackupLogic.mergeWatchlist(local, incoming).map { it.url }
        )
    }

    @Test
    fun metadataTokensAreNotInBackup() {
        val text = BackupLogic.encode(emptyList(), emptyList(), 1L, BackupLogic.settingsOf(isTv = false, settings = Settings(
            tmdbToken = "tmdb-geheim", mdbListKey = "key-geheim",
            mdbListAccessToken = "access-geheim", mdbListRefreshToken = "refresh-geheim", mdbListExpiresAt = 123L)))
        assertFalse(text.contains("geheim"))
        assertFalse(text.contains("tmdbToken"))
        assertFalse(text.contains("mdbListAccessToken"))
    }

    @Test
    fun importWaitsUntilProgressAndWatchlistAreLoaded() = runBlocking {
        val progressLoaded = MutableStateFlow(false)
        val watchLoaded = MutableStateFlow(false)
        var merged = false
        val job = launch {
            BackupLogic.afterLoaded(progressLoaded, watchLoaded) { merged = true }
        }
        yield()
        assertFalse(merged)
        progressLoaded.value = true
        yield()
        assertFalse(merged)
        watchLoaded.value = true
        job.join()
        assertTrue(merged)
    }

    @Test
    fun importStopsWaitingWhenListsNeverLoad() = runBlocking {
        val never = MutableStateFlow(false)
        val result = BackupLogic.afterLoaded(never, never, timeoutMs = 50L) { "fertig" }
        assertNull(result)
    }

    @Test
    fun importIsNotStoppedByTheLoadTimeout() = runBlocking {
        val loaded = MutableStateFlow(true)
        val result = BackupLogic.afterLoaded(loaded, loaded, timeoutMs = 20L) {
            delay(120)
            "fertig"
        }
        assertEquals("fertig", result)
    }

    @Test
    fun fileNameHasTheDay() {
        val name = BackupLogic.fileName(0L)
        assertTrue(name.startsWith("nova-sicherung-"))
        assertTrue(name.endsWith(".json"))
        assertTrue(name.length > "nova-sicherung-.json".length)
    }

    @Test
    fun externalDiscoverSwitchesDefaultsAndTravelWithBackup() {
        assertFalse(Settings().externalRecommendationsEnabled)
        assertFalse(Settings().externalTrailersEnabled)
        assertFalse(Settings().ratingsInTilesEnabled)
        assertFalse(Settings().ageRatingsInTilesEnabled)
        val backupSettings = BackupLogic.settingsOf(
            Settings(
                externalRecommendationsEnabled = true,
                externalTrailersEnabled = true,
                ratingsInTilesEnabled = true,
                ageRatingsInTilesEnabled = true
            ),
            isTv = false
        )
        assertEquals(true, backupSettings.externalRecommendationsEnabled)
        assertEquals(true, backupSettings.externalTrailersEnabled)
        assertEquals(true, backupSettings.ratingsInTilesEnabled)
        assertEquals(true, backupSettings.ageRatingsInTilesEnabled)
        val text = BackupLogic.encode(emptyList(), emptyList(), 1L, backupSettings)
        assertEquals(backupSettings, BackupLogic.parse(text)!!.settings)
        assertNull(BackupSettings().externalRecommendationsEnabled)
        assertNull(BackupSettings().externalTrailersEnabled)
        assertNull(BackupSettings().ratingsInTilesEnabled)
        assertNull(BackupSettings().ageRatingsInTilesEnabled)
    }
}
