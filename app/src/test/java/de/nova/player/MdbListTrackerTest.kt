package de.nova.player

import de.nova.player.core.HttpError
import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.core.SourceId
import de.nova.player.tracking.MediaKey
import de.nova.player.tracking.MdbListTracker
import de.nova.player.tracking.PlaybackSignal
import de.nova.player.tracking.PushCommand
import de.nova.player.tracking.PushStatus
import de.nova.player.tracking.RemoteRef
import de.nova.player.tracking.TrackKind
import de.nova.player.tracking.TrackerAuth
import de.nova.player.tracking.TrackingIds
import de.nova.player.tracking.TrackingTitle
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MdbListTrackerTest {
    private val auth = TrackerAuth.MdbListKey("own-key")

    @After fun resetNet() {
        Net.apiTransport = null
        Net.jsonTransport = null
    }

    @Test fun pullFollowsCursorAndDoesNotInventEpisodesFromShowSummary() = runBlocking {
        val urls = mutableListOf<String>()
        Net.apiTransport = { url, _, _ ->
            urls += url
            if (url.contains("/sync/watched") && !url.contains("cursor=")) {
                """{"movies":[{"watched_at":"2026-01-01T00:00:00Z","movie":{"title":"Film","ids":{"imdb":"tt1","tmdb":1}}}],
                   "shows":[{"show":{"title":"Serie","ids":{"tmdb":2}},"watched_episodes":1}],
                   "episodes":[{"watched_at":"2026-01-02T00:00:00Z","episode":{"season":1,"number":2,"show":{"title":"Serie","ids":{"tvdb":22}}}}],
                   "pagination":{"next_cursor":"c2"}}"""
            } else if (url.contains("cursor=c2")) {
                """{"movies":[],"episodes":[],"shows":[],"pagination":{}}"""
            } else if (url.contains("/sync/playback")) {
                """[{"movie":{"title":"Film","ids":{"imdb":"tt1","tmdb":1}},"progress":42.6,"paused_at":"2026-01-03T00:00:00Z"}]"""
            } else error("unerwartet: $url")
        }
        val snapshot = MdbListTracker("1.0", now = { 10L }).pull(auth)
        assertEquals(2, urls.count { it.contains("/sync/watched") })
        assertTrue(urls.first { it.contains("/sync/watched") }.contains("limit=1000"))
        assertTrue(urls.first { it.contains("/sync/watched") }.contains("apikey=own-key"))
        assertEquals(setOf(MediaKey.MOVIE), snapshot.items.first { it.ids.imdb == "tt1" }.watched)
        val series = snapshot.items.first { it.ids.tvdb == 22 }
        assertEquals(setOf(MediaKey(1, 2)), series.watched)
        assertEquals(43, snapshot.items.first { it.ids.imdb == "tt1" }.resume.single().percent)
    }

    @Test fun showPlaybackRequiresExplicitEpisodeAndIgnoresMalformedEntries() = runBlocking {
        Net.apiTransport = { url, _, _ ->
            when {
                url.contains("/sync/watched") -> """{"movies":[],"episodes":[],"shows":[]}"""
                url.contains("/sync/playback") -> """[
                    {"show":{"title":"Ohne","ids":{"tvdb":1}},"season":1,"number":5,"progress":50},
                    {"show":{"title":"Kaputt","ids":{"tvdb":2},"episode":{"season":1}},"progress":50},
                    {"show":{"title":"Objekt","ids":{"tvdb":3},"episode":{"number":5}},"progress":50},
                    {"show":{"title":"Serie","ids":{"tvdb":22}},"episode":{"season":1,"number":2},"progress":42.6},
                    {"show":{"title":"Nested","ids":{"tvdb":23},"episode":{"season":2,"number":3}},"progress":10}
                ]"""
                else -> error("unerwartet: $url")
            }
        }
        val snapshot = MdbListTracker("1.0", now = { 10L }).pull(auth)
        assertTrue(snapshot.items.none { it.ids.tvdb in setOf(1, 2, 3) })
        val series = snapshot.items.first { it.ids.tvdb == 22 }
        assertEquals(MediaKey(1, 2), series.resume.single().key)
        assertEquals(43, series.resume.single().percent)
        val nested = snapshot.items.first { it.ids.tvdb == 23 }
        assertEquals(MediaKey(2, 3), nested.resume.single().key)
    }

    @Test fun bearerUsesHeaderAndSearchFindsItems() = runBlocking {
        Net.apiTransport = { url, headers, _ ->
            assertEquals("Bearer oauth", headers["Authorization"])
            assertFalse(url.contains("apikey="))
            """{"search":[{"title":"Ohne IDs","type":"show"},{"title":"Leer","type":"show","ids":{}},{"title":"Anime","type":"show","ids":{"tvdb":5,"tmdb":6,"kitsu":7}}]}"""
        }
        val items = MdbListTracker("1.0").search(TrackerAuth.Bearer("oauth"), "Anime", TrackKind.SHOW)
        assertEquals(1, items.size)
        assertEquals("Anime", items.single().title)
        assertEquals("mdblist:6", items.single().remoteId)
        assertEquals(5, items.single().ids.tvdb)
        assertEquals(7, items.single().ids.kitsu)
    }

    @Test fun pushWatchedBatchesAndScrobbleUsesV2NestedEpisode() = runBlocking {
        val posts = mutableListOf<Pair<String, String>>()
        Net.jsonTransport = { url, _, body ->
            posts += url to body
            if (url.contains("/v2/scrobble/")) """{"action":"start"}""" else "{}"
        }
        val ref = RemoteRef(TrackKind.SHOW, TrackingIds(tvdb = 22, mal = 99), "title", "Serie", 2020)
        val tracker = MdbListTracker("1.0")
        val outcomes = tracker.push(auth, listOf(
            PushCommand.Watched(ref, MediaKey(1, 1), 10L),
            PushCommand.Watched(ref, MediaKey(1, 2), 11L),
            PushCommand.Playback(ref, MediaKey(1, 3), PlaybackSignal.PAUSE, 45, false)
        ))
        assertTrue(outcomes.take(2).all { it.status == PushStatus.OK })
        assertEquals(2, posts.size)
        assertTrue(posts.all { it.first.contains("apikey=own-key") })
        val watched = posts.first { it.first.substringBefore("?").endsWith("/sync/watched") }.second
        assertTrue(watched.contains("\"seasons\""))
        assertTrue(watched.contains("\"number\":2"))
        assertFalse(watched.contains("99"))
        val scrobble = posts.first { it.first.substringBefore("?").endsWith("/v2/scrobble/pause") }.second
        assertTrue(scrobble.contains("\"app_name\":\"Nova\""))
        assertTrue(scrobble.contains("\"app_version\":\"1.0\""))
        assertTrue(scrobble.contains("\"season\":{\"number\":1,\"episode\":{\"number\":3}}"))
    }

    @Test fun pullKeepsSplitShowsWithDifferentIdsSeparate() = runBlocking {
        Net.apiTransport = { url, _, _ ->
            when {
                url.contains("/sync/watched") -> """{"movies":[],"episodes":[
                    {"watched_at":"2026-01-01T00:00:00Z","episode":{"season":1,"number":1,"show":{"title":"Split Show","ids":{"imdb":"tt99","tmdb":10,"tvdb":99,"mdblist":"a"}}}},
                    {"watched_at":"2026-01-02T00:00:00Z","episode":{"season":3,"number":1,"show":{"title":"Split Show Season 3","ids":{"imdb":"tt100","tmdb":10,"tvdb":99,"mdblist":"b"}}}}
                ],"shows":[]}"""
                url.contains("/sync/playback") -> "[]"
                else -> error("unerwartet: $url")
            }
        }
        val snapshot = MdbListTracker("1.0", now = { 10L }).pull(auth)
        val shows = snapshot.items.filter { it.kind == TrackKind.SHOW }
        assertEquals(setOf("mdblist:a", "mdblist:b"), shows.map { it.remoteId }.toSet())
        val first = shows.first { it.remoteId == "mdblist:a" }
        assertEquals(setOf(MediaKey(1, 1)), first.watched)
        assertEquals(setOf(1), first.coveredSeasons)
        val second = shows.first { it.remoteId == "mdblist:b" }
        assertEquals(setOf(MediaKey(3, 1)), second.watched)
        assertEquals(setOf(3), second.coveredSeasons)
    }

    @Test fun pushSplitShowUsesItsOwnIdsAndOmitsMal() = runBlocking {
        var body = ""
        Net.jsonTransport = { _, _, json ->
            body = json
            "{}"
        }
        val ref = RemoteRef(
            TrackKind.SHOW,
            TrackingIds(imdb = "tt100", tmdb = 10, tvdb = 99, mal = 61967, mdblist = "b"),
            "remote:mdblist:b", "Split Show Season 3", 2022
        )
        val outcome = MdbListTracker("1.0").push(
            auth, listOf(PushCommand.Watched(ref, MediaKey(3, 1), 10L))
        ).single()
        assertEquals(PushStatus.OK, outcome.status)
        assertTrue(body.contains("\"imdb\":\"tt100\""))
        assertTrue(body.contains("\"tvdb\":99"))
        assertTrue(body.contains("\"mdblist\":\"b\""))
        assertFalse(body.contains("tt99"))
        assertFalse(body.contains("\"mal\""))
    }

    @Test fun watchedNotFoundAnswerIsNotSuccess() = runBlocking {
        var answer = """{"updated":{"movies":0,"shows":0,"episodes":0},"not_found":{"shows":[{"ids":{"tvdb":22}}]}}"""
        Net.jsonTransport = { _, _, _ -> answer }
        val ref = RemoteRef(TrackKind.SHOW, TrackingIds(tvdb = 22), "title", "Serie", 2020)
        val tracker = MdbListTracker("1.0")
        val missed = tracker.push(auth, listOf(PushCommand.Watched(ref, MediaKey(1, 1), 10L))).single()
        assertEquals(PushStatus.NOT_FOUND, missed.status)

        answer = """{"updated":{"movies":0,"shows":1,"episodes":1},"not_found":{}}"""
        val ok = tracker.push(auth, listOf(PushCommand.Watched(ref, MediaKey(1, 1), 10L))).single()
        assertEquals(PushStatus.OK, ok.status)
    }

    @Test fun duplicate409IsSuccessAnd429KeepsRetryAfter() = runBlocking {
        var code = 409
        Net.jsonTransport = { _, _, _ ->
            if (code == 409) throw HttpError(409, "https://api.mdblist.com/sync/watched")
            throw HttpError(429, "https://api.mdblist.com/sync/watched", 17L)
        }
        val ref = RemoteRef(TrackKind.MOVIE, TrackingIds(imdb = "tt1"), "title", "Film", 2020)
        val tracker = MdbListTracker("1.0")
        val ok = tracker.push(auth, listOf(PushCommand.Watched(ref, MediaKey.MOVIE, 10L))).single()
        assertEquals(PushStatus.OK, ok.status)
        code = 429
        val limited = tracker.push(auth, listOf(PushCommand.Watched(ref, MediaKey.MOVIE, 10L))).single()
        assertEquals(PushStatus.RATE_LIMIT, limited.status)
        assertEquals(17_000L, limited.retryAfterMs)
    }

    @Test fun duplicate409FailsForPauseButSucceedsForWatched() = runBlocking {
        Net.jsonTransport = { url, _, _ -> throw HttpError(409, url) }
        val ref = RemoteRef(TrackKind.MOVIE, TrackingIds(imdb = "tt1"), "title", "Film", 2020)
        val tracker = MdbListTracker("1.0")
        assertEquals(PushStatus.OK, tracker.push(auth, listOf(PushCommand.Watched(ref, MediaKey.MOVIE, 10L))).single().status)
        val pause = tracker.push(auth, listOf(PushCommand.Playback(ref, MediaKey.MOVIE, PlaybackSignal.PAUSE, 40, false))).single()
        assertEquals(PushStatus.INVALID, pause.status)
    }

    @Test fun refreshTitleReadsSingleTitleHistoryAndPlayback() = runBlocking {
        val urls = mutableListOf<String>()
        Net.apiTransport = { url, _, _ ->
            urls += url
            when {
                url.contains("/sync/history/show/tmdb/1396") ->
                    """{"type":"show","provider":"tmdb","id":"1396","play_count":3,"truncated":false,"plays":[
                        {"play_id":3,"watched_at":"2026-01-03T00:00:00Z","episode_id":22,"season_num":1,"episode_num":2},
                        {"play_id":2,"watched_at":"2026-01-02T00:00:00Z","episode_id":21,"season_num":1,"episode_num":1},
                        {"play_id":1,"watched_at":"2026-01-01T00:00:00Z","episode_id":21,"season_num":1,"episode_num":1}]}"""
                url.contains("/sync/playback") ->
                    """[{"show":{"title":"Serie","ids":{"tmdb":1396}},"episode":{"season":1,"number":3},"progress":42.6,"paused_at":"2026-01-04T00:00:00Z"}]"""
                else -> error("unerwartet: $url")
            }
        }
        val title = TrackingTitle(
            "/serie", "Serie", Kind.SERIES, SourceId.SERIENSTREAM, 2020,
            TrackingIds(tmdb = 1396, tvdb = 22), null
        )
        val tracker = MdbListTracker("1.0")
        val item = tracker.refreshTitle(auth, title, TrackKind.SHOW)!!.item!!
        assertEquals("mdblist:1396", item.remoteId)
        assertEquals(TrackKind.SHOW, item.kind)
        assertEquals("title", item.bucket)
        assertEquals(setOf(MediaKey(1, 1), MediaKey(1, 2)), item.watched)
        assertTrue(item.watchedAt.getValue(MediaKey(1, 2)) > item.watchedAt.getValue(MediaKey(1, 1)))
        val resume = item.resume.single()
        assertEquals(MediaKey(1, 3), resume.key)
        assertEquals(43, resume.percent)
        assertTrue(urls.any { it.contains("/sync/history/show/tmdb/1396") && it.contains("apikey=own-key") })
        assertTrue(urls.none { it.contains("/sync/watched") })
    }

    @Test fun refreshTitleReadsMovieStateAndMissingTitle() = runBlocking {
        var calls = 0
        Net.apiTransport = { url, _, _ ->
            calls++
            when {
                url.contains("/sync/history/movie/tmdb/603") ->
                    """{"type":"movie","provider":"tmdb","id":"603","play_count":1,"truncated":false,"plays":[{"play_id":1,"watched_at":"2026-01-05T00:00:00Z"}]}"""
                url.contains("/sync/playback") -> "[]"
                else -> error("unerwartet: $url")
            }
        }
        val title = TrackingTitle(
            "/film", "Film", Kind.MOVIE, SourceId.SERIENSTREAM, 2020,
            TrackingIds(tmdb = 603), null
        )
        val tracker = MdbListTracker("1.0")
        val item = tracker.refreshTitle(auth, title, TrackKind.MOVIE)!!.item!!
        assertEquals(setOf(MediaKey.MOVIE), item.watched)
        assertTrue(item.watchedAt.getValue(MediaKey.MOVIE) > 0L)
        assertTrue(item.resume.isEmpty())
        assertEquals(2, calls)
        Net.apiTransport = { _, _, _ ->
            throw HttpError(404, "https://api.mdblist.com/sync/history/movie/tmdb/999")
        }
        val missing = TrackingTitle(
            "/weg", "Weg", Kind.MOVIE, SourceId.SERIENSTREAM, 2020,
            TrackingIds(tmdb = 999), null
        )
        assertNull(tracker.refreshTitle(auth, missing, TrackKind.MOVIE)?.item)
    }

    @Test fun refreshTitleReturnsNullWhenHistoryAndPlaybackAreEmpty() = runBlocking {
        Net.apiTransport = { url, _, _ ->
            when {
                url.contains("/sync/history/show/tmdb/1396") ->
                    """{"type":"show","provider":"tmdb","id":"1396","play_count":0,"truncated":false,"plays":[]}"""
                url.contains("/sync/playback") -> "[]"
                else -> error("unerwartet: $url")
            }
        }
        val title = TrackingTitle(
            "/serie", "Serie", Kind.SERIES, SourceId.SERIENSTREAM, 2020,
            TrackingIds(tmdb = 1396), null
        )
        val tracker = MdbListTracker("1.0")
        assertNull(tracker.refreshTitle(auth, title, TrackKind.SHOW)?.item)
    }

    @Test fun refreshTitleFallsBackToFullPullWhenHistoryIsTruncated() = runBlocking {
        val urls = mutableListOf<String>()
        Net.apiTransport = { url, _, _ ->
            urls += url
            when {
                url.contains("/sync/history/show/tmdb/1396") ->
                    """{"type":"show","provider":"tmdb","id":"1396","truncated":true,"plays":[]}"""
                url.contains("/sync/watched") ->
                    """{"movies":[],"shows":[],"episodes":[{"watched_at":"2026-01-02T00:00:00Z","episode":{"season":1,"number":2,"show":{"title":"Serie","ids":{"tmdb":1396}}}}]}"""
                url.contains("/sync/playback") -> "[]"
                else -> error("unerwartet: $url")
            }
        }
        val title = TrackingTitle(
            "/serie", "Serie", Kind.SERIES, SourceId.SERIENSTREAM, 2020,
            TrackingIds(tmdb = 1396), null
        )
        val item = MdbListTracker("1.0").refreshTitle(auth, title, TrackKind.SHOW)!!.item!!
        assertEquals(setOf(MediaKey(1, 2)), item.watched)
        assertEquals(setOf(1), item.coveredSeasons)
        assertTrue(urls.any { it.contains("/sync/watched") })
    }

    @Test fun refreshTitleFallsBackToFullPullWithoutSupportedId() = runBlocking {
        val urls = mutableListOf<String>()
        Net.apiTransport = { url, _, _ ->
            urls += url
            when {
                url.contains("/sync/watched") ->
                    """{"movies":[],"shows":[],"episodes":[{"watched_at":"2026-01-02T00:00:00Z","episode":{"season":1,"number":1,"show":{"title":"Serie","ids":{"tvdb":22}}}}]}"""
                url.contains("/sync/playback") -> "[]"
                else -> error("unerwartet: $url")
            }
        }
        val title = TrackingTitle(
            "/serie", "Serie", Kind.SERIES, SourceId.SERIENSTREAM, 2020,
            TrackingIds(tvdb = 22), null
        )
        val item = MdbListTracker("1.0").refreshTitle(auth, title, TrackKind.SHOW)!!.item!!
        assertEquals(setOf(MediaKey(1, 1)), item.watched)
        assertTrue(urls.none { it.contains("/sync/history") })
    }
}
