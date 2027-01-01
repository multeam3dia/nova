package de.nova.player

import de.nova.player.core.HttpError
import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.core.SourceId
import de.nova.player.source.AniworldSource
import de.nova.player.source.FilmoSource
import de.nova.player.source.SerienstreamSource
import de.nova.player.source.SeriesAnimeFilter
import de.nova.player.source.Trailers

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Runs the real parsers against pages that were saved from the live sites.
 * A site change shows up here as a failing test instead of an empty screen.
 */
class SourceParsingTest {

    @Before
    fun setUp() {
        SeriesAnimeFilter.clear()
        Net.transport = { url -> page(url) }
    }

    @After
    fun tearDown() {
        Net.transport = null
        SeriesAnimeFilter.clear()
    }

    private fun page(url: String): String {
        val name = when {
            url == "https://aniworld.to" || url == "https://aniworld.to/" -> "aniworld_home.html"
            url == "https://serienstream.to" || url == "https://serienstream.to/" -> "st_home.html"
            url == "https://aniworld.to/suche" -> "aniworld_genres.html"
            url.contains("aniworld.to/suche") && url.contains("kishimoto") -> "aniworld_search_people.html"
            url.contains("aniworld.to/suche") -> "aniworld_search.html"
            url.contains("aniworld.to/schauspieler/") ||
                url.contains("aniworld.to/regisseur/") ||
                url.contains("aniworld.to/produzent/") -> "aniworld_person.html"
            url.contains("aniworld.to/beliebte-animes") -> "aniworld_popular.html"
            url.contains("aniworld.to/animes") -> "aniworld_catalog.html"
            url.contains("aniworld.to") && url.contains("/episode-") -> "aniworld_episode.html"
            url.contains("aniworld.to") && url.contains("/staffel-") -> "aniworld_series.html"
            url == "https://aniworld.to/anime/viele-genres" -> "aniworld_many_genres.html"
            url.contains("aniworld.to/anime/") -> "aniworld_series.html"
            url.contains("aniworld.to/genre/") -> "aniworld_popular.html"

            url.contains("serienstream.to/suche") -> "st_search.html"
            url.contains("serienstream.to/schauspieler/") ||
                url.contains("serienstream.to/regisseur/") ||
                url.contains("serienstream.to/produzent/") -> "st_person.html"
            url.contains("serienstream.to/beliebte-serien") -> "st_popular.html"
            url.contains("serienstream.to/serien?by=genre") -> "st_genre_anime.html"
            url.contains("serienstream.to/serien") -> "st_catalog.html"
            url.contains("/episode-") -> "st_episode.html"
            url.contains("/staffel-") -> "st_season.html"
            url.contains("serienstream.to/serie/") -> "st_series.html"
            url.contains("serienstream.to/genre/") -> "st_genre.html"

            url.contains("filmo.to/popular") -> "fi_popular.html"
            url.contains("filmo.to/collections/") -> "fi_popular.html"
            url.contains("filmo.to/search") -> "fi_search.html"
            url.contains("filmo.to/people/") -> "fi_person.html"
            url.contains("filmo.to/movies?page") -> "fi_catalog.html"
            url.contains("filmo.to/movies/") -> "fi_movie.html"
            url == "https://filmo.to/genres" -> "fi_genres.html"
            url.contains("filmo.to/genres") -> "fi_popular.html"

            else -> throw IllegalArgumentException("No fixture for $url")
        }
        return checkNotNull(javaClass.classLoader?.getResourceAsStream("fixtures/$name")) {
            "missing fixture $name"
        }.bufferedReader().use { it.readText() }
    }

    @Test
    fun detailsCarrySourceImdbId() = runBlocking {
        assertEquals("tt21209876", AniworldSource().details("https://aniworld.to/anime/solo-leveling").imdbId)
        assertEquals("tt5753856", SerienstreamSource().details("https://serienstream.to/serie/dark").imdbId)
        assertNull(FilmoSource().details("https://filmo.to/movies/bad-day").imdbId)
    }

    @Test
    fun detailsCarryTrailerLinks() = runBlocking {
        assertEquals(
            "https://www.youtube.com/watch?v=L6intOXRodo",
            SerienstreamSource().details("https://serienstream.to/serie/dark").trailerUrl
        )
        assertEquals(
            "https://www.youtube.com/watch?v=zHSYXDLH4io",
            FilmoSource().details("https://filmo.to/movies/bad-day").trailerUrl
        )
        // The anime page only offers its official site as the trailer link.
        assertEquals(
            "https://sololeveling-anime.net",
            AniworldSource().details("https://aniworld.to/anime/solo-leveling").trailerUrl
        )
    }

    @Test
    fun trailerLinksBecomeYouTubeWatchLinks() {
        assertEquals(
            "https://www.youtube.com/watch?v=79oqWomZ6x4",
            Trailers.normalize("https://youtu.be/79oqWomZ6x4")
        )
        assertEquals(
            "https://www.youtube.com/watch?v=79oqWomZ6x4",
            Trailers.normalize("https://www.youtube.com/embed/79oqWomZ6x4?rel=0")
        )
        assertEquals(
            "https://www.youtube.com/watch?v=79oqWomZ6x4",
            Trailers.normalize(
                "https://www.google.com/url?sa=t&amp;url=" +
                    "https%3A%2F%2Fwww.youtube.com%2Fwatch%3Fv%3D79oqWomZ6x4"
            )
        )
        assertNull(Trailers.normalize("https://example.test/seite"))
        assertNull(Trailers.normalize(""))
        assertEquals("https://example.test/seite", Trailers.webLink("https://example.test/seite"))
        assertNull(Trailers.webLink("javascript:alert(1)"))
        assertEquals("https://vimeo.com/123456789", Trailers.normalize("https://player.vimeo.com/video/123456789"))
        assertEquals(
            "https://www.dailymotion.com/video/x8abc12",
            Trailers.normalize("https://www.dailymotion.com/embed/video/x8abc12")
        )
        assertTrue(Trailers.isVideo("https://vimeo.com/123456789"))
    }

    @Test
    fun trailerPageYieldsEmbeddedVideo() = runBlocking {
        assertEquals(
            "https://www.youtube.com/watch?v=79oqWomZ6x4",
            Trailers.videoFromPage(
                """<iframe src="https://www.youtube.com/embed/79oqWomZ6x4?rel=0"></iframe>""",
                "https://example.test/"
            )
        )
        // Official anime pages put bare video IDs in data fields.
        assertEquals(
            "https://www.youtube.com/watch?v=h1HT6Yujdh0",
            Trailers.videoFromPage(
                """<a class="js-movieThumb" data-ytid="h1HT6Yujdh0"></a>""",
                "https://sololeveling-anime.net/"
            )
        )
        assertEquals(
            "https://www.youtube.com/watch?v=e1Km0FqUZl0",
            Trailers.videoFromPage(
                """<script>const modalOption = { modalYoutubeID: "e1Km0FqUZl0", bgYoutubeID: "" };</script>""",
                "https://official.example/"
            )
        )
        assertEquals(
            "https://www.youtube.com/watch?v=zhjpTiaaC8U",
            Trailers.videoFromPage(
                """<div class="p-home-movie__player-ground js-Youtube" data-id="zhjpTiaaC8U"></div>""",
                "https://official.example/"
            )
        )
        assertEquals(
            "https://www.youtube.com/watch?v=zRvOQb5Vic8",
            Trailers.videoFromPage(
                """<iframe data-modal-iframe-src="https://www.youtube.com/embed/zRvOQb5Vic8?autoplay=1"></iframe>""",
                "https://official.example/"
            )
        )
        assertNull(
            Trailers.videoFromPage(
                """<div id="player" data-id="zhjpTiaaC8U"></div>""",
                "https://official.example/"
            )
        )
        assertEquals(
            "https://vimeo.com/123456789",
            Trailers.videoFromPage(
                """<iframe src="https://player.vimeo.com/video/123456789"></iframe>""",
                "https://example.test/"
            )
        )
        assertEquals(
            "https://www.dailymotion.com/video/x8abc12",
            Trailers.videoFromPage(
                """<iframe src="https://www.dailymotion.com/embed/video/x8abc12"></iframe>""",
                "https://example.test/"
            )
        )
        assertEquals(
            "https://example.test/media/trailer.mp4",
            Trailers.videoFromPage(
                """<video><source src="/media/trailer.mp4"></video>""",
                "https://example.test/"
            )
        )
        assertNull(
            Trailers.videoFromPage(
                "<html><body>Kein Video</body></html>",
                "https://example.test/"
            )
        )
    }

    @Test
    fun trailerPageIsResolvedThroughTheEmbeddedVideo() = runBlocking {
        Net.transport = { url ->
            if (url == "https://sololeveling-anime.net") {
                """<a class="js-movieThumb" data-ytid="h1HT6Yujdh0"></a>"""
            } else page(url)
        }
        assertEquals(
            "https://www.youtube.com/watch?v=h1HT6Yujdh0",
            Trailers.resolve(
                "https://sololeveling-anime.net",
                referer = "https://aniworld.to/anime/solo-leveling"
            )
        )
        // Direct video links need no page request.
        assertEquals("https://www.youtube.com/watch?v=79oqWomZ6x4", Trailers.resolve("https://youtu.be/79oqWomZ6x4"))
        assertEquals("https://vimeo.com/123456789", Trailers.resolve("https://vimeo.com/123456789"))
        // A blocked or failing official page reports the error, so the caller
        // can use an external trailer or open the page only as fallback.
        Net.transport = { _ -> throw HttpError(403, "https://sololeveling-anime.net") }
        try {
            Trailers.resolve(
                "https://sololeveling-anime.net",
                referer = "https://aniworld.to/anime/solo-leveling"
            )
            throw AssertionError("Fehler erwartet")
        } catch (expected: HttpError) {
            assertEquals(403, expected.code)
        }
        Net.transport = { _ -> "<html><body>Kein Video</body></html>" }
        assertNull(
            Trailers.resolve(
                "https://sololeveling-anime.net",
                referer = "https://aniworld.to/anime/solo-leveling"
            )
        )
        Net.transport = { url -> page(url) }
    }

    @Test
    fun titleUrlStripsSeasonEpisodeAndFilmSuffix() {
        assertEquals(
            "https://aniworld.to/anime/solo-leveling",
            AniworldSource().titleUrl("https://aniworld.to/anime/solo-leveling/staffel-1/episode-1")
        )
        assertEquals(
            "https://aniworld.to/anime/solo-leveling",
            AniworldSource().titleUrl("https://aniworld.to/anime/solo-leveling/filme/film-1")
        )
        assertEquals(
            "https://serienstream.to/serie/dark",
            SerienstreamSource().titleUrl("https://serienstream.to/serie/dark/staffel-1/episode-1")
        )
        assertEquals(
            "https://filmo.to/movies/bad-day",
            FilmoSource().titleUrl("https://filmo.to/movies/bad-day")
        )
    }

    @Test
    fun aniworldPopularHasTitlesAndPosters() = runBlocking {
        val cards = AniworldSource().popular()
        assertTrue("popular list is empty", cards.size > 10)
        val first = cards.first()
        assertTrue("title blank", first.title.isNotBlank())
        assertTrue("poster missing: ${first.poster}", first.poster?.startsWith("http") == true)
        assertTrue("url wrong: ${first.url}", first.url.startsWith("https://aniworld.to/anime/"))
    }

    @Test
    fun aniworldSearchFindsNaruto() = runBlocking {
        val cards = AniworldSource().search("naruto")
        assertTrue("no results", cards.isNotEmpty())
        assertTrue(
            "Naruto missing in ${cards.take(5).map { it.title }}",
            cards.any { it.title.equals("Naruto", ignoreCase = true) }
        )
    }

    @Test
    fun aniworldCatalogIsTheWholeList() = runBlocking {
        val cards = AniworldSource().catalog(1)
        assertTrue("catalog too small: ${cards.size}", cards.size > 1000)
    }

    @Test
    fun aniworldDetailsAndEpisodes() = runBlocking {
        val source = AniworldSource()
        val details = source.details("https://aniworld.to/anime/solo-leveling")
        assertEquals("Solo Leveling", details.title.trim())
        // The fixture shows 2024 – 2025; the start year wins.
        assertEquals("2024", details.year)
        assertEquals(listOf("Abenteuer", "Action", "Fantasy", "Fighting-Shounen"), details.genres)
        assertEquals("FSK 16", details.ageRating)
        assertTrue("language label in genres: ${details.genres}", details.genres.none {
            it.startsWith("DUB") || it.startsWith("SUB")
        })
        assertTrue("cast missing: ${details.actors}", details.actors.contains("Taito Ban"))
        assertTrue("country missing: ${details.countries}", details.countries.contains("Japan"))
        val description = details.description.orEmpty()
        assertTrue("short meta description used: $description", !description.startsWith("Schaue "))
        assertTrue(
            "description cut off: $description",
            description.endsWith("an die Spitze der Hunter zu kämpfen.")
        )
        // The cover is the channel image, not the wide backdrop from og:image.
        assertTrue(
            "poster is not the cover: ${details.poster}",
            details.poster?.contains("/media/images/channel/") == true
        )
        assertTrue("no seasons", details.seasons.isNotEmpty())
        // Numbered seasons come first, the film list "Filme" comes last.
        assertEquals("Staffel 1", details.seasons.first().label)
        assertEquals("Filme", details.seasons.last().label)

        val season = details.seasons.first { it.number == 1 }
        val episodes = source.episodes(season.url)
        assertTrue("no episodes", episodes.isNotEmpty())
        assertEquals(1, episodes.first().number)
        assertTrue(episodes.first().url.contains("/staffel-1/episode-1"))
        // The list shows the real episode title, not only "E1".
        assertEquals("Ich bin es bereits gewohnt", episodes.first().title)
    }

    @Test
    fun aniworldDetailsKeepAllGenres() = runBlocking {
        val details = AniworldSource().details("https://aniworld.to/anime/viele-genres")
        assertEquals(
            listOf(
                "Abenteuer", "Action", "Actiondrama", "Drama",
                "Fantasy", "Fighting-Shounen", "Komödie", "Mecha"
            ),
            details.genres
        )
    }

    @Test
    fun aniworldHostersCarryLanguageAndHoster() = runBlocking {
        val hosters = AniworldSource()
            .hosters("https://aniworld.to/anime/solo-leveling/staffel-1/episode-1")
        assertTrue("no hosters", hosters.isNotEmpty())
        assertTrue("VOE missing: $hosters", hosters.any { it.name == "VOE" })
        assertTrue("language label missing", hosters.any { it.trackLabel.contains("Deutsch") })
        assertTrue("redirect link wrong", hosters.first().url.contains("/r?t="))
    }

    @Test
    fun serienstreamPopularSearchAndDetails() = runBlocking {
        val source = SerienstreamSource()
        val popular = source.popular()
        assertTrue("popular empty", popular.size > 10)
        assertTrue("poster missing", popular.first().poster?.startsWith("http") == true)

        val hits = source.search("dark")
        assertTrue("no search hits", hits.isNotEmpty())
        assertTrue(
            "no dark title in ${hits.take(5).map { it.title }}",
            hits.any { it.title.contains("dark", ignoreCase = true) }
        )

        val details = source.details("https://serienstream.to/serie/dark")
        assertEquals("Dark", details.title.trim())
        // The fixture shows 2017 – 2020; the start year wins.
        assertEquals("2017", details.year)
        assertTrue("no seasons", details.seasons.isNotEmpty())
        assertTrue("genres missing: ${details.genres}", details.genres.contains("Thriller"))
        assertTrue("director listed as genre: ${details.genres}", details.genres.none { it == "Baran bo Odar" })
        assertTrue("director missing: ${details.directors}", details.directors.contains("Baran bo Odar"))
        assertTrue("cast missing: ${details.actors}", details.actors.contains("Oliver Masucci"))
        assertTrue("country missing: ${details.countries}", details.countries.contains("Deutschland"))
        assertTrue(
            "description cut off: ${details.description}",
            details.description?.endsWith("in Verbindung stehen könnten.") == true
        )
    }

    @Test
    fun serienstreamEpisodesAndHosters() = runBlocking {
        val source = SerienstreamSource()
        val episodes = source.episodes("https://serienstream.to/serie/dark/staffel-1")
        assertTrue("no episodes", episodes.isNotEmpty())
        assertEquals(1, episodes.first().number)
        assertEquals("Geheimnisse", episodes.first().title)

        val hosters = source.hosters("https://serienstream.to/serie/dark/staffel-1/episode-1")
        assertTrue("no hosters", hosters.isNotEmpty())
        assertTrue("direct link wrong", hosters.first().url.contains("/r?t="))
    }

    @Test
    fun filmoPopularSearchAndDetails() = runBlocking {
        val source = FilmoSource()
        val popular = source.popular()
        assertTrue("popular empty", popular.size > 10)
        assertTrue("url wrong", popular.first().url.startsWith("https://filmo.to/movies/"))

        val hits = source.search("heat")
        assertTrue("no search hits", hits.isNotEmpty())

        val details = source.details("https://filmo.to/movies/bad-day")
        assertEquals("Bad Day", details.title.trim())
        assertEquals("5.7", details.rating)
        assertTrue("single flag missing", details.single)
        assertTrue("no description", !details.description.isNullOrBlank())
        assertTrue("no genres: ${details.genres}", details.genres.isNotEmpty())
        assertTrue("no year", !details.year.isNullOrBlank())
        assertTrue("director missing: ${details.directors}", details.directors.contains("Jake Szymanski"))
        assertTrue("cast missing: ${details.actors}", details.actors.contains("Cameron Diaz"))
        assertTrue("country missing: ${details.countries}", details.countries.contains("United States"))
    }

    @Test
    fun filmoSearchTitlesHaveNoGenre() = runBlocking {
        val titles = FilmoSource().search("heat").map { it.title }
        assertEquals("Kokuho - Meister des Kabuki", titles.first())
        assertTrue("Sheila missing: $titles", titles.contains("Sheila"))
        assertTrue("film list missing: $titles", titles.contains("Mr. Bill Goes to Washington"))
        val genres = listOf("Drama", "Komödie", "Krimi", "Animation", "Dokumentarfilm")
        assertTrue(
            "genre in title: $titles",
            titles.none { title -> genres.any { g -> title.startsWith("$g ") } }
        )
    }

    @Test
    fun filmoSearchReturnsPeople() = runBlocking {
        val hits = FilmoSource().searchWithPeople("heat")
        assertTrue("no movie titles", hits.cards.isNotEmpty())
        val person = hits.people.first { it.name == "Heather Burridge" }
        assertEquals("https://filmo.to/people/heather-burridge", person.url)
        assertNull(person.role)
        assertEquals(Kind.MOVIE, person.kind)
        assertEquals(SourceId.FILMO, person.source)
    }

    @Test
    fun serienstreamSearchReturnsPeople() = runBlocking {
        val hits = SerienstreamSource().searchWithPeople("dark")
        assertTrue("no series titles", hits.cards.isNotEmpty())
        val person = hits.people.first { it.name == "Darko Peric" }
        assertEquals("https://serienstream.to/schauspieler/darko-peric", person.url)
        assertEquals("Schauspieler", person.role)
        assertEquals(Kind.SERIES, person.kind)
        assertEquals(SourceId.SERIENSTREAM, person.source)
    }

    @Test
    fun serienstreamSearchDeduplicatesPeople() = runBlocking {
        val hits = SerienstreamSource().searchWithPeople("dark")
        assertEquals(1, hits.people.count { it.name == "Wendy Darke" && it.role == "Produzent" })
        val keys = hits.people.map { Triple(it.url, it.role, it.kind) }
        assertEquals(keys.size, keys.distinct().size)
    }

    @Test
    fun aniworldSearchReturnsPerson() = runBlocking {
        val hits = AniworldSource().searchWithPeople("kishimoto")
        val person = hits.people.first { it.name == "Moeka Kishimoto" }
        assertEquals("https://aniworld.to/schauspieler/moeka-kishimoto", person.url)
        assertEquals("Schauspieler", person.role)
        assertEquals(Kind.ANIME, person.kind)
        assertEquals(SourceId.ANIWORLD, person.source)
    }

    @Test
    fun personPagesReturnTitles() = runBlocking {
        val filmo = FilmoSource().personWorks("https://filmo.to/people/tom-hanks")
        assertTrue(
            "Forrest Gump missing: ${filmo.map { it.title }}",
            filmo.any { it.title == "Forrest Gump" && it.url == "https://filmo.to/movies/forrest-gump" }
        )
        val series = SerienstreamSource().personWorks("https://serienstream.to/schauspieler/darko-peric")
        assertTrue(
            "Haus des Geldes missing: ${series.map { it.title }}",
            series.any { it.title == "Haus des Geldes" && it.url == "https://serienstream.to/serie/haus-des-geldes" }
        )
        val anime = AniworldSource().personWorks("https://aniworld.to/schauspieler/moeka-kishimoto")
        assertTrue(
            "Anime missing: ${anime.map { it.title }}",
            anime.any { it.title == "How a Realist Hero Rebuilt the Kingdom" }
        )
    }

    @Test
    fun serienstreamPersonWorksFilterAnime() = runBlocking {
        SeriesAnimeFilter.clear()
        Net.transport = { url ->
            when {
                url.contains("serienstream.to/schauspieler/") -> """
                    <a href="/serie/attack-on-titan"><img alt="Attack on Titan" src="https://x/a.jpg"></a>
                    <a href="/serie/dark"><img alt="Dark" src="https://x/d.jpg"></a>
                """.trimIndent()
                else -> page(url)
            }
        }
        try {
            val works = SerienstreamSource().personWorks("https://serienstream.to/schauspieler/test")
            assertEquals(listOf("Dark"), works.map { it.title })
        } finally {
            Net.transport = { url -> page(url) }
            SeriesAnimeFilter.clear()
        }
    }

    @Test
    fun serienstreamPeopleIgnoreLinksOutsidePeoplePaths() = runBlocking {
        Net.transport = { url ->
            if (url.contains("serienstream.to/suche")) {
                """
                    <div class="search-section search-section--people">
                      <a href="/serie/keine-person">Keine Person <small>(Schauspieler)</small></a>
                      <a href="/schauspieler/darko-peric">Darko Peric <small>(Schauspieler)</small></a>
                    </div>
                """.trimIndent()
            } else ""
        }
        try {
            val people = SerienstreamSource().searchWithPeople("dark").people
            assertEquals(
                listOf("https://serienstream.to/schauspieler/darko-peric"),
                people.map { it.url }
            )
        } finally {
            Net.transport = { url -> page(url) }
        }
    }

    @Test
    fun peopleLinksAreAbsoluteAndBlankLinksDropped() = runBlocking {
        Net.transport = { url ->
            when {
                url.contains("filmo.to/search") ->
                    """<a class="search-link-results__link" href="/people/alpha">Alpha</a>""" +
                        """<a class="search-link-results__link" href="">Leer</a>"""
                url.contains("filmo.to/people/") -> ""
                else -> ""
            }
        }
        try {
            val people = FilmoSource().searchWithPeople("alpha").people
            assertEquals(listOf("https://filmo.to/people/alpha"), people.map { it.url })
        } finally {
            Net.transport = { url -> page(url) }
        }
    }

    @Test
    fun filmoHostersReadChips() = runBlocking {
        val hosters = FilmoSource().hosters("https://filmo.to/movies/bad-day")
        assertTrue("no hosters", hosters.isNotEmpty())
        assertTrue("token missing", hosters.first().url.contains("|"))
        assertTrue(
            "language missing: $hosters",
            hosters.any { it.trackLabel == "Deutsch" }
        )
    }

    @Test
    fun genresComeFromTheSites() = runBlocking {
        val aniworld = AniworldSource().genres()
        assertEquals(32, aniworld.size)
        assertTrue(aniworld.any { it.slug == "action" })
        assertTrue(aniworld.any { it.slug == "actiondrama" })
        assertTrue(aniworld.any { it.slug == "ubermassige-gewaltdarstellung" })
        assertTrue(aniworld.any { it.slug == "ger" && it.name == "Deutscher Ton" })
        assertTrue(aniworld.none { it.slug in setOf("gersub", "engsub") })
        assertTrue(AniworldSource().byGenre("ger", 1).isNotEmpty())

        val series = SerienstreamSource().genres()
        assertEquals(28, series.size)
        assertTrue(series.any { it.slug == "action" })
        assertTrue(series.any { it.slug == "k-drama" })
        assertTrue(series.any { it.slug == "true-crime" })

        val filmo = FilmoSource().genres()
        assertEquals(19, filmo.size)
        assertTrue(filmo.any { it.slug == "adventure" })
        assertTrue(filmo.any { it.slug == "music" })
        assertTrue(filmo.any { it.slug == "tv-movie" })
    }

    @Test
    fun catalogsListTitlesWithoutPosters() = runBlocking {
        val anime = AniworldSource().catalog(1)
        assertTrue("anime catalog empty", anime.size > 1000)
        assertTrue(anime.any { it.title.contains("Solo Leveling", ignoreCase = true) })

        val series = SerienstreamSource().catalog(1)
        assertTrue("series catalog empty", series.size > 1000)
        assertTrue(series.any { it.title.equals("Dark", ignoreCase = true) })
        assertTrue(
            "anime duplicate in series",
            series.none { it.title.equals("Attack on Titan", ignoreCase = true) }
        )

        val movies = FilmoSource().catalog(1)
        assertTrue("movie catalog empty", movies.size > 10)
    }

    @Test
    fun seriesPopularHasGenreGroupsWithMorePages() = runBlocking {
        val source = SerienstreamSource()
        val rows = source.popularRows()
        assertTrue("only ${rows.map { it.name }}", rows.size > 10)
        val action = rows.first { it.name == "Action" }
        assertTrue("no genre link: ${action.moreUrl}", action.moreUrl?.contains("/genre/action") == true)
        assertTrue("no cards", action.cards.isNotEmpty())
        assertTrue("page 2 is empty", source.popularPage(action, 2).isNotEmpty())
    }

    @Test
    fun animePopularHasGenreGroupsWithMorePages() = runBlocking {
        val source = AniworldSource()
        val rows = source.popularRows()
        assertTrue("only ${rows.map { it.name }}", rows.size > 10)
        val action = rows.first { it.name == "Action" }
        assertTrue("no genre link: ${action.moreUrl}", action.moreUrl?.contains("/genre/action") == true)
        assertTrue("page 2 is empty", source.popularPage(action, 2).isNotEmpty())
    }

    @Test
    fun moviePopularGroupsHaveMorePages() = runBlocking {
        val source = FilmoSource()
        val rows = source.popularRows()
        assertTrue("no groups", rows.size > 3)
        assertTrue(
            "no collection link: ${rows.map { it.moreUrl }}",
            rows.all { it.moreUrl?.contains("/collections/") == true }
        )
        assertTrue("page 2 is empty", source.popularPage(rows.first(), 2).isNotEmpty())
    }
}
