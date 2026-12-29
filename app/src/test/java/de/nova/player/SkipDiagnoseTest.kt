package de.nova.player

import de.nova.player.core.Hoster
import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import de.nova.player.metadata.ExternalIds
import de.nova.player.metadata.MappedMalEpisode
import de.nova.player.metadata.MetadataOrigin
import de.nova.player.metadata.MetadataStatus
import de.nova.player.metadata.ServiceEpisode
import de.nova.player.metadata.TitleMetadata
import de.nova.player.skip.SkipAttempt
import de.nova.player.skip.SkipDiagnose
import de.nova.player.skip.SkipResult
import de.nova.player.skip.SkipStamp
import de.nova.player.skip.SkipType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SkipDiagnoseTest {

    private fun meta(kind: Kind = Kind.ANIME, source: SourceId = SourceId.ANIWORLD) = TitleMetadata(
        key = "key",
        title = "Detektiv Conan",
        year = 1996,
        kind = kind,
        source = source,
        sourceImdb = "tt0131179",
        ids = ExternalIds(
            imdb = "tt0131179",
            tmdb = 30983,
            tvdb = 72454,
            mal = 235,
            trakt = 1234,
            mdblist = "mdblist-1"
        ),
        status = MetadataStatus.CONFIRMED,
        origin = MetadataOrigin.TMDB,
        checkedAt = 1000,
        note = "matched",
        band = de.nova.player.metadata.ConfidenceBand.HIGH,
        margin = 0.5,
        evidence = listOf("imdb", "year")
    )

    private fun context(
        meta: TitleMetadata? = meta(),
        mapped: MappedMalEpisode? = MappedMalEpisode(235, 46, 46, 2, 17, false),
        source: SourceId = SourceId.ANIWORLD
    ) = SkipDiagnose.Context(
        title = "Detektiv Conan",
        year = 1996,
        kind = Kind.ANIME,
        source = source,
        season = 2,
        episode = 17,
        absoluteEpisode = 46,
        durationMs = 1_400_000,
        meta = meta,
        mapped = mapped,
        tmdb = ServiceEpisode(1, 46),
        tvdb = ServiceEpisode(2, 18)
    )

    @Test
    fun lineShowsTitleIdsOriginMappingAttemptsAndTimes() {
        val mapped = MappedMalEpisode(25777, 3, 28, 2, 4, true)
        val result = SkipResult(
            listOf(SkipStamp(SkipType.OPENING, 0, 1000)),
            "AniSkip",
            cached = false,
            attempts = listOf(
                SkipAttempt("AniSkip", count = 1)
            )
        )
        val line = SkipDiagnose.line(context(mapped = mapped), result)
        assertTrue(line.contains("Titel=\"Detektiv Conan\" (1996), Art=ANIME, Quelle=Animequelle, S2/E17"))
        assertTrue(line.contains("IDs: IMDb=tt0131179, TMDB=30983, TVDB=72454, MAL=235, Trakt=1234, MDBList=mdblist-1"))
        assertTrue(line.contains("Metadaten: Status=CONFIRMED, Herkunft=TMDB, Notiz=matched, Band=HIGH"))
        assertTrue(line.contains("Anime-Herkunft: Animequelle (Anime-Katalog, keine Serien-Migration)"))
        assertTrue(line.contains("Dauer=1400,0s"))
        assertTrue(line.contains("Zuordnung: MAL 25777, Folge 3 (S2/E4, absolut 28, Regel=ja)"))
        assertTrue(line.contains("TheIntroDB: S1/E46; IntroDB: S2/E18"))
        assertTrue(line.contains("Versuche: AniSkip=1; Zeiten: AniSkip [OPENING 0,0–1,0s]"))
    }

    @Test
    fun lineShowsSerienMigrationAndProviderErrors() {
        val sourceMeta = meta(source = SourceId.SERIENSTREAM)
        val result = SkipResult(
            listOf(SkipStamp(SkipType.INTRO, 0, 1000)),
            "TheIntroDB",
            cached = false,
            attempts = listOf(
                SkipAttempt("AniSkip", error = "HttpError: 404"),
                SkipAttempt("TheIntroDB", count = 1)
            )
        )
        val line = SkipDiagnose.line(context(meta = sourceMeta, source = SourceId.SERIENSTREAM), result)
        assertTrue(line.contains("Quelle=Serienquelle"))
        assertTrue(line.contains("Anime-Herkunft: Serienquelle (Serien-Migration: aus Serien-Katalog als Anime übernommen)"))
        assertTrue(line.contains("Versuche: AniSkip=Fehler (HttpError: 404); TheIntroDB=1"))
    }

    @Test
    fun lineShowsCacheAndMissingMetadata() {
        val result = SkipResult(
            listOf(SkipStamp(SkipType.INTRO, 0, 1000)),
            "TheIntroDB",
            cached = true
        )
        val line = SkipDiagnose.line(
            SkipDiagnose.Context("X", null, Kind.SERIES, SourceId.SERIENSTREAM, 1, 2),
            result
        )
        assertTrue(line.contains("IDs: keine; Metadaten: Status=fehlt, Herkunft=fehlt, Notiz=-"))
        assertTrue(line.contains("Anime-Herkunft: nicht zutreffend"))
        assertTrue(line.contains("Versuche: nicht gefragt (Cache); Zeiten: TheIntroDB (Cache)"))
    }

    @Test
    fun timeoutLineKeepsContextAndMapping() {
        val line = SkipDiagnose.timeoutLine(context())
        assertTrue(line.contains("Titel=\"Detektiv Conan\" (1996)"))
        assertTrue(line.contains("Zuordnung: MAL 235, Folge 46 (S2/E17, absolut 46, Regel=nein)"))
        assertTrue(line.contains("Versuche: abgebrochen nach 20 s; Zeiten: Zeitüberschreitung"))
    }

    @Test
    fun lineShowsNoTimes() {
        val result = SkipResult(
            emptyList(), null, cached = false,
            attempts = listOf(
                SkipAttempt("AniSkip", count = 0),
                SkipAttempt("TheIntroDB", error = "HttpError: 404")
            )
        )
        val line = SkipDiagnose.line(context(mapped = null), result)
        assertTrue(line.contains("Zuordnung: keine MAL-Zuordnung, absolut 46"))
        assertTrue(line.contains("Versuche: AniSkip=0; TheIntroDB=Fehler (HttpError: 404); Zeiten: keine [keine]"))
    }

    @Test
    fun playerLineHasIdsOriginAndHosterDetails() {
        val line = de.nova.player.data.TitleDiagnose.playerLine(
            "Fallback", 1996, Kind.ANIME, SourceId.SERIENSTREAM, 2, 17,
            "Vido", "Deutsch", fallback = true, failures = listOf("Luluvdo: HttpError"),
            meta = meta(source = SourceId.SERIENSTREAM)
        )
        assertTrue(line.contains("Titel=\"Detektiv Conan\" (1996), Art=ANIME, Quelle=Serienquelle, S2/E17"))
        assertTrue(line.contains("IDs: IMDb=tt0131179, TMDB=30983, TVDB=72454, MAL=235"))
        assertTrue(line.contains("Metadaten: Status=CONFIRMED, Herkunft=TMDB, Notiz=matched"))
        assertTrue(line.contains("Anime-Herkunft: Serienquelle (Serien-Migration: aus Serien-Katalog als Anime übernommen)"))
        assertTrue(line.contains("Hoster=Vido, Spur=\"Deutsch\", Fallback=ja"))
        assertTrue(line.contains("Fehlversuche=Luluvdo: HttpError"))
    }

    @Test
    fun hosterLinesShowOrderPreferenceAndFailures() {
        val hosters = listOf(
            Hoster("VOE", "Deutsch · Synchron", "https://aniworld.to/r?t=a"),
            Hoster("Doodstream", "Deutsch · Synchron", "https://aniworld.to/r?t=b"),
            Hoster("VOE", "Englisch · Untertitel", "https://aniworld.to/r?t=c")
        )
        val choice = de.nova.player.data.TitleDiagnose.hosterChoiceLine(
            hosters, listOf(hosters[1], hosters[2]), "Doodstream", "Englisch", fallback = false
        )
        assertTrue(choice.contains("bevorzugt=Doodstream"))
        assertTrue(choice.contains("Spur=\"Englisch\""))
        assertTrue(choice.contains("Fallback=nein"))
        assertTrue(choice.contains("Seite=[VOE (Deutsch · Synchron); Doodstream (Deutsch · Synchron); VOE (Englisch · Untertitel)]"))
        assertTrue(choice.contains("Reihenfolge=[Doodstream, VOE]"))
        assertTrue(!choice.contains("aniworld.to"))
        val ready = de.nova.player.data.TitleDiagnose.hosterReadyLine(
            "VOE", "Englisch · Untertitel", "Doodstream", "Englisch", fallback = false,
            failures = listOf("Doodstream: IllegalStateException: Kein Stream gefunden.")
        )
        assertTrue(ready.contains("Hoster=VOE (Englisch · Untertitel)"))
        assertTrue(ready.contains("bevorzugt=Doodstream"))
        assertTrue(ready.contains("Fehlversuche=Doodstream: IllegalStateException: Kein Stream gefunden."))
    }

    @Test
    fun metadataLineHasAllIdsAndOrigin() {
        val line = de.nova.player.data.TitleDiagnose.metadataLine(
            meta(), "Fallback", 1996, Kind.ANIME, SourceId.ANIWORLD, 2, 17
        )
        assertTrue(line.contains("Titel=\"Detektiv Conan\" (1996)"))
        assertTrue(line.contains("IDs: IMDb=tt0131179, TMDB=30983, TVDB=72454, MAL=235, Trakt=1234, MDBList=mdblist-1"))
        assertTrue(line.contains("Notiz=matched"))
        assertTrue(line.contains("Anime-Herkunft: Animequelle (Anime-Katalog, keine Serien-Migration)"))
    }
}
