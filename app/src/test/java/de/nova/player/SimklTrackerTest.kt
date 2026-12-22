package de.nova.player

import de.nova.player.core.HttpError
import de.nova.player.core.Net
import de.nova.player.tracking.MediaKey
import de.nova.player.tracking.PlaybackSignal
import de.nova.player.tracking.PushCommand
import de.nova.player.tracking.PushStatus
import de.nova.player.tracking.RemoteRef
import de.nova.player.tracking.SimklTracker
import de.nova.player.tracking.TrackKind
import de.nova.player.tracking.TrackerAuth
import de.nova.player.tracking.TrackingIds
import de.nova.player.tracking.WatchStatus
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test fun searchUsesKindPathAndDropsItemsWithoutIds() = runBlocking {
        Net.apiTransport = { url, headers, _ ->
            assertTrue(url.startsWith("https://api.simkl.com/search/show?"))
            assertTrue(url.contains("q=Anime"))
            assertTrue(url.contains("limit=10"))
            assertTrue(url.contains("extended=full"))
            assertTrue(url.contains("client_id=cid"))
            assertEquals("Bearer token", headers["Authorization"])
            assertEquals("Nova/1.0", headers["User-Agent"])
            """{"show":[{"title":"Serie","year":2020,"ids":{"simkl":5,"tvdb":22,"kitsu":7}},{"title":"Ohne IDs"}]}"""
        }
        val items = tracker.search(auth, "Anime", TrackKind.SHOW)
        assertEquals(1, items.size)
        assertEquals("Serie", items.single().title)
        assertEquals(TrackKind.SHOW, items.single().kind)
        assertEquals("title", items.single().bucket)
        assertEquals(22, items.single().ids.tvdb)
        assertEquals(7, items.single().ids.kitsu)
        assertTrue(items.single().watched.isEmpty())
        assertTrue(items.single().resume.isEmpty())
    }
}
