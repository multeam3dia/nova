package de.nova.player

import de.nova.player.core.HttpError
import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.core.SourceId
import de.nova.player.tracking.MalTracker
import de.nova.player.tracking.MediaKey
import de.nova.player.tracking.PlaybackSignal
import de.nova.player.tracking.PushCommand
import de.nova.player.tracking.PushStatus
import de.nova.player.tracking.RemoteRef
import de.nova.player.tracking.TrackerAuth
import de.nova.player.tracking.TrackingApiException
import de.nova.player.tracking.TrackKind
import de.nova.player.tracking.TrackingIds
import de.nova.player.tracking.TrackingTitle
import de.nova.player.tracking.WatchStatus
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class MalTrackerTest {
    private val tracker = MalTracker(now = { 10L }, throttle = {})
    private val auth = TrackerAuth.Bearer("mal-token")

    @After fun resetSeams() {
        Net.apiTransport = null
        Net.apiSendTransport = null
        Net.jsonTransport = null
    }

    @Test fun pullFollowsNextPagesAndExpandsCountToPrefix() = runBlocking {
        val urls = mutableListOf<String>()
        Net.apiTransport = { url, _, _ ->
            urls += url
            if (!url.contains("offset=1000")) {
                """{"data":[{"node":{"id":16498,"title":"Anime","main_picture":{"medium":"p"}},"list_status":{"status":"watching","num_episodes_watched":3}}],"paging":{"next":"https://api.myanimelist.net/v2/users/@me/animelist?fields=list_status&limit=1000&offset=1000"}}"""
            } else {
                """{"data":[{"node":{"id":2,"title":"Zwei"},"list_status":{"status":"completed","num_episodes_watched":0}}],"paging":{}}"""
            }
        }
        val snap = tracker.pull(auth)
        assertEquals(2, urls.size)
        assertTrue(urls.first().contains("fields=list_status"))
        val item = snap.items.single()
        assertEquals("mal:16498", item.bucket)
        assertEquals(setOf(MediaKey(null, 1), MediaKey(null, 2), MediaKey(null, 3)), item.watched)
        assertEquals(WatchStatus.WATCHING, item.status)
        assertTrue(item.resume.isEmpty())
    }

    @Test fun malformedPageFailsWholePull() = runBlocking {
        Net.apiTransport = { url, _, _ ->
            if (!url.contains("offset=1000")) {
                """{"data":[{"node":{"id":16498,"title":"Anime"},"list_status":{"status":"watching","num_episodes_watched":3}}],"paging":{"next":"https://api.myanimelist.net/v2/users/@me/animelist?fields=list_status&limit=1000&offset=1000"}}"""
            } else {
                "kein json"
            }
        }
        try {
            tracker.pull(auth)
            fail("Teilantwort darf nicht als Erfolg gelten")
        } catch (e: TrackingApiException) {
            assertTrue(e.status == 0)
        }
    }

    @Test fun watchedUsesPutFormFieldAndUnwatchDeletes() = runBlocking {
        val calls = mutableListOf<Triple<String, String, Map<String, String>>>()
        Net.apiSendTransport = { method, url, _, form ->
            calls += Triple(method, url, form.orEmpty())
            """{"status":"watching","num_episodes_watched":5}"""
        }
        val ref = RemoteRef(TrackKind.ANIME, TrackingIds(mal = 16498), "mal:16498", "Anime", 2013)
        val outcomes = tracker.push(
            auth,
            listOf(
                PushCommand.Watched(ref, MediaKey(null, 5), 10L, count = 5),
                PushCommand.Unwatched(ref, MediaKey(null, 1)),
                PushCommand.Status(ref, WatchStatus.COMPLETED)
            )
        )
        assertTrue(outcomes.all { it.status == PushStatus.OK })
        assertEquals("PUT", calls[0].first)
        assertEquals("num_watched_episodes", calls[0].third.entries.single().key)
        assertEquals("5", calls[0].third["num_watched_episodes"])
        assertEquals("DELETE", calls[1].first)
        assertEquals("completed", calls[2].third["status"])
        assertTrue(calls.all { it.second == "https://api.myanimelist.net/v2/anime/16498/my_list_status" })
    }

    @Test fun splitMalEntriesStaySeparateAndPushToOwnUrls() = runBlocking {
        Net.apiTransport = { _, _, _ ->
            """{"data":[
                {"node":{"id":16498,"title":"Anime"},"list_status":{"status":"watching","num_episodes_watched":3}},
                {"node":{"id":25777,"title":"Anime Season 2"},"list_status":{"status":"watching","num_episodes_watched":1}}
            ],"paging":{}}"""
        }
        val snapshot = tracker.pull(auth)
        assertEquals(
            setOf("mal:16498", "mal:25777"),
            snapshot.items.map { it.bucket }.toSet()
        )
        assertEquals(
            setOf(MediaKey(null, 1), MediaKey(null, 2), MediaKey(null, 3)),
            snapshot.items.first { it.ids.mal == 16498 }.watched
        )
        assertEquals(
            setOf(MediaKey(null, 1)),
            snapshot.items.first { it.ids.mal == 25777 }.watched
        )
        val calls = mutableListOf<String>()
        Net.apiSendTransport = { method, url, _, _ ->
            calls += "$method $url"
            if (url.contains("/anime/25777/")) {
                """{"status":"watching","num_episodes_watched":2}"""
            } else {
                """{"status":"watching","num_episodes_watched":4}"""
            }
        }
        val first = RemoteRef(
            TrackKind.ANIME, TrackingIds(mal = 16498), "mal:16498", "Anime", 2013
        )
        val second = RemoteRef(
            TrackKind.ANIME, TrackingIds(mal = 25777), "mal:25777", "Anime Season 2", 2017
        )
        val outcomes = tracker.push(
            auth,
            listOf(
                PushCommand.Watched(first, MediaKey(null, 4), 10L, count = 4),
                PushCommand.Watched(second, MediaKey(null, 2), 10L, count = 2)
            )
        )
        assertTrue(outcomes.all { it.status == PushStatus.OK })
        assertEquals(
            listOf(
                "PUT https://api.myanimelist.net/v2/anime/16498/my_list_status",
                "PUT https://api.myanimelist.net/v2/anime/25777/my_list_status"
            ),
            calls
        )
    }

    @Test fun malRejectsNonAnimeAndHasNoResumeCommands() = runBlocking {
        val ref = RemoteRef(TrackKind.SHOW, TrackingIds(tvdb = 22), "title", "Serie", 2020)
        assertTrue(
            tracker.push(auth, listOf(PushCommand.Watched(ref, MediaKey(1, 1), 1L)))
                .single().status == PushStatus.INVALID
        )
        assertEquals(
            2,
            MalTracker.contiguousPrefix(setOf(MediaKey(null, 1), MediaKey(null, 2), MediaKey(null, 4)))
        )
        assertEquals(0, MalTracker.contiguousPrefix(setOf(MediaKey(null, 2))))
        assertTrue(
            tracker.push(auth, listOf(PushCommand.Playback(ref, MediaKey(null, 1), PlaybackSignal.PAUSE, 30, false)))
                .single().status == PushStatus.INVALID
        )
    }

    @Test fun watchedAnswerWithFewerEpisodesIsNotSuccess() = runBlocking {
        var answer = """{"status":"watching","num_episodes_watched":3}"""
        Net.apiSendTransport = { _, _, _, _ -> answer }
        val ref = RemoteRef(TrackKind.ANIME, TrackingIds(mal = 16498), "mal:16498", "Anime", 2013)
        val missed = tracker.push(
            auth,
            listOf(PushCommand.Watched(ref, MediaKey(null, 5), 10L, count = 5))
        ).single()
        assertEquals(PushStatus.INVALID, missed.status)

        answer = """{"status":"watching","num_episodes_watched":5}"""
        val ok = tracker.push(
            auth,
            listOf(PushCommand.Watched(ref, MediaKey(null, 5), 10L, count = 5))
        ).single()
        assertEquals(PushStatus.OK, ok.status)
    }

    @Test fun rateLimitAnd401MapToOutcomes() = runBlocking {
        Net.apiSendTransport = { _, _, _, _ ->
            throw HttpError(401, "https://api.myanimelist.net/v2/anime/1/my_list_status")
        }
        val ref = RemoteRef(TrackKind.ANIME, TrackingIds(mal = 1), "mal:1", "A", 2020)
        assertEquals(
            PushStatus.AUTH,
            tracker.push(auth, listOf(PushCommand.Watched(ref, MediaKey(null, 1), 1L)))
                .single().status
        )
        Net.apiSendTransport = { _, _, _, _ ->
            throw HttpError(429, "https://api.myanimelist.net/v2/anime/1/my_list_status", 12L)
        }
        val limited = tracker.push(auth, listOf(PushCommand.Watched(ref, MediaKey(null, 1), 1L))).single()
        assertEquals(PushStatus.RATE_LIMIT, limited.status)
        assertEquals(12_000L, limited.retryAfterMs)
    }

    @Test fun refreshTitleReadsLiveListStatus() = runBlocking {
        var seen = ""
        Net.apiTransport = { url, headers, _ ->
            seen = url
            assertEquals("Bearer mal-token", headers["Authorization"])
            """{"id":16498,"title":"Anime","start_season":{"year":2013,"season":"winter"},"my_list_status":{"status":"watching","num_episodes_watched":3}}"""
        }
        val title = TrackingTitle(
            "/anime", "Anime", Kind.ANIME, SourceId.ANIWORLD, 2013,
            TrackingIds(mal = 16498), 16498
        )
        val item = tracker.refreshTitle(auth, title, TrackKind.ANIME)!!.item!!
        assertTrue(seen.startsWith("https://api.myanimelist.net/v2/anime/16498?"))
        assertTrue(seen.contains("fields=my_list_status"))
        assertEquals("mal:16498", item.remoteId)
        assertEquals("mal:16498", item.bucket)
        assertEquals(TrackKind.ANIME, item.kind)
        assertEquals(WatchStatus.WATCHING, item.status)
        assertEquals(setOf(MediaKey(null, 1), MediaKey(null, 2), MediaKey(null, 3)), item.watched)
        assertEquals(2013, item.year)
        assertEquals("Anime", item.title)
    }

    @Test fun refreshTitleHandlesMissingListStatusAndNotFound() = runBlocking {
        val title = TrackingTitle(
            "/anime", "Anime", Kind.ANIME, SourceId.ANIWORLD, 2013,
            TrackingIds(mal = 16498), 16498
        )
        Net.apiTransport = { _, _, _ -> """{"id":16498,"title":"Anime"}""" }
        assertNull(tracker.refreshTitle(auth, title, TrackKind.ANIME)?.item)
        Net.apiTransport = { _, _, _ ->
            """{"id":16498,"title":"Anime","my_list_status":{"status":"plan_to_watch","num_episodes_watched":0}}"""
        }
        assertNull(tracker.refreshTitle(auth, title, TrackKind.ANIME)?.item)
        Net.apiTransport = { _, _, _ ->
            throw HttpError(404, "https://api.myanimelist.net/v2/anime/16498")
        }
        assertNull(tracker.refreshTitle(auth, title, TrackKind.ANIME)?.item)
        var requests = 0
        Net.apiTransport = { _, _, _ ->
            requests++
            "{}"
        }
        val show = TrackingTitle(
            "/serie", "Serie", Kind.SERIES, SourceId.SERIENSTREAM, 2020,
            TrackingIds(tvdb = 22), null
        )
        assertNull(tracker.refreshTitle(auth, show, TrackKind.SHOW))
        assertEquals(0, requests)
        Net.apiTransport = { _, _, _ ->
            throw HttpError(401, "https://api.myanimelist.net/v2/anime/16498")
        }
        var status = 0
        try {
            tracker.refreshTitle(auth, title, TrackKind.ANIME)
        } catch (e: TrackingApiException) {
            status = e.status
        }
        assertEquals(401, status)
    }
}
