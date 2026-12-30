package de.nova.player.tracking

import de.nova.player.core.HttpError
import de.nova.player.core.Net
import de.nova.player.metadata.ServiceEpisode
import java.io.IOException
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

class SimklTracker(
    private val clientId: String,
    private val appName: String = "Nova",
    private val appVersion: String,
    private val now: () -> Long = { System.currentTimeMillis() }
) : TrackerProvider {
    override val service = TrackingService.SIMKL

    override val capabilities = TrackerCapabilities(
        kinds = setOf(TrackKind.MOVIE, TrackKind.SHOW, TrackKind.ANIME),
        status = true,
        resume = true
    )

    private val base = "https://api.simkl.com"

    override suspend fun pull(auth: TrackerAuth): RemoteSnapshot {
        val token = bearerToken(auth) ?: throw TrackingApiException(401, null, "Anmeldung fehlt")
        val builders = LinkedHashMap<String, ItemBuilder>()
        // "full" adds the external IDs and (for shows/anime) the episode
        // lists. Without it the snapshot has only Simkl IDs and no watched
        // episodes, so nothing can be matched or imported.
        fetchCollection(
            "$base/sync/all-items/movies",
            token,
            listOf("extended" to "full")
        ) { root ->
            parseMovies(root, builders)
        }
        fetchEpisodes("$base/sync/all-items/shows", token) { root ->
            parseShows(root, builders)
        }
        fetchEpisodes("$base/sync/all-items/anime", token, animeSeasons = true) { root ->
            parseAnime(root, builders)
        }
        fetchCollection("$base/sync/playback", token) { root ->
            parsePlayback(root, builders)
        }
        return RemoteSnapshot(
            service = TrackingService.SIMKL,
            items = builders.values.map { it.build() },
            fetchedAt = now()
        )
    }

    override suspend fun push(auth: TrackerAuth, commands: List<PushCommand>): List<PushOutcome> {
        if (commands.isEmpty()) return emptyList()
        val token = bearerToken(auth)
            ?: return commands.map { PushOutcome(PushStatus.AUTH, message = "Anmeldung fehlt") }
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
                    results += pushWatched(group, token, remove = false)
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
                    results += pushWatched(group, token, remove = true)
                    index = end
                }
                is PushCommand.Playback -> {
                    results += pushPlayback(command, token)
                    index++
                }
                is PushCommand.Status -> {
                    results += pushStatus(command, token)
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
        val token = bearerToken(auth) ?: return emptyList()
        val type = when (kind) {
            TrackKind.MOVIE -> "movie"
            TrackKind.SHOW -> "tv"
            TrackKind.ANIME -> "anime"
        }
        val url = apiUrl(
            "$base/search/$type",
            listOf("q" to query, "limit" to "10", "extended" to "full")
        )
        val root = requestJson(url, token)
        val out = ArrayList<RemoteItem>()
        for (element in entries(root, type)) {
            val obj = element as? JsonObject ?: continue
            val anyNested = obj["movie"] as? JsonObject
                ?: obj["show"] as? JsonObject
                ?: obj["anime"] as? JsonObject
            val titleObj = obj[type] as? JsonObject ?: anyNested ?: obj
            val idsObj = (titleObj["ids"] as? JsonObject) ?: (obj["ids"] as? JsonObject)
            val info = parseIds(idsObj)
            if (!hasUsableSearchIds(info, kind)) continue
            val title = titleObj.str("title")?.trim().orEmpty().ifBlank {
                obj.str("title")?.trim().orEmpty()
            }
            if (title.isBlank()) continue
            val year = titleObj.int("year") ?: obj.int("year")
            val ids = info.ids
            val bucket = if (kind == TrackKind.ANIME) {
                ids.mal?.let { "mal:$it" }
                    ?: ids.simkl?.let { "simkl:$it" }
                    ?: continue
            } else {
                "title"
            }
            val idPart = info.simkl ?: ids.imdb ?: ids.tmdb?.toString()
                ?: ids.tvdb?.toString() ?: ids.mal?.toString() ?: ids.kitsu?.toString()
                ?: continue
            out += RemoteItem(
                remoteId = "simkl:${kind.name.lowercase(Locale.US)}:$idPart",
                kind = kind,
                ids = ids,
                title = title,
                year = year,
                bucket = bucket
            )
        }
        return out
    }

    override suspend fun refreshTitle(
        auth: TrackerAuth,
        title: TrackingTitle,
        kind: TrackKind
    ): TitleRefresh? {
        val token = bearerToken(auth) ?: throw TrackingApiException(401, null, "Anmeldung fehlt")
        val ids = buildJsonObject {
            title.ids.imdb?.takeIf { it.isNotBlank() }?.let { put("imdb", it) }
            title.ids.tmdb?.let { put("tmdb", it) }
            title.ids.tvdb?.let { put("tvdb", it) }
            title.ids.mal?.let { put("mal", it) }
            title.ids.kitsu?.let { put("kitsu", it) }
            title.ids.simkl?.let { put("simkl", it) }
        }
        val body = buildJsonArray {
            addJsonObject {
                put("ids", ids)
                put("title", title.title)
                title.year?.let { put("year", it) }
                put(
                    "type",
                    when (kind) {
                        TrackKind.MOVIE -> "movie"
                        TrackKind.SHOW -> "show"
                        TrackKind.ANIME -> "anime"
                    }
                )
            }
        }
        val root = requestPostJson(
            apiUrl("$base/sync/watched", listOf("extended" to "episodes")),
            body.toString(),
            token
        )
        val array = root as? JsonArray ?: throw TrackingApiException(0, null, "Antwort ungültig")
        val entry = array.firstOrNull() as? JsonObject
            ?: throw TrackingApiException(0, null, "Antwort ungültig")
        val result = (entry["result"] as? JsonPrimitive)?.contentOrNull
        val rawStatus = entry.str("list")
        // Simkl answers result=false with a simkl ID when it matched the IDs
        // but the title is not in the user's library yet. Keep that match so
        // the title can be bound and later pushed with its IDs.
        if (result == "not_found") {
            return TitleRefresh(null)
        }
        if (result != "true" && result != "false" && rawStatus == null) {
            throw TrackingApiException(0, null, "Antwort ungültig")
        }
        val simkl = entry.int("simkl") ?: title.ids.simkl
        val outIds = title.ids.copy(simkl = simkl)
        val bucket = when {
            kind == TrackKind.ANIME && outIds.mal != null -> "mal:${outIds.mal}"
            kind == TrackKind.ANIME -> "simkl:${simkl ?: outIds.tmdb ?: outIds.imdb.orEmpty()}"
            else -> "title"
        }
        val idPart = simkl?.toString() ?: outIds.imdb
            ?: outIds.tmdb?.toString() ?: outIds.tvdb?.toString()
            ?: outIds.mal?.toString() ?: title.title
        val watched = linkedSetOf<MediaKey>()
        val watchedAt = linkedMapOf<MediaKey, Long>()
        if (kind == TrackKind.MOVIE) {
            val rawAt = entry.str("last_watched_at")
            val status = watchStatus(rawStatus)
            if (result == "true" || status == WatchStatus.COMPLETED || rawAt != null) {
                watched += MediaKey.MOVIE
                val at = epoch(rawAt)
                if (at > 0L) watchedAt[MediaKey.MOVIE] = at
            }
        } else {
            if (kind == TrackKind.ANIME) {
                val tvdbMap = linkedMapOf<MediaKey, ServiceEpisode>()
                val source = entry["show"] as? JsonObject ?: entry["anime"] as? JsonObject ?: entry
                for (parsed in parseAnimeEpisodes(source, entry)) {
                    parsed.tvdb?.let { tvdbMap[parsed.key] = it }
                    if (!parsed.watched) continue
                    watched += parsed.key
                    if (parsed.at > 0L) watchedAt[parsed.key] = parsed.at
                }
                val tvdbSeasons = parseTvdbSeasons(source, entry)
                val coveredSeasons = (tvdbSeasons + tvdbMap.values.map { it.season })
                    .filter { it > 0 }.toSet()
                return TitleRefresh(
                    RemoteItem(
                        remoteId = "simkl:${kind.name.lowercase(Locale.US)}:$idPart",
                        kind = kind,
                        ids = outIds,
                        title = title.title,
                        year = title.year,
                        bucket = bucket,
                        status = watchStatus(rawStatus),
                        watched = watched,
                        watchedAt = watchedAt,
                        tvdbEpisodes = tvdbMap,
                        mappedTvdbSeasons = tvdbSeasons,
                        coveredSeasons = coveredSeasons,
                        episodeCount = (entry.int("total_episodes_count")
                            ?: source.int("total_episodes_count"))?.takeIf { it > 0 }
                    )
                )
            }
            for ((key, at) in parseWatchedEpisodes(entry, kind)) {
                watched += key
                if (at > 0L) watchedAt[key] = at
            }
        }
        return TitleRefresh(
            RemoteItem(
                remoteId = "simkl:${kind.name.lowercase(Locale.US)}:$idPart",
                kind = kind,
                ids = outIds,
                title = title.title,
                year = title.year,
                bucket = bucket,
                status = watchStatus(rawStatus),
                watched = watched,
                watchedAt = watchedAt
            )
        )
    }

    private fun parseWatchedEpisodes(entry: JsonObject, kind: TrackKind): List<Pair<MediaKey, Long>> {
        val out = ArrayList<Pair<MediaKey, Long>>()
        fun add(number: Int, season: Int?, ep: JsonObject, parent: JsonObject) {
            if (number <= 0) return
            val rawAt = ep.str("last_watched_at") ?: ep.str("watched_at")
                ?: parent.str("last_watched_at") ?: parent.str("watched_at")
            val isWatched = ep.bool("watched") == true || parent.bool("watched") == true || rawAt != null
            if (!isWatched) return
            val key = if (kind == TrackKind.ANIME) MediaKey(null, number)
            else MediaKey(season ?: 1, number)
            out += key to epoch(rawAt)
        }
        val seasons = entry["seasons"] as? JsonArray
        if (seasons != null) {
            for (seasonElement in seasons) {
                val seasonObj = seasonElement as? JsonObject ?: continue
                val seasonNumber = seasonObj.int("number") ?: seasonObj.int("season") ?: 1
                val episodes = seasonObj["episodes"] as? JsonArray ?: continue
                for (episodeElement in episodes) {
                    val episodeEntry = episodeElement as? JsonObject ?: continue
                    val episode = episodeEntry["episode"] as? JsonObject ?: episodeEntry
                    val number = episode.int("number") ?: episodeEntry.int("number") ?: continue
                    add(number, seasonNumber, episode, episodeEntry)
                }
            }
        }
        val flat = entry["episodes"] as? JsonArray
        if (flat != null) {
            for (episodeElement in flat) {
                val episodeEntry = episodeElement as? JsonObject ?: continue
                val episode = episodeEntry["episode"] as? JsonObject ?: episodeEntry
                val number = episode.int("number") ?: episodeEntry.int("number") ?: continue
                add(number, null, episode, episodeEntry)
            }
        }
        return out
    }

    private suspend fun fetchEpisodes(
        path: String,
        token: String,
        animeSeasons: Boolean = false,
        onRoot: (JsonElement) -> Unit
    ) {
        val extended = if (animeSeasons) "full_anime_seasons" else "full"
        val variants = buildList {
            add(
                listOf(
                    "extended" to extended,
                    "episode_watched_at" to "yes",
                    "include_all_episodes" to "yes"
                )
            )
            // A very large library can hit the episode limit. "original"
            // returns only recorded episodes and is much smaller.
            add(
                listOf(
                    "extended" to extended,
                    "episode_watched_at" to "yes",
                    "include_all_episodes" to "original"
                )
            )
            // Older API versions may not know full_anime_seasons.
            if (animeSeasons) add(
                listOf(
                    "extended" to "full",
                    "episode_watched_at" to "yes",
                    "include_all_episodes" to "original"
                )
            )
        }
        var failure: TrackingApiException? = null
        for (extra in variants) {
            try {
                fetchCollection(path, token, extra, onRoot)
                return
            } catch (e: TrackingApiException) {
                if (e.status != 400) throw e
                failure = e
            }
        }
        throw failure ?: TrackingApiException(0, null, "Anfrage fehlgeschlagen")
    }

    private suspend fun fetchCollection(
        path: String,
        token: String,
        extra: List<Pair<String, String>> = emptyList(),
        onRoot: (JsonElement) -> Unit
    ) {
        val seenCursors = HashSet<String>()
        var cursor: String? = null
        var pages = 0
        while (pages < MAX_PAGES) {
            pages++
            val params = extra + cursor?.let { listOf("cursor" to it) }.orEmpty()
            val root = requestJson(apiUrl(path, params), token)
            onRoot(root)
            val next = nextCursor(root)
            if (next == null || !seenCursors.add(next)) break
            cursor = next
        }
    }

    private suspend fun requestJson(url: String, token: String): JsonElement {
        val raw = try {
            Net.apiText(url, headers(token))
        } catch (e: HttpError) {
            throw TrackingApiException(e.code, e.retryAfterSeconds, "HTTP ${e.code}")
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            throw TrackingApiException(0, null, "Netzwerkfehler")
        } catch (_: Exception) {
            throw TrackingApiException(0, null, "Anfrage fehlgeschlagen")
        }
        return try {
            Net.json.parseToJsonElement(raw)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            throw TrackingApiException(0, null, "Antwort ungültig")
        }
    }

    private suspend fun requestPostJson(url: String, body: String, token: String): JsonElement {
        val raw = try {
            Net.apiPostJson(url, body, headers(token))
        } catch (e: HttpError) {
            throw TrackingApiException(e.code, e.retryAfterSeconds, "HTTP ${e.code}")
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            throw TrackingApiException(0, null, "Netzwerkfehler")
        } catch (_: Exception) {
            throw TrackingApiException(0, null, "Anfrage fehlgeschlagen")
        }
        return try {
            Net.json.parseToJsonElement(raw)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            throw TrackingApiException(0, null, "Antwort ungültig")
        }
    }

    private suspend fun postJson(
        path: String,
        body: JsonObject,
        token: String
    ): PushOutcome {
        return try {
            Net.apiPostJson(apiUrl("$base$path"), body.toString(), headers(token))
            PushOutcome(PushStatus.OK)
        } catch (e: HttpError) {
            outcomeForHttp(e)
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            PushOutcome(PushStatus.RETRY, message = "Netzwerkfehler")
        } catch (_: Exception) {
            PushOutcome(PushStatus.RETRY, message = "Anfrage fehlgeschlagen")
        }
    }

    /**
     * Simkl answers 200/201 even when nothing was stored and lists the entries
     * it could not resolve under "not_found". Such an answer is no success.
     */
    private suspend fun postHistory(path: String, body: JsonObject, token: String): PushOutcome {
        return try {
            val raw = Net.apiPostJson(apiUrl("$base$path"), body.toString(), headers(token))
            historyOutcome(raw)
        } catch (e: HttpError) {
            outcomeForHttp(e)
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            PushOutcome(PushStatus.RETRY, message = "Netzwerkfehler")
        } catch (_: Exception) {
            PushOutcome(PushStatus.RETRY, message = "Anfrage fehlgeschlagen")
        }
    }

    private fun historyOutcome(raw: String): PushOutcome {
        val root = runCatching { Net.json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
            ?: return PushOutcome(PushStatus.OK)
        val notFound = root["not_found"] as? JsonObject ?: return PushOutcome(PushStatus.OK)
        val missing = notFound.values.any { value ->
            when (value) {
                is JsonArray -> value.isNotEmpty()
                is JsonObject -> value.isNotEmpty()
                is JsonPrimitive -> (value.contentOrNull?.toIntOrNull() ?: 0) > 0
                else -> false
            }
        }
        return if (missing) {
            PushOutcome(PushStatus.NOT_FOUND, message = "Simkl hat den Eintrag nicht gefunden")
        } else PushOutcome(PushStatus.OK)
    }

    private fun outcomeForHttp(e: HttpError): PushOutcome {
        val status = when {
            e.code == 401 -> PushStatus.AUTH
            e.code == 429 -> PushStatus.RATE_LIMIT
            e.code == 409 -> PushStatus.OK
            e.code == 403 -> PushStatus.RETRY
            e.code == 404 -> PushStatus.NOT_FOUND
            e.code in 400..499 -> PushStatus.INVALID
            e.code in 500..599 -> PushStatus.RETRY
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

    private suspend fun pushWatched(
        group: List<PushCommand.Watched>,
        token: String,
        remove: Boolean
    ): List<PushOutcome> {
        if (group.isEmpty()) return emptyList()
        val ref = group.first().ref
        val validFlags = group.map { command -> validHistoryKey(ref, command.key) }
        if (validFlags.none { it }) {
            return group.map { invalid("Ungültige Zuordnung") }
        }
        val body = historyBody(ref, group, validFlags, remove)
        val path = if (remove) "/sync/history/remove" else "/sync/history"
        val requestOutcome = postHistory(path, body, token)
        return group.indices.map { i ->
            if (validFlags[i]) requestOutcome else invalid("Ungültige Zuordnung")
        }
    }

    private fun historyBody(
        ref: RemoteRef,
        group: List<PushCommand.Watched>,
        validFlags: List<Boolean>,
        remove: Boolean
    ): JsonObject {
        return when (ref.kind) {
            TrackKind.MOVIE -> {
                val ids = movieIds(ref.ids)
                val watchedAt = group.indices.firstOrNull { validFlags[it] }
                    ?.let { group[it].watchedAt } ?: 0L
                buildJsonObject {
                    putJsonArray("movies") {
                        addJsonObject {
                            put("ids", ids)
                            if (!remove) {
                                ref.title.takeIf { it.isNotBlank() }?.let { put("title", it) }
                                ref.year?.let { put("year", it) }
                                put("watched_at", iso(watchedAt))
                            }
                        }
                    }
                }
            }
            TrackKind.SHOW -> {
                val seasons = LinkedHashMap<Int, LinkedHashSet<Int>>()
                group.forEachIndexed { i, command ->
                    if (!validFlags[i]) return@forEachIndexed
                    val season = command.key.season ?: return@forEachIndexed
                    seasons.getOrPut(season) { linkedSetOf() }.add(command.key.number)
                }
                val ids = showIds(ref.ids)
                buildJsonObject {
                    putJsonArray("shows") {
                        addJsonObject {
                            put("ids", ids)
                            ref.title.takeIf { it.isNotBlank() }?.let { put("title", it) }
                            ref.year?.let { put("year", it) }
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
            TrackKind.ANIME -> {
                val episodes = LinkedHashSet<Int>()
                group.forEachIndexed { i, command ->
                    if (validFlags[i]) episodes += command.key.number
                }
                buildJsonObject {
                    putJsonArray("anime") {
                        addJsonObject {
                            put("ids", animeIds(ref.ids))
                            ref.title.takeIf { it.isNotBlank() }?.let { put("title", it) }
                            ref.year?.let { put("year", it) }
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

    private suspend fun pushPlayback(command: PushCommand.Playback, token: String): PushOutcome {
        val ref = command.ref
        val body = when (ref.kind) {
            TrackKind.MOVIE -> {
                val ids = movieIds(ref.ids)
                if (ids.isEmpty()) return invalid("Ungültige Zuordnung")
                buildJsonObject {
                    put("progress", command.percent.coerceIn(0, 100))
                    put("movie", buildJsonObject { put("ids", ids) })
                }
            }
            TrackKind.SHOW -> {
                val ids = showIds(ref.ids)
                val season = command.key.season
                val number = command.key.number
                if (ids.isEmpty() || season == null || season <= 0 || number <= 0) {
                    return invalid("Ungültige Zuordnung")
                }
                buildJsonObject {
                    put("progress", command.percent.coerceIn(0, 100))
                    put("show", buildJsonObject {
                        put("ids", ids)
                        put("title", ref.title)
                        ref.year?.let { put("year", it) }
                    })
                    put("episode", buildJsonObject {
                        put("season", season)
                        put("number", number)
                    })
                }
            }
            TrackKind.ANIME -> {
                val ids = animeIds(ref.ids)
                val number = command.key.number
                if (ids.isEmpty() || number <= 0) {
                    return invalid("Ungültige Zuordnung")
                }
                buildJsonObject {
                    put("progress", command.percent.coerceIn(0, 100))
                    put("anime", buildJsonObject { put("ids", ids) })
                    put("episode", buildJsonObject { put("number", number) })
                }
            }
        }
        return postJson("/scrobble/${scrobblePath(command.signal)}", body, token)
    }

    private suspend fun pushStatus(command: PushCommand.Status, token: String): PushOutcome {
        val wire = wireStatus(command.status) ?: return invalid("Ungültiger Status")
        val ref = command.ref
        val collection: String
        val ids: JsonObject
        when (ref.kind) {
            TrackKind.MOVIE -> {
                collection = "movies"
                ids = movieIds(ref.ids)
            }
            TrackKind.SHOW -> {
                collection = "shows"
                ids = showIds(ref.ids)
            }
            TrackKind.ANIME -> {
                collection = "anime"
                ids = animeIds(ref.ids)
            }
        }
        if (ids.isEmpty()) return invalid("Ungültige Zuordnung")
        val body = buildJsonObject {
            putJsonArray(collection) {
                addJsonObject {
                    put("ids", ids)
                    put("to", wire)
                }
            }
        }
        return postJson("/sync/add-to-list", body, token)
    }

    private fun validHistoryKey(ref: RemoteRef, key: MediaKey): Boolean = when (ref.kind) {
        TrackKind.MOVIE -> movieIds(ref.ids).isNotEmpty() && key.isMovie
        TrackKind.SHOW -> showIds(ref.ids).isNotEmpty() &&
            key.season != null && key.season > 0 && key.number > 0
        TrackKind.ANIME -> hasAnimeId(ref.ids) && key.number > 0
    }

    private fun animeIds(ids: TrackingIds): JsonObject = buildJsonObject {
        ids.mal?.takeIf { it > 0 }?.let { put("mal", it) }
        ids.simkl?.takeIf { it > 0 }?.let { put("simkl", it) }
    }

    private fun hasAnimeId(ids: TrackingIds): Boolean =
        (ids.mal != null && ids.mal > 0) || (ids.simkl != null && ids.simkl > 0)

    private fun parseMovies(root: JsonElement, builders: MutableMap<String, ItemBuilder>) {
        for (element in entries(root, "movies")) {
            val entry = element as? JsonObject ?: continue
            val movie = entry["movie"] as? JsonObject ?: entry
            val idsObj = (movie["ids"] as? JsonObject) ?: (entry["ids"] as? JsonObject)
            val info = parseIds(idsObj)
            val title = movie.str("title") ?: entry.str("title") ?: ""
            val year = movie.int("year") ?: entry.int("year")
            val rawStatus = entry.str("status") ?: movie.str("status")
            val builder = builderFor(
                builders, info, TrackKind.MOVIE, title, year, watchStatus(rawStatus)
            ) ?: continue
            val rawAt = entry.str("last_watched_at") ?: movie.str("last_watched_at")
                ?: entry.str("watched_at") ?: movie.str("watched_at")
            if (rawStatus.equals("completed", ignoreCase = true) || rawAt != null) {
                builder.addWatched(MediaKey.MOVIE, epoch(rawAt))
            }
        }
    }

    private fun parseShows(root: JsonElement, builders: MutableMap<String, ItemBuilder>) {
        for (element in entries(root, "shows")) {
            val entry = element as? JsonObject ?: continue
            val show = entry["show"] as? JsonObject ?: entry
            val idsObj = (show["ids"] as? JsonObject) ?: (entry["ids"] as? JsonObject)
            val info = parseIds(idsObj)
            val title = show.str("title") ?: entry.str("title") ?: ""
            val year = show.int("year") ?: entry.int("year")
            val rawStatus = entry.str("status") ?: show.str("status")
            val builder = builderFor(
                builders, info, TrackKind.SHOW, title, year, watchStatus(rawStatus)
            ) ?: continue
            parseShowSeasons(show, entry).forEach { builder.addSeason(it) }
            for ((key, at) in parseShowEpisodes(show, entry)) {
                key.season?.let { builder.addSeason(it) }
                builder.addWatched(key, at)
            }
        }
    }

    private fun parseAnime(root: JsonElement, builders: MutableMap<String, ItemBuilder>) {
        for (element in entries(root, "anime")) {
            val entry = element as? JsonObject ?: continue
            // /sync/all-items/anime nests the media object under "show".
            val anime = entry["show"] as? JsonObject ?: entry["anime"] as? JsonObject ?: entry
            val idsObj = (anime["ids"] as? JsonObject) ?: (entry["ids"] as? JsonObject)
            val info = parseIds(idsObj)
            val title = anime.str("title") ?: entry.str("title") ?: ""
            val year = anime.int("year") ?: entry.int("year")
            val rawStatus = entry.str("status") ?: anime.str("status")
            val builder = builderFor(
                builders, info, TrackKind.ANIME, title, year, watchStatus(rawStatus)
            ) ?: continue
            val tvdbSeasons = parseTvdbSeasons(anime, entry)
            if (tvdbSeasons.isNotEmpty()) builder.mappedTvdbSeasons = tvdbSeasons
            tvdbSeasons.forEach { builder.addSeason(it) }
            (entry.int("total_episodes_count") ?: anime.int("total_episodes_count"))
                ?.takeIf { it > 0 }?.let { builder.episodeCount = it }
            for (parsed in parseAnimeEpisodes(anime, entry)) {
                parsed.tvdb?.let {
                    builder.addTvdb(parsed.key, it)
                    builder.addSeason(it.season)
                }
                if (parsed.watched) builder.addWatched(parsed.key, parsed.at)
            }
        }
    }

    private fun parseTvdbSeasons(anime: JsonObject, entry: JsonObject): List<Int> {
        val arrays = buildList {
            (anime["mapped_tvdb_seasons"] as? JsonArray)?.let(::add)
            if (entry !== anime) (entry["mapped_tvdb_seasons"] as? JsonArray)?.let(::add)
        }
        val out = linkedSetOf<Int>()
        for (array in arrays) {
            for (element in array) {
                val value = (element as? JsonPrimitive)?.intOrNull
                    ?: (element as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
                if (value != null) out += value
            }
        }
        return out.toList()
    }

    private fun parseShowSeasons(show: JsonObject, entry: JsonObject): Set<Int> {
        val out = linkedSetOf<Int>()
        val seasonsArrays = buildList {
            (show["seasons"] as? JsonArray)?.let(::add)
            if (entry !== show) (entry["seasons"] as? JsonArray)?.let(::add)
        }
        for (seasons in seasonsArrays) {
            for (seasonElement in seasons) {
                val seasonObj = seasonElement as? JsonObject ?: continue
                val seasonNumber = seasonObj.int("number") ?: seasonObj.int("season") ?: continue
                if (seasonNumber > 0) out += seasonNumber
            }
        }
        return out
    }

    private fun parseShowEpisodes(show: JsonObject, entry: JsonObject): List<Pair<MediaKey, Long>> {
        val out = ArrayList<Pair<MediaKey, Long>>()
        val seasonsArrays = buildList {
            (show["seasons"] as? JsonArray)?.let(::add)
            if (entry !== show) (entry["seasons"] as? JsonArray)?.let(::add)
        }
        for (seasons in seasonsArrays) {
            for (seasonElement in seasons) {
                val seasonObj = seasonElement as? JsonObject ?: continue
                val seasonNumber = seasonObj.int("number") ?: seasonObj.int("season") ?: continue
                val episodes = seasonObj["episodes"] as? JsonArray ?: continue
                for (episodeElement in episodes) {
                    val episodeEntry = episodeElement as? JsonObject ?: continue
                    val episode = episodeEntry["episode"] as? JsonObject ?: episodeEntry
                    val number = episode.int("number") ?: episodeEntry.int("number") ?: continue
                    if (number <= 0) continue
                    val season = episode.int("season") ?: seasonNumber
                    if (!isWatched(episodeEntry, episode)) continue
                    val at = epoch(watchedAt(episodeEntry, episode))
                    out += MediaKey(season, number) to at
                }
            }
        }
        return out
    }

    private data class ParsedAnimeEpisode(
        val key: MediaKey,
        val watched: Boolean,
        val at: Long,
        val tvdb: ServiceEpisode?
    )

    private fun parseAnimeEpisodes(anime: JsonObject, entry: JsonObject): List<ParsedAnimeEpisode> {
        val byKey = LinkedHashMap<MediaKey, ParsedAnimeEpisode>()
        fun addEpisode(episodeEntry: JsonObject, episode: JsonObject, number: Int) {
            if (number <= 0) return
            val key = MediaKey(null, number)
            val old = byKey[key]
            val tvdbObj = episode["tvdb"] as? JsonObject ?: episodeEntry["tvdb"] as? JsonObject
            val tvdb = tvdbObj?.let {
                val season = it.int("season") ?: 0
                val ep = it.int("episode") ?: it.int("number") ?: 0
                if (season >= 0 && ep > 0) ServiceEpisode(season, ep) else null
            } ?: old?.tvdb
            val watched = old?.watched == true || isWatched(episodeEntry, episode)
            val at = maxOf(
                old?.at ?: 0L,
                if (watched) epoch(watchedAt(episodeEntry, episode)) else 0L
            )
            byKey[key] = ParsedAnimeEpisode(key, watched, at, tvdb)
        }
        val episodeArrays = buildList {
            (anime["episodes"] as? JsonArray)?.let(::add)
            if (entry !== anime) (entry["episodes"] as? JsonArray)?.let(::add)
        }
        for (episodes in episodeArrays) {
            for (episodeElement in episodes) {
                val episodeEntry = episodeElement as? JsonObject ?: continue
                val episode = episodeEntry["episode"] as? JsonObject ?: episodeEntry
                val number = episode.int("number") ?: episodeEntry.int("number") ?: continue
                addEpisode(episodeEntry, episode, number)
            }
        }
        val seasonsArrays = buildList {
            (anime["seasons"] as? JsonArray)?.let(::add)
            if (entry !== anime) (entry["seasons"] as? JsonArray)?.let(::add)
        }
        for (seasons in seasonsArrays) {
            for (seasonElement in seasons) {
                val seasonObj = seasonElement as? JsonObject ?: continue
                val episodes = seasonObj["episodes"] as? JsonArray ?: continue
                for (episodeElement in episodes) {
                    val episodeEntry = episodeElement as? JsonObject ?: continue
                    val episode = episodeEntry["episode"] as? JsonObject ?: episodeEntry
                    val number = episode.int("number") ?: episodeEntry.int("number") ?: continue
                    addEpisode(episodeEntry, episode, number)
                }
            }
        }
        return byKey.values.toList()
    }

    private fun isWatched(entry: JsonObject, episode: JsonObject): Boolean {
        if (watchedAt(entry, episode) != null) return true
        return entry.bool("watched") == true ||
            episode.bool("watched") == true ||
            entry.bool("is_watched") == true ||
            episode.bool("is_watched") == true
    }

    private fun watchedAt(entry: JsonObject, episode: JsonObject): String? =
        episode.str("last_watched_at") ?: episode.str("watched_at") ?:
            entry.str("last_watched_at") ?: entry.str("watched_at")

    private fun parsePlayback(root: JsonElement, builders: MutableMap<String, ItemBuilder>) {
        for (element in playbackEntries(root)) {
            val obj = element as? JsonObject ?: continue
            val movie = obj["movie"] as? JsonObject
            val show = obj["show"] as? JsonObject
            val anime = obj["anime"] as? JsonObject
            val titleObj: JsonObject
            val kind: TrackKind
            val key: MediaKey
            when {
                movie != null -> {
                    titleObj = movie
                    kind = TrackKind.MOVIE
                    key = MediaKey.MOVIE
                }
                show != null -> {
                    val episode = obj["episode"] as? JsonObject
                        ?: show["episode"] as? JsonObject
                        ?: continue
                    val season = episode.int("season") ?: continue
                    val number = episode.int("number") ?: continue
                    if (number <= 0) continue
                    titleObj = show
                    kind = TrackKind.SHOW
                    key = MediaKey(season, number)
                }
                anime != null -> {
                    val episode = obj["episode"] as? JsonObject
                        ?: anime["episode"] as? JsonObject
                        ?: continue
                    val number = episode.int("number") ?: continue
                    if (number <= 0) continue
                    titleObj = anime
                    kind = TrackKind.ANIME
                    key = MediaKey(null, number)
                }
                else -> continue
            }
            val idsObj = (titleObj["ids"] as? JsonObject) ?: (obj["ids"] as? JsonObject)
            val info = parseIds(idsObj)
            val progress = obj.doubleVal("progress") ?: titleObj.doubleVal("progress") ?: continue
            val percent = progress.coerceIn(0.0, 100.0).roundToInt()
            val pausedAt = epoch(
                obj.str("paused_at") ?: obj.str("updated_at") ?: obj.str("watched_at")
            )
            val builder = findBuilder(builders, info, kind)
                ?: builderFor(
                    builders,
                    info,
                    kind,
                    titleObj.str("title") ?: obj.str("title").orEmpty(),
                    titleObj.int("year") ?: obj.int("year"),
                    null
                )
                ?: continue
            builder.addResume(RemoteResume(key, percent, pausedAt))
        }
    }

    private fun builderFor(
        builders: MutableMap<String, ItemBuilder>,
        info: IdsInfo,
        kind: TrackKind,
        title: String,
        year: Int?,
        status: WatchStatus?
    ): ItemBuilder? {
        val baseKey = primaryKey(info, kind) ?: return null
        val key = "${kind.name}:$baseKey"
        val existing = builders[key]
        if (existing != null) {
            if (existing.title.isBlank() && title.isNotBlank()) existing.title = title
            if (existing.year == null && year != null) existing.year = year
            if (status != null) existing.status = status
            existing.ids = mergeIds(existing.ids, info.ids)
            return existing
        }
        // Keep every external ID for matching. Anime writes still send only
        // the MAL and Simkl IDs through animeIds().
        val outIds = info.ids
        val bucket = when {
            kind == TrackKind.ANIME && info.ids.mal != null -> "mal:${info.ids.mal}"
            kind == TrackKind.ANIME -> "simkl:${info.simkl ?: baseKey.substringAfter(':')}"
            else -> "title"
        }
        val idPart = info.simkl ?: outIds.imdb ?: outIds.tmdb?.toString()
            ?: outIds.tvdb?.toString() ?: outIds.mal?.toString() ?: outIds.kitsu?.toString()
            ?: baseKey.substringAfter(':')
        val builder = ItemBuilder(
            remoteId = "simkl:${kind.name.lowercase(Locale.US)}:$idPart",
            kind = kind,
            ids = outIds,
            title = title,
            year = year,
            bucket = bucket,
            status = status
        )
        builders[key] = builder
        return builder
    }

    private fun findBuilder(
        builders: Map<String, ItemBuilder>,
        info: IdsInfo,
        kind: TrackKind
    ): ItemBuilder? {
        primaryKey(info, kind)?.let { builders["${kind.name}:$it"] }
            ?.takeIf { it.kind == kind }
            ?.let { return it }
        return builders.values.firstOrNull { builder ->
            builder.kind == kind && (
                (info.ids.imdb != null && builder.ids.imdb == info.ids.imdb) ||
                    (info.ids.tmdb != null && builder.ids.tmdb == info.ids.tmdb) ||
                    (info.ids.tvdb != null && builder.ids.tvdb == info.ids.tvdb) ||
                    (info.ids.mal != null && builder.ids.mal == info.ids.mal) ||
                    (info.ids.kitsu != null && builder.ids.kitsu == info.ids.kitsu)
                )
        }
    }

    private fun parseIds(obj: JsonObject?): IdsInfo {
        if (obj == null) return IdsInfo(TrackingIds(), null)
        val simkl = obj.str("simkl", "simkl_id", "simklid")
        return IdsInfo(
            ids = TrackingIds(
                imdb = obj.str("imdb", "imdbid"),
                tmdb = obj.int("tmdb", "tmdbid"),
                tvdb = obj.int("tvdb", "tvdbid"),
                mal = obj.int("mal", "malid"),
                kitsu = obj.int("kitsu", "kitsuid"),
                simkl = simkl?.toIntOrNull()
            ),
            simkl = simkl
        )
    }

    private fun hasUsableSearchIds(info: IdsInfo, kind: TrackKind): Boolean {
        // Search results carry only the Simkl ID, a slug and sometimes TMDB.
        if (info.simkl != null) return true
        val ids = info.ids
        if (kind == TrackKind.ANIME) return ids.mal != null
        return ids.imdb != null || ids.tmdb != null || ids.tvdb != null ||
            ids.mal != null || ids.kitsu != null
    }

    private fun primaryKey(info: IdsInfo, kind: TrackKind): String? {
        val ids = info.ids
        if (kind == TrackKind.ANIME) {
            ids.mal?.let { return "mal:$it" }
            info.simkl?.takeIf { it.isNotBlank() }?.let { return "simkl:$it" }
            ids.imdb?.takeIf { it.isNotBlank() }?.let { return "imdb:$it" }
            ids.tmdb?.let { return "tmdb:$it" }
            ids.tvdb?.let { return "tvdb:$it" }
            ids.kitsu?.let { return "kitsu:$it" }
            return null
        }
        info.simkl?.takeIf { it.isNotBlank() }?.let { return "simkl:$it" }
        ids.imdb?.takeIf { it.isNotBlank() }?.let { return "imdb:$it" }
        ids.tmdb?.let { return "tmdb:$it" }
        ids.tvdb?.let { return "tvdb:$it" }
        ids.mal?.let { return "mal:$it" }
        ids.kitsu?.let { return "kitsu:$it" }
        return null
    }

    private fun mergeIds(existing: TrackingIds, incoming: TrackingIds) = TrackingIds(
        imdb = existing.imdb ?: incoming.imdb,
        tmdb = existing.tmdb ?: incoming.tmdb,
        tvdb = existing.tvdb ?: incoming.tvdb,
        mal = existing.mal ?: incoming.mal,
        kitsu = existing.kitsu ?: incoming.kitsu,
        mdblist = existing.mdblist ?: incoming.mdblist,
        simkl = existing.simkl ?: incoming.simkl
    )

    private fun movieIds(ids: TrackingIds): JsonObject = buildJsonObject {
        ids.imdb?.takeIf { it.isNotBlank() }?.let { put("imdb", it) }
        ids.tmdb?.let { put("tmdb", it) }
        ids.tvdb?.let { put("tvdb", it) }
        ids.mal?.let { put("mal", it) }
        ids.kitsu?.let { put("kitsu", it) }
        ids.simkl?.let { put("simkl", it) }
    }

    private fun showIds(ids: TrackingIds): JsonObject = buildJsonObject {
        ids.imdb?.takeIf { it.isNotBlank() }?.let { put("imdb", it) }
        ids.tmdb?.let { put("tmdb", it) }
        ids.tvdb?.let { put("tvdb", it) }
        ids.mal?.let { put("mal", it) }
        ids.kitsu?.let { put("kitsu", it) }
        ids.simkl?.let { put("simkl", it) }
    }

    private fun wireStatus(status: WatchStatus): String? = when (status) {
        WatchStatus.WATCHING -> "watching"
        WatchStatus.COMPLETED -> "completed"
        WatchStatus.ON_HOLD -> "hold"
        WatchStatus.DROPPED -> "dropped"
        WatchStatus.PLAN_TO_WATCH -> "plantowatch"
        WatchStatus.UNKNOWN -> null
    }

    private fun watchStatus(raw: String?): WatchStatus? = when (raw?.trim()?.lowercase(Locale.US)) {
        "watching" -> WatchStatus.WATCHING
        "completed" -> WatchStatus.COMPLETED
        "hold", "on_hold" -> WatchStatus.ON_HOLD
        "dropped" -> WatchStatus.DROPPED
        "plantowatch", "plan_to_watch" -> WatchStatus.PLAN_TO_WATCH
        else -> null
    }

    private fun scrobblePath(signal: PlaybackSignal): String = when (signal) {
        PlaybackSignal.START -> "start"
        PlaybackSignal.PAUSE -> "pause"
        PlaybackSignal.STOP -> "stop"
    }

    private fun invalid(message: String) = PushOutcome(PushStatus.INVALID, message = message)

    private fun bearerToken(auth: TrackerAuth): String? =
        (auth as? TrackerAuth.Bearer)?.accessToken?.takeIf { it.isNotBlank() }

    private fun headers(token: String) = mapOf(
        "Authorization" to "Bearer $token",
        "User-Agent" to "Nova/$appVersion",
        "Accept" to "application/json"
    )

    private fun apiUrl(path: String, extra: List<Pair<String, String>> = emptyList()): String {
        val params = buildList {
            add("client_id" to clientId)
            add("app-name" to appName)
            add("app-version" to appVersion)
            addAll(extra)
        }
        val separator = if (path.contains('?')) "&" else "?"
        return path + separator + params.joinToString("&") { (key, value) ->
            "${enc(key)}=${enc(value)}"
        }
    }

    private fun nextCursor(root: JsonElement): String? {
        val obj = root as? JsonObject ?: return null
        val pagination = obj["pagination"] as? JsonObject
        return (pagination?.str("next_cursor") ?: obj.str("next_cursor"))
            ?.takeIf { it.isNotBlank() }
    }

    private fun entries(root: JsonElement, key: String): List<JsonElement> = when (root) {
        is JsonArray -> root.toList()
        is JsonObject -> {
            when (val value = root[key]) {
                is JsonArray -> value.toList()
                is JsonObject -> listOf(value)
                else -> {
                    when (val data = root["data"]) {
                        is JsonArray -> data.toList()
                        is JsonObject -> listOf(data)
                        else -> {
                            if (root.containsKey("title") || root.containsKey("ids")) {
                                listOf(root)
                            } else emptyList()
                        }
                    }
                }
            }
        }
        else -> emptyList()
    }

    private fun playbackEntries(root: JsonElement): List<JsonElement> = when (root) {
        is JsonArray -> root.toList()
        is JsonObject -> {
            (root["playback"] as? JsonArray)?.toList()
                ?: (root["items"] as? JsonArray)?.toList()
                ?: (root["data"] as? JsonArray)?.toList()
                ?: if (
                    root.containsKey("movie") || root.containsKey("show") ||
                    root.containsKey("anime")
                ) listOf(root) else emptyList()
        }
        else -> emptyList()
    }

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

    private fun iso(millis: Long): String {
        val format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        format.timeZone = TimeZone.getTimeZone("UTC")
        return format.format(java.util.Date(millis))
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

    private fun JsonObject.bool(key: String): Boolean? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        val text = primitive.contentOrNull?.trim()?.lowercase(Locale.US) ?: return null
        return when (text) {
            "true" -> true
            "false" -> false
            else -> null
        }
    }

    private fun JsonObject.doubleVal(key: String): Double? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        return primitive.doubleOrNull ?: primitive.contentOrNull?.toDoubleOrNull()
    }

    private data class IdsInfo(val ids: TrackingIds, val simkl: String?)

    private class ItemBuilder(
        val remoteId: String,
        val kind: TrackKind,
        var ids: TrackingIds,
        var title: String,
        var year: Int?,
        val bucket: String,
        var status: WatchStatus?
    ) {
        private val watched = linkedSetOf<MediaKey>()
        private val watchedAt = linkedMapOf<MediaKey, Long>()
        private val resume = linkedMapOf<MediaKey, RemoteResume>()
        private val tvdbEpisodes = linkedMapOf<MediaKey, ServiceEpisode>()
        private val coveredSeasons = linkedSetOf<Int>()
        var mappedTvdbSeasons: List<Int> = emptyList()
        var episodeCount: Int? = null

        fun addWatched(key: MediaKey, at: Long) {
            watched += key
            key.season?.let { if (it > 0) coveredSeasons += it }
            if (at > 0L) watchedAt[key] = at
        }

        fun addSeason(season: Int) {
            if (season > 0) coveredSeasons += season
        }

        fun addTvdb(key: MediaKey, coordinate: ServiceEpisode) {
            tvdbEpisodes[key] = coordinate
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
            bucket = bucket,
            status = status,
            watched = watched.toSet(),
            watchedAt = watchedAt.toMap(),
            resume = resume.values.toList(),
            tvdbEpisodes = tvdbEpisodes.toMap(),
            mappedTvdbSeasons = mappedTvdbSeasons,
            coveredSeasons = coveredSeasons.toSet(),
            episodeCount = episodeCount
        )
    }

    private companion object {
        const val MAX_PAGES = 10_000
    }
}
