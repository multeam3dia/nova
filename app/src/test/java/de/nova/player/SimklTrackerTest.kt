package de.nova.player

import de.nova.player.core.HttpError
import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.core.SourceId
import de.nova.player.metadata.ServiceEpisode
import de.nova.player.tracking.MediaKey
import de.nova.player.tracking.PlaybackSignal
import de.nova.player.tracking.PushCommand
import de.nova.player.tracking.PushStatus
import de.nova.player.tracking.RemoteRef
import de.nova.player.tracking.SimklTracker
import de.nova.player.tracking.TrackKind
import de.nova.player.tracking.TrackerAuth
import de.nova.player.tracking.TrackingApiException
import de.nova.player.tracking.TrackingIds
import de.nova.player.tracking.TrackingTitle
import de.nova.player.tracking.WatchStatus
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SimklTrackerTest {
    private val tracker = SimklTracker("cid", appVersion = "1.0", now = { 10L })
    private val auth = TrackerAuth.Bearer("token")

    @After fun resetNet() {
        Net.apiTransport = null
        Net.jsonTransport = null
    }

    @Test fun everyRequestCarriesClientAppAndUserAgent() = runBlocking {
        val seen = mutableListOf<Pair<String, Map<String, String>>>()
        Net.apiTransport = { url, headers, _ ->
            seen += url to headers
            when {
                url.contains("/sync/all-items/") -> """{"movies":[],"shows":[]}"""
                else -> "[]"
            }
        }
        tracker.pull(auth)
        assertTrue(seen.isNotEmpty())
        for ((url, headers) in seen) {
            assertTrue(url.contains("client_id=cid"))
            assertTrue(url.contains("app-name=Nova"))
            assertTrue(url.contains("app-version=1.0"))
            assertEquals("Nova/1.0", headers["User-Agent"])
            assertEquals("Bearer token", headers["Authorization"])
        }
    }

    @Test fun statusAloneDoesNotMarkEpisodesAndAnimeUsesFlatAbsoluteNumbers() = runBlocking {
        Net.apiTransport = { url, _, _ ->
            when {
                url.contains("/sync/all-items/movies") -> """{"movies":[{"title":"Film","ids":{"imdb":"tt1","tmdb":1},"status":"completed"}]}"""
                url.contains("/sync/all-items/shows") -> """{"shows":[{"title":"Serie","ids":{"tvdb":22},"status":"completed","seasons":[{"number":1,"episodes":[{"number":1},{"number":2,"watched_at":"2026-01-02T00:00:00Z"}]}]}]}"""
                url.contains("/sync/all-items/anime") -> """{"anime":[{"title":"Anime","ids":{"mal":16498},"episodes":[{"number":3,"watched_at":"2026-01-03T00:00:00Z"}]}]}"""
                url.contains("/sync/playback") -> "[]"
                else -> error("unerwartet: $url")
            }
        }
        val snapshot = tracker.pull(auth)
        assertEquals(setOf(MediaKey.MOVIE), snapshot.items.first { it.ids.imdb == "tt1" }.watched)
        assertEquals(setOf(MediaKey(1, 2)), snapshot.items.first { it.ids.tvdb == 22 }.watched)
        val anime = snapshot.items.first { it.ids.mal == 16498 }
        assertEquals("mal:16498", anime.bucket)
        assertEquals(setOf(MediaKey(null, 3)), anime.watched)
        assertEquals(TrackKind.ANIME, anime.kind)
    }

    @Test fun animeHistoryUsesAnimeArrayAndFlatEpisodes() = runBlocking {
        var body = ""
        Net.jsonTransport = { url, _, json ->
            assertTrue(url.contains("/sync/history"))
            body = json
            "{}"
        }
        val ref = RemoteRef(TrackKind.ANIME, TrackingIds(mal = 25777), "mal:25777", "AoT", 2017)
        val out = tracker.push(auth, listOf(PushCommand.Watched(ref, MediaKey(null, 4), 10L))).single()
        assertEquals(PushStatus.OK, out.status)
        assertTrue(body.contains("\"anime\":["))
        assertTrue(body.contains("\"mal\":25777"))
        assertTrue(body.contains("\"episodes\":[{\"number\":4}]"))
        assertFalse(body.contains("\"seasons\""))
    }

    @Test fun historyNotFoundAnswerIsNotASuccessAndSendsTitleFallback() = runBlocking {
        var body = ""
        Net.jsonTransport = { _, _, json ->
            body = json
            """{"added":{"movies":0,"shows":0,"episodes":0},"not_found":{"movies":[],"shows":[{"ids":{"tvdb":22}}],"episodes":[]}}"""
        }
        val ref = RemoteRef(TrackKind.SHOW, TrackingIds(tvdb = 22), "title", "Serie", 2020)
        val missed = tracker.push(auth, listOf(PushCommand.Watched(ref, MediaKey(1, 1), 10L))).single()
        assertEquals(PushStatus.NOT_FOUND, missed.status)
        assertTrue(body.contains("\"title\":\"Serie\""))
        assertTrue(body.contains("\"year\":2020"))
        assertTrue(body.contains("\"seasons\":[{\"number\":1"))

        Net.jsonTransport = { _, _, _ ->
            """{"added":{"movies":0,"shows":1,"episodes":1},"not_found":{"movies":[],"shows":[],"episodes":[]}}"""
        }
        val ok = tracker.push(auth, listOf(PushCommand.Watched(ref, MediaKey(1, 1), 10L))).single()
        assertEquals(PushStatus.OK, ok.status)
    }

    @Test fun showScrobbleHasSeasonAndAnimeScrobbleHasNativeEpisode() = runBlocking {
        val bodies = mutableListOf<String>()
        Net.jsonTransport = { _, _, json ->
            bodies += json
            "{}"
        }
        val show = RemoteRef(TrackKind.SHOW, TrackingIds(tvdb = 22), "title", "Serie", 2020)
        val anime = RemoteRef(TrackKind.ANIME, TrackingIds(mal = 16498), "mal:16498", "Anime", 2013)
        tracker.push(
            auth,
            listOf(
                PushCommand.Playback(show, MediaKey(1, 3), PlaybackSignal.PAUSE, 40, false),
                PushCommand.Playback(anime, MediaKey(null, 4), PlaybackSignal.STOP, 100, true)
            )
        )
        assertTrue(bodies[0].contains("\"show\""))
        assertTrue(bodies[0].contains("\"episode\":{\"season\":1,\"number\":3}"))
        assertTrue(bodies[1].contains("\"anime\""))
        assertTrue(bodies[1].contains("\"episode\":{\"number\":4}"))
    }

    @Test fun http409IsSuccessAndStatusUsesAddToList() = runBlocking {
        val paths = mutableListOf<String>()
        val bodies = mutableListOf<String>()
        Net.jsonTransport = { url, _, json ->
            paths += url.substringBefore("?").substringAfter("api.simkl.com")
            bodies += json
            if (url.contains("/scrobble/stop")) throw HttpError(409, "https://api.simkl.com/scrobble/stop")
            "{}"
        }
        val ref = RemoteRef(TrackKind.MOVIE, TrackingIds(imdb = "tt1"), "title", "Film", 2020)
        assertEquals(
            PushStatus.OK,
            tracker.push(auth, listOf(PushCommand.Playback(ref, MediaKey.MOVIE, PlaybackSignal.STOP, 100, true))).single().status
        )
        assertEquals(
            PushStatus.OK,
            tracker.push(auth, listOf(PushCommand.Status(ref, WatchStatus.WATCHING))).single().status
        )
        assertTrue(paths.any { it == "/sync/add-to-list" })
        assertTrue(bodies.any { it.contains("\"to\":\"watching\"") })
    }

    @Test fun playbackDoesNotAttachAcrossKindsWithSameIds() = runBlocking {
        Net.apiTransport = { url, _, _ ->
            when {
                url.contains("/sync/all-items/movies") ->
                    """{"movies":[{"title":"Film","ids":{"imdb":"tt1","tmdb":1}}]}"""
                url.contains("/sync/all-items/shows") ->
                    """{"shows":[{"title":"Serie","ids":{"imdb":"tt1","tmdb":1,"tvdb":22}}]}"""
                url.contains("/sync/all-items/anime") -> """{"anime":[]}"""
                url.contains("/sync/playback") ->
                    """[{"movie":{"title":"Film","ids":{"imdb":"tt1","tmdb":1}},"progress":60}]"""
                else -> "[]"
            }
        }
        val snapshot = tracker.pull(auth)
        assertEquals(2, snapshot.items.size)
        val movie = snapshot.items.single { it.kind == TrackKind.MOVIE }
        val show = snapshot.items.single { it.kind == TrackKind.SHOW }
        assertEquals("Film", movie.title)
        assertEquals("Serie", show.title)
        assertEquals(60, movie.resume.single().percent)
        assertTrue(show.resume.isEmpty())
    }

    @Test fun searchUsesTvPathAndSimklIds() = runBlocking {
        Net.apiTransport = { url, headers, _ ->
            assertTrue(url.startsWith("https://api.simkl.com/search/tv?"))
            assertTrue(url.contains("q=Dexter"))
            assertTrue(url.contains("limit=10"))
            assertTrue(url.contains("extended=full"))
            assertTrue(url.contains("client_id=cid"))
            assertEquals("Bearer token", headers["Authorization"])
            assertEquals("Nova/1.0", headers["User-Agent"])
            """[{"title":"Dexter","year":2006,"ids":{"simkl_id":11121,"slug":"dexter","tmdb":"1405"}},{"title":"Ohne IDs"}]"""
        }
        val items = tracker.search(auth, "Dexter", TrackKind.SHOW)
        assertEquals(1, items.size)
        assertEquals("Dexter", items.single().title)
        assertEquals(TrackKind.SHOW, items.single().kind)
        assertEquals("title", items.single().bucket)
        assertEquals(11121, items.single().ids.simkl)
        assertEquals(1405, items.single().ids.tmdb)
        assertTrue(items.single().watched.isEmpty())
        assertTrue(items.single().resume.isEmpty())
    }

    @Test fun splitEntriesWithDifferentIdsStaySeparateAndPushOwnIds() = runBlocking {
        Net.apiTransport = { url, _, _ ->
            when {
                url.contains("/sync/all-items/movies") -> """{"movies":[]}"""
                url.contains("/sync/all-items/shows") -> """{"shows":[
                    {"show":{"title":"Split Show","year":2020,"ids":{"simkl":100,"imdb":"tt99","tmdb":10,"tvdb":99}},"seasons":[{"number":1,"episodes":[{"number":1,"watched_at":"2026-01-01T00:00:00Z"}]}]},
                    {"show":{"title":"Split Show Season 3","year":2022,"ids":{"simkl":101,"imdb":"tt100","tmdb":10,"tvdb":99}},"seasons":[{"number":3,"episodes":[{"number":1,"watched_at":"2026-01-01T00:00:00Z"}]}]}
                ]}"""
                url.contains("/sync/all-items/anime") -> """{"anime":[
                    {"show":{"title":"Anime","year":2013,"ids":{"simkl":39687,"mal":16498,"tvdb":267440}},"episodes":[{"number":1,"watched_at":"2026-01-01T00:00:00Z"}]},
                    {"show":{"title":"Anime Season 2","year":2017,"ids":{"simkl":439744,"mal":25777,"tvdb":267440}},"episodes":[{"number":1,"watched_at":"2026-01-01T00:00:00Z"}]}
                ]}"""
                else -> "[]"
            }
        }
        val snapshot = tracker.pull(auth)
        val shows = snapshot.items.filter { it.kind == TrackKind.SHOW }
        assertEquals(setOf(100, 101), shows.mapNotNull { it.ids.simkl }.toSet())
        assertEquals(setOf(1), shows.first { it.ids.simkl == 100 }.coveredSeasons)
        assertEquals(setOf(3), shows.first { it.ids.simkl == 101 }.coveredSeasons)
        val animes = snapshot.items.filter { it.kind == TrackKind.ANIME }
        assertEquals(setOf("mal:16498", "mal:25777"), animes.map { it.bucket }.toSet())
        assertEquals(setOf(39687, 439744), animes.mapNotNull { it.ids.simkl }.toSet())
        val bodies = mutableListOf<String>()
        Net.jsonTransport = { _, _, json ->
            bodies += json
            "{}"
        }
        val showRef = RemoteRef(
            TrackKind.SHOW, shows.first { it.ids.simkl == 101 }.ids,
            "title", "Split Show Season 3", 2022
        )
        val animeRef = RemoteRef(
            TrackKind.ANIME, animes.first { it.ids.simkl == 439744 }.ids,
            "mal:25777", "Anime Season 2", 2017
        )
        val outcomes = tracker.push(
            auth,
            listOf(
                PushCommand.Watched(showRef, MediaKey(3, 1), 10L),
                PushCommand.Watched(animeRef, MediaKey(null, 1), 10L)
            )
        )
        assertTrue(outcomes.all { it.status == PushStatus.OK })
        assertTrue(bodies[0].contains("\"simkl\":101"))
        assertTrue(bodies[0].contains("\"imdb\":\"tt100\""))
        assertFalse(bodies[0].contains("\"imdb\":\"tt99\""))
        assertTrue(bodies[1].contains("\"mal\":25777"))
        assertTrue(bodies[1].contains("\"simkl\":439744"))
        assertFalse(bodies[1].contains("16498"))
    }

    @Test fun animeSnapshotUsesShowWrapperAndSeasons() = runBlocking {
        Net.apiTransport = { url, _, _ ->
            when {
                url.contains("/sync/all-items/anime") ->
                    """{"anime":[{"show":{"title":"Shingeki no Kyojin Season 2","year":2017,"ids":{"simkl":439744,"mal":25777,"tmdb":"1429"}},"status":"watching","seasons":[{"number":1,"episodes":[{"number":26,"watched_at":"2026-01-02T00:00:00Z"},{"number":27}]}]}]}"""
                url.contains("/sync/playback") -> "[]"
                else -> "{}"
            }
        }
        val snapshot = tracker.pull(auth)
        val anime = snapshot.items.single()
        assertEquals("Shingeki no Kyojin Season 2", anime.title)
        assertEquals(439744, anime.ids.simkl)
        assertEquals(25777, anime.ids.mal)
        assertEquals(1429, anime.ids.tmdb)
        assertEquals("mal:25777", anime.bucket)
        assertEquals(TrackKind.ANIME, anime.kind)
        assertEquals(setOf(MediaKey(null, 26)), anime.watched)
    }

    @Test fun episodePullFallsBackToOriginalOn400() = runBlocking {
        val urls = mutableListOf<String>()
        Net.apiTransport = { url, _, _ ->
            urls += url
            when {
                url.contains("/sync/all-items/shows") && url.contains("include_all_episodes=yes") ->
                    throw HttpError(400, url)
                url.contains("/sync/all-items/shows") ->
                    """{"shows":[{"show":{"title":"Dexter","ids":{"simkl":11121}},"seasons":[{"number":1,"episodes":[{"number":1,"watched_at":"2026-01-02T00:00:00Z"}]}]}]}"""
                url.contains("/sync/playback") -> "[]"
                else -> "{}"
            }
        }
        val snapshot = tracker.pull(auth)
        assertEquals(11121, snapshot.items.single().ids.simkl)
        assertTrue(urls.any { it.contains("/sync/all-items/shows") && it.contains("include_all_episodes=yes") })
        assertTrue(urls.any { it.contains("/sync/all-items/shows") && it.contains("include_all_episodes=original") })
    }

    @Test fun animeSearchUsesSimklIdAndWritesItWhenMalIsMissing() = runBlocking {
        Net.apiTransport = { url, _, _ ->
            assertTrue(url.startsWith("https://api.simkl.com/search/anime?"))
            """[{"title":"Cowboy Bebop","year":1998,"ids":{"simkl_id":37089,"slug":"cowboy-bebop","tmdb":"30991"}}]"""
        }
        val item = tracker.search(auth, "Cowboy", TrackKind.ANIME).single()
        assertEquals(37089, item.ids.simkl)
        assertEquals("simkl:37089", item.bucket)
        assertEquals(TrackKind.ANIME, item.kind)

        var body = ""
        Net.jsonTransport = { _, _, json ->
            body = json
            "{}"
        }
        val ref = RemoteRef(TrackKind.ANIME, item.ids, item.bucket, item.title, item.year)
        val out = tracker.push(auth, listOf(PushCommand.Watched(ref, MediaKey(null, 1), 0L))).single()
        assertEquals(PushStatus.OK, out.status)
        assertTrue(body.contains("\"simkl\":37089"))
        assertTrue(body.contains("\"anime\":["))
        assertFalse(body.contains("\"mal\""))
        assertFalse(body.contains("\"tmdb\""))
    }

    @Test fun refreshTitleReadsLiveWatchedEpisodes() = runBlocking {
        var body = ""
        Net.jsonTransport = { url, _, json ->
            assertTrue(url.startsWith("https://api.simkl.com/sync/watched?"))
            assertTrue(url.contains("extended=episodes"))
            body = json
            """[{"result":true,"simkl":11121,"list":"watching","last_watched_at":"2026-01-03T00:00:00Z","seasons":[{"number":1,"episodes":[{"number":1,"watched":true,"last_watched_at":"2026-01-02T00:00:00Z"},{"number":2,"watched":false}]}]}]"""
        }
        val title = TrackingTitle(
            "/dexter", "Dexter", Kind.SERIES, SourceId.SERIENSTREAM, 2006,
            TrackingIds(imdb = "tt0773262", tmdb = 1405, tvdb = 79349), null
        )
        val item = tracker.refreshTitle(auth, title, TrackKind.SHOW)!!.item!!
        assertEquals("simkl:show:11121", item.remoteId)
        assertEquals("title", item.bucket)
        assertEquals(WatchStatus.WATCHING, item.status)
        assertEquals(setOf(MediaKey(1, 1)), item.watched)
        assertTrue(item.watchedAt.getValue(MediaKey(1, 1)) > 0L)
        assertTrue(body.contains("\"imdb\":\"tt0773262\""))
        assertTrue(body.contains("\"type\":\"show\""))
        assertTrue(body.contains("\"title\":\"Dexter\""))
    }

    @Test fun refreshTitleKeepsSimklMatchOutsideLibraryAndDropsNotFound() = runBlocking {
        var call = 0
        Net.jsonTransport = { _, _, _ ->
            call++
            when (call) {
                1 -> """[{"result":true,"simkl":439744,"list":"watching","seasons":[{"number":1,"episodes":[{"number":26,"watched":true,"last_watched_at":"2026-01-02T00:00:00Z"}]}]}]"""
                2 -> """[{"result":false,"simkl":53536,"list":null}]"""
                else -> """[{"result":"not_found"}]"""
            }
        }
        val title = TrackingTitle(
            "/aot", "AoT", Kind.ANIME, SourceId.ANIWORLD, 2013,
            TrackingIds(mal = 25777, simkl = 439744), 25777
        )
        val item = tracker.refreshTitle(auth, title, TrackKind.ANIME)!!.item!!
        assertEquals("mal:25777", item.bucket)
        assertEquals(setOf(MediaKey(null, 26)), item.watched)
        val matched = tracker.refreshTitle(auth, title, TrackKind.ANIME)!!.item!!
        assertEquals(53536, matched.ids.simkl)
        assertTrue(matched.watched.isEmpty())
        assertNull(matched.status)
        assertNull(tracker.refreshTitle(auth, title, TrackKind.ANIME)?.item)
    }

    @Test fun refreshTitleMatchesMovieByTmdbIdWithoutLibraryEntry() = runBlocking {
        var body = ""
        Net.jsonTransport = { url, _, json ->
            assertTrue(url.startsWith("https://api.simkl.com/sync/watched?"))
            body = json
            """[{"ids":{"imdb":"tt0104940","tmdb":10437},"result":false,"simkl":64032,"list":null,"last_watched_at":null}]"""
        }
        val title = TrackingTitle(
            "/filme/10437-die-muppets-weihnachtsgeschichte-stream",
            "Die Muppets Weihnachtsgeschichte", Kind.MOVIE, SourceId.HD_FILME, 1992,
            TrackingIds(imdb = "tt0104940", tmdb = 10437), null
        )
        val item = tracker.refreshTitle(auth, title, TrackKind.MOVIE)!!.item!!
        assertEquals("simkl:movie:64032", item.remoteId)
        assertEquals(TrackKind.MOVIE, item.kind)
        assertEquals(64032, item.ids.simkl)
        assertEquals(10437, item.ids.tmdb)
        assertEquals("tt0104940", item.ids.imdb)
        assertTrue(item.watched.isEmpty())
        assertNull(item.status)
        assertTrue(body.contains("\"tmdb\":10437"))
        assertTrue(body.contains("\"imdb\":\"tt0104940\""))
    }

    @Test fun refreshTitleRejectsUnexpectedResponse() = runBlocking {
        Net.jsonTransport = { _, _, _ -> "{}" }
        val title = TrackingTitle(
            "/dexter", "Dexter", Kind.SERIES, SourceId.SERIENSTREAM, 2006,
            TrackingIds(imdb = "tt0773262"), null
        )
        var failed = false
        try {
            tracker.refreshTitle(auth, title, TrackKind.SHOW)
        } catch (_: TrackingApiException) {
            failed = true
        }
        assertTrue(failed)
    }

    @Test fun animePullRequestsTvdbMappingAndKeepsCoordinates() = runBlocking {
        val urls = mutableListOf<String>()
        Net.apiTransport = { url, _, _ ->
            urls += url
            when {
                url.contains("/sync/all-items/anime") -> """{"anime":[{"show":{"title":"Black Clover 2nd Season","year":2019,"ids":{"simkl":2829490,"mal":61967,"tvdb":331753,"tmdb":336735}},"mapped_tvdb_seasons":[5],"total_episodes_count":13,"status":"watching","episodes":[{"number":1,"tvdb":{"season":5,"episode":1},"last_watched_at":"2026-01-02T00:00:00Z"},{"number":2,"tvdb":{"season":5,"episode":2}}]}]}"""
                url.contains("/sync/all-items/shows") -> """{"shows":[]}"""
                url.contains("/sync/all-items/movies") -> """{"movies":[]}"""
                else -> "[]"
            }
        }
        val snapshot = tracker.pull(auth)
        val anime = snapshot.items.single()
        assertEquals("mal:61967", anime.bucket)
        assertEquals(listOf(5), anime.mappedTvdbSeasons)
        assertTrue(5 in anime.coveredSeasons)
        assertEquals(ServiceEpisode(5, 1), anime.tvdbEpisodes[MediaKey(null, 1)])
        assertEquals(ServiceEpisode(5, 2), anime.tvdbEpisodes[MediaKey(null, 2)])
        assertEquals(13, anime.episodeCount)
        assertEquals(setOf(MediaKey(null, 1)), anime.watched)
        val animeUrl = urls.first { it.contains("/sync/all-items/anime") }
        assertTrue(animeUrl.contains("extended=full_anime_seasons"))
    }

    @Test fun pullAsksForExternalIdsAndEpisodes() = runBlocking {
        val urls = mutableListOf<String>()
        Net.apiTransport = { url, _, _ ->
            urls += url
            when {
                url.contains("/sync/all-items/shows") ->
                    """{"shows":[{"show":{"title":"Dexter","ids":{"simkl":11121,"imdb":"tt0773262","tmdb":1405,"tvdb":79349}},"status":"watching","seasons":[{"number":1,"episodes":[{"number":1,"watched_at":"2026-01-02T00:00:00Z"},{"number":2}]}]}]}"""
                url.contains("/sync/all-items/anime") -> """{"anime":[]}"""
                url.contains("/sync/all-items/movies") -> """{"movies":[]}"""
                else -> "[]"
            }
        }
        val snapshot = tracker.pull(auth)
        val show = snapshot.items.single()
        assertEquals("Dexter", show.title)
        assertEquals(11121, show.ids.simkl)
        assertEquals(1405, show.ids.tmdb)
        assertEquals("tt0773262", show.ids.imdb)
        assertEquals(79349, show.ids.tvdb)
        assertEquals(setOf(1), show.coveredSeasons)
        assertEquals(setOf(MediaKey(1, 1)), show.watched)
        val showsUrl = urls.first { it.contains("/sync/all-items/shows") }
        assertTrue(showsUrl.contains("extended=full"))
        assertTrue(showsUrl.contains("episode_watched_at=yes"))
        assertTrue(showsUrl.contains("include_all_episodes=yes"))
        val moviesUrl = urls.first { it.contains("/sync/all-items/movies") }
        assertTrue(moviesUrl.contains("extended=full"))
        val animeUrl = urls.first { it.contains("/sync/all-items/anime") }
        assertTrue(animeUrl.contains("episode_watched_at=yes"))
    }
}
