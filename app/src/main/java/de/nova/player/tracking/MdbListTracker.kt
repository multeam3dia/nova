package de.nova.player.tracking

import de.nova.player.core.HttpError
import de.nova.player.core.Net
import de.nova.player.data.TitleText
import java.io.IOException
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

class MdbListTracker(
    private val apiVersion: String,
    private val now: () -> Long = { System.currentTimeMillis() }
) : TrackerProvider {
    override val service = TrackingService.MDBLIST

    override val capabilities = TrackerCapabilities(
        kinds = setOf(TrackKind.MOVIE, TrackKind.SHOW, TrackKind.ANIME),
        status = false,
        resume = true
    )

    private val base = "https://api.mdblist.com"

    override suspend fun pull(auth: TrackerAuth): RemoteSnapshot {
        val builders = LinkedHashMap<String, ItemBuilder>()
        val seenCursors = HashSet<String>()
        var cursor: String? = null
        var pages = 0
        while (pages < MAX_PAGES) {
            pages++
            val currentCursor = cursor
            val url = buildString {
                append("$base/sync/watched?limit=1000")
                if (currentCursor != null) append("&cursor=${enc(currentCursor)}")
            }
            val root = requestObject(url, auth)
            parseWatchedPage(root, builders)
            val next = (root["pagination"] as? JsonObject)
                ?.str("next_cursor")
                ?.takeIf { it.isNotBlank() && it != "null" }
            if (next == null || !seenCursors.add(next)) break
            cursor = next
        }
        parsePlayback(requestArray("$base/sync/playback", auth), builders)
        return RemoteSnapshot(
            service = TrackingService.MDBLIST,
            items = builders.values.map { it.build() },
            fetchedAt = now()
        )
    }

    override suspend fun push(auth: TrackerAuth, commands: List<PushCommand>): List<PushOutcome> {
        if (commands.isEmpty()) return emptyList()
        val results = ArrayList<PushOutcome>(commands.size)
        var index = 0
        while (index < commands.size) {
            when (val command = commands[index]) {
                is PushCommand.Watched -> {
                    var end = index + 1
                    while (end < commands.size) {
                        val next = commands[end] as? PushCommand.Watched ?: break
                        if (next.ref != command.ref) break
                        end++
                    }
                    val group = commands.subList(index, end).map { it as PushCommand.Watched }
                    results += pushWatched(group, auth, remove = false)
                    index = end
                }
                is PushCommand.Unwatched -> {
                    var end = index + 1
                    while (end < commands.size) {
                        val next = commands[end] as? PushCommand.Unwatched ?: break
                        if (next.ref != command.ref) break
                        end++
                    }
                    val group = commands.subList(index, end).map {
                        val item = it as PushCommand.Unwatched
                        PushCommand.Watched(item.ref, item.key, 0L)
                    }
                    results += pushWatched(group, auth, remove = true)
                    index = end
                }
                is PushCommand.Playback -> {
                    results += pushPlayback(command, auth)
                    index++
                }
                is PushCommand.Status -> {
                    results += PushOutcome(PushStatus.INVALID, message = "Status wird von MDBList nicht unterstützt")
                    index++
                }
            }
        }
        return results
    }

    override suspend fun search(
        auth: TrackerAuth,
        query: String,
        kind: TrackKind
    ): List<RemoteItem> {
        val root = requestObject("$base/search/any?query=${enc(query)}&limit=10", auth)
        val list = root["search"] as? JsonArray ?: return emptyList()
        val out = ArrayList<RemoteItem>()
        for (element in list) {
            val obj = element as? JsonObject ?: continue
            val title = obj.str("title")?.trim().orEmpty()
            if (title.isBlank()) continue
            val mappedKind = when (obj.str("type")?.lowercase(Locale.US)) {
                "movie" -> TrackKind.MOVIE
                "show" -> TrackKind.SHOW
                else -> continue
            }
            if (kind == TrackKind.MOVIE && mappedKind != TrackKind.MOVIE) continue
            if (kind != TrackKind.MOVIE && mappedKind != TrackKind.SHOW) continue
            val ids = parseIds(obj["ids"] as? JsonObject)
            val primary = ids.primary() ?: continue
            out += RemoteItem(
                remoteId = "mdblist:${primary.second}",
                kind = mappedKind,
                ids = ids,
                title = title,
                year = obj.int("year"),
                bucket = "title"
            )
        }
        return out
    }

    override suspend fun refreshTitle(
        auth: TrackerAuth,
        title: TrackingTitle,
        kind: TrackKind
    ): TitleRefresh? {
        if (kind !in capabilities.kinds) return null
        val mediaType = if (kind == TrackKind.MOVIE) "movie" else "show"
        // The single-title history needs a TMDb or MDBList ID and uses TMDb
        // episode numbers. Without one, read the full account state.
        val providerId: Pair<String, String>? = title.ids.tmdb?.let { "tmdb" to it.toString() }
            ?: title.ids.mdblist?.takeIf { it.isNotBlank() }?.let { "mdblist" to it }
        if (providerId == null) return TitleRefresh(findInPull(auth, title, kind))
        val (provider, id) = providerId
        val history = try {
            requestObject("$base/sync/history/$mediaType/$provider/${enc(id)}", auth)
        } catch (e: TrackingApiException) {
            if (e.status == 404) return TitleRefresh(null)
            throw e
        }
        val truncated = (history["truncated"] as? JsonPrimitive)
            ?.contentOrNull?.trim()?.lowercase(Locale.US) == "true"
        val plays = history["plays"] as? JsonArray
            ?: throw TrackingApiException(0, null, "Antwort ungültig")
        if (truncated) return TitleRefresh(findInPull(auth, title, kind))
        val itemKind = if (kind == TrackKind.MOVIE) TrackKind.MOVIE else TrackKind.SHOW
        val watched = linkedSetOf<MediaKey>()
        val watchedAt = linkedMapOf<MediaKey, Long>()
        for (element in plays) {
            val play = element as? JsonObject ?: continue
            val at = epoch(play.str("watched_at"))
            val key = if (itemKind == TrackKind.MOVIE) {
                MediaKey.MOVIE
            } else {
                val season = play.int("season_num") ?: play.int("season") ?: continue
                val number = play.int("episode_num") ?: play.int("number") ?: continue
                if (season <= 0 || number <= 0) continue
                MediaKey(season, number)
            }
            watched += key
            if (at > (watchedAt[key] ?: 0L)) watchedAt[key] = at
        }
        val resume = playbackFor(auth, title, itemKind)
        if (watched.isEmpty() && resume.isEmpty()) return TitleRefresh(null)
        val remoteId = title.ids.primary()?.let { "mdblist:${it.second}" }
            ?: "mdblist:$id"
        return TitleRefresh(
            RemoteItem(
                remoteId = remoteId,
                kind = itemKind,
                ids = title.ids,
                title = title.title,
                year = title.year,
                bucket = "title",
                status = null,
                watched = watched,
                watchedAt = watchedAt,
                resume = resume
            )
        )
    }

    private suspend fun playbackFor(
        auth: TrackerAuth,
        title: TrackingTitle,
        itemKind: TrackKind
    ): List<RemoteResume> {
        val builders = LinkedHashMap<String, ItemBuilder>()
        parsePlayback(requestArray("$base/sync/playback", auth), builders)
        val item = builders.values.firstOrNull { builder ->
            builder.kind == itemKind && idsMatch(title.ids, builder.ids)
        } ?: return emptyList()
        return item.build().resume
    }

    private suspend fun findInPull(
        auth: TrackerAuth,
        title: TrackingTitle,
        kind: TrackKind
    ): RemoteItem? {
        val itemKind = if (kind == TrackKind.MOVIE) TrackKind.MOVIE else TrackKind.SHOW
        val snapshot = pull(auth)
        return snapshot.items.firstOrNull { remote ->
            remote.kind == itemKind && idsMatch(title.ids, remote.ids)
        } ?: snapshot.items.firstOrNull { remote ->
            remote.kind == itemKind && titleScore(title.title, title.year, remote) > 0
        }
    }

    private fun idsMatch(a: TrackingIds, b: TrackingIds): Boolean {
        val pairs: List<Pair<Any?, Any?>> = listOf(
            a.imdb?.takeIf { it.isNotBlank() } to b.imdb?.takeIf { it.isNotBlank() },
            a.tmdb to b.tmdb,
            a.tvdb to b.tvdb,
            a.mal to b.mal,
            a.kitsu to b.kitsu,
            a.mdblist?.takeIf { it.isNotBlank() } to b.mdblist?.takeIf { it.isNotBlank() }
        )
        var shared = false
        for ((x, y) in pairs) {
            if (x != null && y != null) {
                if (x != y) return false
                shared = true
            }
        }
        return shared
    }

    private fun titleScore(localTitle: String, localYear: Int?, remote: RemoteItem): Int {
        val a = normalizedTitle(localTitle)
        val b = normalizedTitle(remote.title)
        if (a.isEmpty() || b.isEmpty() || a != b) return 0
        return when {
            localYear == null || remote.year == null -> 30
            localYear == remote.year -> 32
            abs(localYear - remote.year) <= 1 -> 31
            else -> 0
        }
    }

    private fun normalizedTitle(title: String): String {
        val words = TitleText.words(TitleText.cleanTitle(title)).toMutableList()
        while (words.size > 1 && words.first() in TITLE_ARTICLES) words.removeAt(0)
        return words.joinToString("")
    }

    private suspend fun pushWatched(
        group: List<PushCommand.Watched>,
        auth: TrackerAuth,
        remove: Boolean
    ): List<PushOutcome> {
        if (group.isEmpty()) return emptyList()
        val ref = group.first().ref
        val movie = ref.kind == TrackKind.MOVIE
        val validFlags = group.map { command ->
            if (movie) {
                movieIds(ref.ids).isNotEmpty()
            } else {
                showIds(ref.ids).isNotEmpty() && command.key.season != null && command.key.season > 0 && command.key.number > 0
            }
        }
        if (validFlags.none { it }) {
            return group.map { invalid("Ungültige Zuordnung") }
        }
        val ids = if (movie) movieIds(ref.ids) else showIds(ref.ids)
        val body = if (movie) {
            buildJsonObject {
                putJsonArray("movies") {
                    addJsonObject { put("ids", ids) }
                }
            }
        } else {
            val seasons = LinkedHashMap<Int, LinkedHashSet<Int>>()
            group.forEachIndexed { i, command ->
                if (validFlags[i]) {
                    val season = command.key.season!!
                    seasons.getOrPut(season) { linkedSetOf() }.add(command.key.number)
                }
            }
            buildJsonObject {
                putJsonArray("shows") {
                    addJsonObject {
                        put("ids", ids)
                        putJsonArray("seasons") {
                            seasons.forEach { (season, episodes) ->
                                addJsonObject {
                                    put("number", season)
                                    putJsonArray("episodes") {
                                        episodes.sorted().forEach { episode ->
                                            addJsonObject { put("number", episode) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        val path = if (remove) "/sync/watched/remove" else "/sync/watched"
        val outcomes = ArrayList<PushOutcome>(group.size)
        var requestOutcome: PushOutcome? = null
        if (validFlags.any { it }) {
            requestOutcome = postJson(
                "$base$path",
                body,
                auth,
                group.filterIndexed { i, _ -> validFlags[i] },
                allow409Ok = !remove
            )
        }
        group.indices.forEach { i ->
            outcomes += if (validFlags[i]) requestOutcome ?: PushOutcome(PushStatus.RETRY) else invalid("Ungültige Zuordnung")
        }
        return outcomes
    }

    private suspend fun pushPlayback(command: PushCommand.Playback, auth: TrackerAuth): PushOutcome {
        val ref = command.ref
        val movie = ref.kind == TrackKind.MOVIE
        if (movie) {
            val ids = movieIds(ref.ids)
            if (ids.isEmpty()) return invalid("Ungültige Zuordnung")
            val body = buildJsonObject {
                put("movie", buildJsonObject { put("ids", ids) })
                put("progress", command.percent.coerceIn(0, 100))
                put("app_name", "Nova")
                put("app_version", apiVersion)
            }
            return postJson("$base/v2/scrobble/${scrobblePath(command.signal)}", body, auth, listOf(command))
        }
        val ids = showIds(ref.ids)
        val season = command.key.season
        val episode = command.key.number
        if (ids.isEmpty() || season == null || season <= 0 || episode <= 0) {
            return invalid("Ungültige Zuordnung")
        }
        val body = buildJsonObject {
            put("show", buildJsonObject {
                put("ids", ids)
                put("season", buildJsonObject {
                    put("number", season)
                    put("episode", buildJsonObject { put("number", episode) })
                })
            })
            put("progress", command.percent.coerceIn(0, 100))
            put("app_name", "Nova")
            put("app_version", apiVersion)
        }
        return postJson("$base/v2/scrobble/${scrobblePath(command.signal)}", body, auth, listOf(command))
    }

    private suspend fun postJson(
        url: String,
        body: JsonObject,
        auth: TrackerAuth,
        commands: List<PushCommand>,
        allow409Ok: Boolean = true
    ): PushOutcome {
        return try {
            val raw = Net.apiPostJson(withAuth(url, auth), body.toString(), headers(auth))
            responseOutcome(raw)
        } catch (e: HttpError) {
            outcomeForHttp(e, commands, allow409Ok)
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            PushOutcome(PushStatus.RETRY, message = "Netzwerkfehler")
        } catch (_: Exception) {
            PushOutcome(PushStatus.RETRY, message = "Anfrage fehlgeschlagen")
        }
    }

    /**
     * MDBList answers 200 even when an entry was not matched and echoes it in
     * "not_found". Such an answer is no success.
     */
    private fun responseOutcome(raw: String): PushOutcome {
        val root = runCatching { Net.json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
            ?: return PushOutcome(PushStatus.OK)
        val notFound = root["not_found"] as? JsonObject
        val rejected = notFound?.values?.any { value ->
            when (value) {
                is JsonArray -> value.isNotEmpty()
                is JsonObject -> value.isNotEmpty()
                is JsonPrimitive -> (value.contentOrNull?.toIntOrNull() ?: 0) > 0
                else -> false
            }
        } == true
        if (rejected) {
            return PushOutcome(PushStatus.NOT_FOUND, message = "MDBList hat den Eintrag nicht gefunden")
        }
        val errors = root["errors"] as? JsonArray
        if (errors != null && errors.isNotEmpty()) {
            return PushOutcome(PushStatus.INVALID, message = "MDBList hat den Eintrag abgelehnt")
        }
        return PushOutcome(PushStatus.OK)
    }

    private fun outcomeForHttp(
        e: HttpError,
        commands: List<PushCommand>,
        allow409Ok: Boolean
    ): PushOutcome {
        val status = when {
            e.code == 401 -> PushStatus.AUTH
            e.code == 429 -> PushStatus.RATE_LIMIT
            e.code == 404 -> PushStatus.NOT_FOUND
            e.code == 409 -> {
                val allSucceeded = allow409Ok && commands.all {
                    it is PushCommand.Watched ||
                        (it is PushCommand.Playback && it.signal == PlaybackSignal.STOP)
                }
                if (allSucceeded) PushStatus.OK else PushStatus.INVALID
            }
            e.code in 500..599 -> PushStatus.RETRY
            e.code in 400..499 -> PushStatus.INVALID
            else -> PushStatus.RETRY
        }
        return PushOutcome(
            status = status,
            retryAfterMs = if (status == PushStatus.RATE_LIMIT) {
                e.retryAfterSeconds?.let { it * 1000L }
            } else null,
            message = if (status == PushStatus.OK) null else "HTTP ${e.code}"
        )
    }

    private suspend fun requestObject(url: String, auth: TrackerAuth): JsonObject {
        val raw = request(url, auth)
        return try {
            Net.json.parseToJsonElement(raw).jsonObject
        } catch (_: Exception) {
            throw TrackingApiException(0, null, "Antwort ungültig")
        }
    }

    private suspend fun requestArray(url: String, auth: TrackerAuth): JsonArray {
        val raw = request(url, auth)
        return try {
            Net.json.parseToJsonElement(raw) as JsonArray
        } catch (_: Exception) {
            throw TrackingApiException(0, null, "Antwort ungültig")
        }
    }

    private suspend fun request(url: String, auth: TrackerAuth): String {
        return try {
            Net.apiText(withAuth(url, auth), headers(auth))
        } catch (e: HttpError) {
            throw TrackingApiException(e.code, e.retryAfterSeconds, "HTTP ${e.code}")
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            throw TrackingApiException(0, null, "Netzwerkfehler")
        } catch (_: Exception) {
            throw TrackingApiException(0, null, "Anfrage fehlgeschlagen")
        }
    }

    private fun withAuth(url: String, auth: TrackerAuth): String {
        if (auth !is TrackerAuth.MdbListKey) return url
        val separator = if (url.contains('?')) "&" else "?"
        return "$url${separator}apikey=${enc(auth.key)}"
    }

    private fun headers(auth: TrackerAuth): Map<String, String> = when (auth) {
        is TrackerAuth.Bearer -> mapOf("Authorization" to "Bearer ${auth.accessToken}")
        is TrackerAuth.MdbListKey -> emptyMap()
    }

    private fun parseWatchedPage(root: JsonObject, builders: MutableMap<String, ItemBuilder>) {
        val movies = root["movies"] as? JsonArray ?: JsonArray(emptyList())
        for (element in movies) {
            val entry = element as? JsonObject ?: continue
            val movie = entry["movie"] as? JsonObject ?: entry
            val ids = parseIds(movie["ids"] as? JsonObject)
            val primary = ids.primary() ?: continue
            val builder = builderFor(
                builders, primary, TrackKind.MOVIE, ids,
                movie.str("title").orEmpty(), movie.int("year")
            )
            val at = epoch(entry.str("watched_at") ?: movie.str("watched_at"))
            builder.addWatched(MediaKey.MOVIE, at)
        }
        val episodes = root["episodes"] as? JsonArray ?: JsonArray(emptyList())
        for (element in episodes) {
            val entry = element as? JsonObject ?: continue
            val episode = entry["episode"] as? JsonObject ?: entry
            val show = episode["show"] as? JsonObject ?: entry["show"] as? JsonObject ?: continue
            val ids = parseIds(show["ids"] as? JsonObject)
            val primary = ids.primary() ?: continue
            val season = episode.int("season") ?: continue
            val number = episode.int("number") ?: continue
            if (number <= 0) continue
            val builder = builderFor(
                builders, primary, TrackKind.SHOW, ids,
                show.str("title").orEmpty(), show.int("year")
            )
            builder.addSeason(season)
            val at = epoch(entry.str("watched_at") ?: episode.str("watched_at"))
            builder.addWatched(MediaKey(season, number), at)
        }
        val shows = root["shows"] as? JsonArray ?: JsonArray(emptyList())
        for (element in shows) {
            val entry = element as? JsonObject ?: continue
            val show = entry["show"] as? JsonObject ?: entry
            val ids = parseIds(show["ids"] as? JsonObject)
            val primary = ids.primary() ?: continue
            val showsA = show["seasons"] as? JsonArray
            val entriesA = entry["seasons"] as? JsonArray
            val explicit = parseSeasons(showsA) + parseSeasons(entriesA)
            if (explicit.isEmpty()) continue
            val builder = builderFor(
                builders, primary, TrackKind.SHOW, ids,
                show.str("title").orEmpty(), show.int("year")
            )
            seasonNumbers(showsA).forEach { builder.addSeason(it) }
            seasonNumbers(entriesA).forEach { builder.addSeason(it) }
            explicit.forEach { (key, at) -> builder.addWatched(key, at) }
        }
        val seasons = root["seasons"] as? JsonArray ?: JsonArray(emptyList())
        for (element in seasons) {
            val entry = element as? JsonObject ?: continue
            val show = entry["show"] as? JsonObject ?: entry
            val ids = parseIds(show["ids"] as? JsonObject)
            val primary = ids.primary() ?: continue
            val seasonNumber = entry.int("number") ?: entry.int("season")
            val explicitArray = entry["episodes"] as? JsonArray
            val nestedEntry = entry["seasons"] as? JsonArray
            val nestedShow = show["seasons"] as? JsonArray
            val parsedEpisodes = if (seasonNumber != null && explicitArray != null) {
                parseEpisodes(explicitArray, seasonNumber)
            } else {
                parseSeasons(nestedEntry) + parseSeasons(nestedShow)
            }
            if (parsedEpisodes.isEmpty()) continue
            val builder = builderFor(
                builders, primary, TrackKind.SHOW, ids,
                show.str("title").orEmpty(), show.int("year")
            )
            seasonNumber?.let { if (it > 0) builder.addSeason(it) }
            seasonNumbers(nestedEntry).forEach { builder.addSeason(it) }
            seasonNumbers(nestedShow).forEach { builder.addSeason(it) }
            parsedEpisodes.forEach { (key, at) -> builder.addWatched(key, at) }
        }
    }

    private fun seasonNumbers(seasons: JsonArray?): List<Int> {
        if (seasons == null) return emptyList()
        val out = ArrayList<Int>()
        for (element in seasons) {
            val seasonNumber = when (element) {
                is JsonObject -> element.int("number") ?: element.int("season")
                is JsonPrimitive -> element.intOrNull
                    ?: element.contentOrNull?.toIntOrNull()
                else -> null
            } ?: continue
            if (seasonNumber > 0) out += seasonNumber
        }
        return out
    }

    private fun parseSeasons(seasons: JsonArray?): List<Pair<MediaKey, Long>> {
        if (seasons == null) return emptyList()
        val out = ArrayList<Pair<MediaKey, Long>>()
        for (element in seasons) {
            val seasonObj = element as? JsonObject ?: continue
            val seasonNumber = seasonObj.int("number") ?: seasonObj.int("season") ?: continue
            val episodes = seasonObj["episodes"] as? JsonArray ?: continue
            out += parseEpisodes(episodes, seasonNumber)
        }
        return out
    }

    private fun parseEpisodes(episodes: JsonArray, seasonNumber: Int): List<Pair<MediaKey, Long>> {
        val out = ArrayList<Pair<MediaKey, Long>>()
        for (element in episodes) {
            val entry = element as? JsonObject ?: continue
            val episode = entry["episode"] as? JsonObject ?: entry
            val number = episode.int("number") ?: entry.int("number") ?: continue
            if (number <= 0) continue
            val season = episode.int("season") ?: seasonNumber
            val at = epoch(entry.str("watched_at") ?: episode.str("watched_at"))
            out += MediaKey(season, number) to at
        }
        return out
    }

    private fun parsePlayback(array: JsonArray, builders: MutableMap<String, ItemBuilder>) {
        for (element in array) {
            val obj = element as? JsonObject ?: continue
            val movie = obj["movie"] as? JsonObject
            val show = obj["show"] as? JsonObject
            val titleObj: JsonObject
            val kind: TrackKind
            val key: MediaKey
            if (movie != null) {
                titleObj = movie
                kind = TrackKind.MOVIE
                key = MediaKey.MOVIE
            } else if (show != null) {
                val episode = obj["episode"] as? JsonObject ?: show["episode"] as? JsonObject ?: continue
                val season = episode.int("season") ?: continue
                val number = episode.int("number") ?: continue
                if (number <= 0) continue
                titleObj = show
                kind = TrackKind.SHOW
                key = MediaKey(season, number)
            } else {
                continue
            }
            val ids = parseIds(titleObj["ids"] as? JsonObject)
            val primary = ids.primary() ?: continue
            val progress = obj.doubleVal("progress") ?: continue
            val percent = progress.coerceIn(0.0, 100.0).roundToInt()
            val pausedAt = epoch(obj.str("paused_at") ?: obj.str("updated_at"))
            val builder = findBuilder(builders, ids)
                ?: builderFor(
                    builders, primary, kind, ids,
                    titleObj.str("title").orEmpty(), titleObj.int("year")
                )
            builder.addResume(RemoteResume(key, percent, pausedAt))
        }
    }

    private fun builderFor(
        builders: MutableMap<String, ItemBuilder>,
        primary: Pair<String, String>,
        kind: TrackKind,
        ids: TrackingIds,
        title: String,
        year: Int?
    ): ItemBuilder {
        val mapKey = "${primary.first}:${primary.second}"
        val existing = builders[mapKey]
        if (existing != null) {
            if (existing.title.isBlank() && title.isNotBlank()) existing.title = title
            if (existing.year == null && year != null) existing.year = year
            existing.ids = mergeIds(existing.ids, ids)
            return existing
        }
        return ItemBuilder("mdblist:${primary.second}", kind, ids, title, year).also {
            builders[mapKey] = it
        }
    }

    private fun findBuilder(builders: Map<String, ItemBuilder>, ids: TrackingIds): ItemBuilder? {
        val primary = ids.primary()
        if (primary != null) {
            builders["${primary.first}:${primary.second}"]?.let { return it }
        }
        return builders.values.firstOrNull { builder ->
            (ids.mdblist != null && builder.ids.mdblist == ids.mdblist) ||
                (ids.imdb != null && builder.ids.imdb == ids.imdb) ||
                (ids.tmdb != null && builder.ids.tmdb == ids.tmdb) ||
                (ids.tvdb != null && builder.ids.tvdb == ids.tvdb) ||
                (ids.kitsu != null && builder.ids.kitsu == ids.kitsu) ||
                (ids.mal != null && builder.ids.mal == ids.mal)
        }
    }

    private fun mergeIds(existing: TrackingIds, incoming: TrackingIds) = TrackingIds(
        imdb = existing.imdb ?: incoming.imdb,
        tmdb = existing.tmdb ?: incoming.tmdb,
        tvdb = existing.tvdb ?: incoming.tvdb,
        mal = existing.mal ?: incoming.mal,
        kitsu = existing.kitsu ?: incoming.kitsu,
        mdblist = existing.mdblist ?: incoming.mdblist
    )

    private fun parseIds(obj: JsonObject?): TrackingIds {
        if (obj == null) return TrackingIds()
        return TrackingIds(
            imdb = obj.str("imdb", "imdbid"),
            tmdb = obj.int("tmdb", "tmdbid"),
            tvdb = obj.int("tvdb", "tvdbid"),
            mal = obj.int("mal", "malid"),
            kitsu = obj.int("kitsu", "kitsuid"),
            mdblist = obj.str("mdblist", "mdblistid")
        )
    }

    private fun TrackingIds.primary(): Pair<String, String>? =
        mdblist?.takeIf { it.isNotBlank() }?.let { "mdblist" to it }
            ?: imdb?.takeIf { it.isNotBlank() }?.let { "imdb" to it }
            ?: tmdb?.let { "tmdb" to it.toString() }
            ?: tvdb?.let { "tvdb" to it.toString() }

    private fun movieIds(ids: TrackingIds): JsonObject = buildJsonObject {
        ids.imdb?.takeIf { it.isNotBlank() }?.let { put("imdb", it) }
        ids.tmdb?.let { put("tmdb", it) }
        ids.mdblist?.takeIf { it.isNotBlank() }?.let { put("mdblist", it) }
        ids.kitsu?.let { put("kitsu", it) }
    }

    private fun showIds(ids: TrackingIds): JsonObject = buildJsonObject {
        ids.imdb?.takeIf { it.isNotBlank() }?.let { put("imdb", it) }
        ids.tmdb?.let { put("tmdb", it) }
        ids.tvdb?.let { put("tvdb", it) }
        ids.mdblist?.takeIf { it.isNotBlank() }?.let { put("mdblist", it) }
    }

    private fun scrobblePath(signal: PlaybackSignal): String = when (signal) {
        PlaybackSignal.START -> "start"
        PlaybackSignal.PAUSE -> "pause"
        PlaybackSignal.STOP -> "stop"
    }

    private fun invalid(message: String) = PushOutcome(PushStatus.INVALID, message = message)

    private fun epoch(raw: String?): Long {
        if (raw.isNullOrBlank()) return 0L
        raw.toLongOrNull()?.let { value ->
            return if (value > 10_000_000_000L) value else value * 1000L
        }
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX"
        )
        for (pattern in patterns) {
            try {
                val format = SimpleDateFormat(pattern, Locale.US)
                format.timeZone = TimeZone.getTimeZone("UTC")
                format.isLenient = false
                val date = format.parse(raw) ?: continue
                return date.time
            } catch (_: Exception) {
                // Try the next known ISO form.
            }
        }
        return 0L
    }

    private fun enc(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun JsonObject.str(vararg keys: String): String? {
        for (key in keys) {
            val primitive = this[key] as? JsonPrimitive ?: continue
            val text = primitive.contentOrNull ?: continue
            if (text.isNotBlank() && text != "null") return text
        }
        return null
    }

    private fun JsonObject.int(vararg keys: String): Int? {
        for (key in keys) {
            val primitive = this[key] as? JsonPrimitive ?: continue
            primitive.intOrNull?.let { return it }
            primitive.contentOrNull?.toIntOrNull()?.let { return it }
        }
        return null
    }

    private fun JsonObject.doubleVal(key: String): Double? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        return primitive.doubleOrNull ?: primitive.contentOrNull?.toDoubleOrNull()
    }

    private class ItemBuilder(
        val remoteId: String,
        val kind: TrackKind,
        var ids: TrackingIds,
        var title: String,
        var year: Int?
    ) {
        private val watched = linkedSetOf<MediaKey>()
        private val watchedAt = linkedMapOf<MediaKey, Long>()
        private val resume = linkedMapOf<MediaKey, RemoteResume>()
        private val coveredSeasons = linkedSetOf<Int>()

        fun addWatched(key: MediaKey, at: Long) {
            watched += key
            key.season?.let { if (it > 0) coveredSeasons += it }
            if (at > 0L) watchedAt[key] = at
        }

        fun addSeason(season: Int) {
            if (season > 0) coveredSeasons += season
        }

        fun addResume(value: RemoteResume) {
            value.key.season?.let { if (it > 0) coveredSeasons += it }
            val old = resume[value.key]
            if (old == null || value.pausedAt >= old.pausedAt) {
                resume[value.key] = value
            }
        }

        fun build() = RemoteItem(
            remoteId = remoteId,
            kind = kind,
            ids = ids,
            title = title,
            year = year,
            bucket = "title",
            status = null,
            watched = watched.toSet(),
            watchedAt = watchedAt.toMap(),
            resume = resume.values.toList(),
            coveredSeasons = coveredSeasons.toSet()
        )
    }

    private companion object {
        const val MAX_PAGES = 10_000
        val TITLE_ARTICLES = setOf("der", "die", "das", "the", "a", "an")
    }
}
