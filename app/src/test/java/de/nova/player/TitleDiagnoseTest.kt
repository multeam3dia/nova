package de.nova.player

import de.nova.player.core.Card
import de.nova.player.core.Details
import de.nova.player.core.Episode
import de.nova.player.core.Kind
import de.nova.player.core.Season
import de.nova.player.core.SourceId
import de.nova.player.data.DetailLogGate
import de.nova.player.data.TitleDiagnose
import de.nova.player.metadata.ExternalIds
import de.nova.player.metadata.MetadataOrigin
import de.nova.player.metadata.MetadataStatus
import de.nova.player.metadata.TitleMetadata
import de.nova.player.player.PlaybackStartTiming
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TitleDiagnoseTest {

    private fun meta() = TitleMetadata(
        key = "https://serienstream.to/serie/shangri-la-frontier",
        title = "Shangri-La Frontier: Kusogee Hunter, Kamige ni Idoman to Su",
        year = 2023,
        kind = Kind.ANIME,
        source = SourceId.SERIENSTREAM,
        sourceImdb = "tt2870648",
        ids = ExternalIds(imdb = "tt2870648", tmdb = 210011, tvdb = 421000, mal = 54898),
        status = MetadataStatus.CONFIRMED,
        origin = MetadataOrigin.MDBLIST,
        checkedAt = 1000L,
        note = "matched"
    )

    @Test
    fun firstPictureLineShowsTimeBufferingAndWhetherTheProviderWasRemembered() {
        val timing = PlaybackStartTiming(toFirstPictureMs = 2_450L, bufferedMs = 800L)
        val remembered = TitleDiagnose.firstPictureLine("VOE", timing, remembered = true)
        assertTrue(remembered.contains("Hoster=VOE"))
        assertTrue(remembered.contains("Zeit=2450 ms"))
        assertTrue(remembered.contains("Puffer=800 ms"))
        assertTrue(remembered.contains("gemerkt=ja"))
        val skipped = TitleDiagnose.firstPictureLine("", timing, remembered = false)
        assertTrue(skipped.contains("Hoster=unbekannt"))
        assertTrue(skipped.contains("gemerkt=nein"))
        val forgotten = TitleDiagnose.firstPictureLine(
            "VOE",
            timing,
            remembered = false,
            forgotten = true
        )
        assertTrue(forgotten.contains("gemerkt=entfernt"))
    }

    @Test
    fun detailsLineShowsSourceImdbAndMetadataIds() {
        val details = Details(
            title = "Shangri-La Frontier: Kusogee Hunter, Kamige ni Idoman to Su",
            url = "https://serienstream.to/serie/shangri-la-frontier",
            source = SourceId.SERIENSTREAM,
            kind = Kind.ANIME,
            year = "2023",
            imdbId = "tt2870648",
            seasons = listOf(
                Season("Staffel 1", "https://serienstream.to/serie/x/staffel-1", 1),
                Season("Staffel 2", "https://serienstream.to/serie/x/staffel-2", 2)
            )
        )
        val line = TitleDiagnose.detailsLine(
            details, Kind.ANIME, SourceId.SERIENSTREAM, cached = false, meta = meta()
        )
        assertTrue(line.contains("Quell-IMDb=tt2870648"))
        assertTrue(line.contains("Staffeln=[1,2]"))
        assertTrue(
            line.contains(
                "Metadaten: Status=CONFIRMED, Herkunft=MDBLIST, Notiz=matched, " +
                    "IDs: IMDb=tt2870648, TMDB=210011, TVDB=421000, MAL=54898"
            )
        )
        assertTrue(line.contains("Serien-Migration"))
        assertTrue(line.contains("Cache=nein"))
    }

    @Test
    fun detailsLineShowsMissingImdbAndMetadataAndEpisodesShowIds() {
        val details = Details(
            title = "Titel",
            url = "https://aniworld.to/anime/titel",
            source = SourceId.ANIWORLD,
            kind = Kind.ANIME,
            year = "2023",
            imdbId = null
        )
        val detailsLine = TitleDiagnose.detailsLine(
            details, Kind.ANIME, SourceId.ANIWORLD, cached = true, meta = null
        )
        assertTrue(detailsLine.contains("Quell-IMDb=keine"))
        assertTrue(detailsLine.contains("Metadaten: fehlt"))
        assertTrue(detailsLine.contains("Cache=ja"))

        val season = Season("Staffel 1", "https://aniworld.to/anime/titel/staffel-1", 1)
        val episodes = listOf(
            Episode("Folge 1", "https://aniworld.to/anime/titel/staffel-1/episode-1", 1, 1),
            Episode("Folge 25", "https://aniworld.to/anime/titel/staffel-1/episode-25", 25, 1)
        )
        val episodesLine = TitleDiagnose.episodesLine(
            details, Kind.ANIME, SourceId.ANIWORLD, season, episodes, cached = false, meta = meta()
        )
        assertTrue(episodesLine.contains("Quell-IMDb=keine"))
        assertTrue(episodesLine.contains("Metadaten-IDs: IMDb=tt2870648"))
        assertTrue(episodesLine.contains("Folgen=2, Erste=1, Letzte=25"))
    }

    @Test
    fun cardListShowsSlugAndCutsLongLists() {
        val cards = (1..25).map {
            Card(
                title = "Titel $it",
                url = "https://aniworld.to/anime/titel-$it",
                source = SourceId.ANIWORLD,
                kind = Kind.ANIME
            )
        }
        val text = TitleDiagnose.cardList(cards)
        assertTrue(text.contains("\"Titel 1\" [ANIME/Animequelle] titel-1"))
        assertTrue(text.contains("… und 5 weitere"))
        assertFalse(text.contains("titel-21"))
        assertFalse(text.contains("https://"))
    }

    @Test
    fun detailLogGateLogsTitleAndSeasonOnlyOncePerVisit() {
        val url = "https://aniworld.to/anime/titel"
        val season1 = "$url/staffel-1"
        val season2 = "$url/staffel-2"
        val gate = DetailLogGate()
        assertTrue(gate.takeDetails(url))
        assertTrue(gate.takeEpisodes(season1))
        // A recomposition or a second load in the same visit writes no second line.
        assertFalse(gate.takeDetails(url))
        assertFalse(gate.takeEpisodes(season1))
        assertTrue(gate.takeEpisodes(season2))

        // Coming back from the player restores the visit from the saved state.
        val restored = DetailLogGate(gate.detailsUrl, gate.savedSeasons())
        assertFalse(restored.takeDetails(url))
        assertFalse(restored.takeEpisodes(season1))
        assertFalse(restored.takeEpisodes(season2))
        assertTrue(restored.takeEpisodes("$url/staffel-3"))

        // A new visit of another title logs again.
        assertTrue(restored.takeDetails("https://aniworld.to/anime/anderer"))
        assertTrue(DetailLogGate().takeDetails(url))
    }
}
