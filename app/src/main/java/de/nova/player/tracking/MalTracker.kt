package de.nova.player.tracking

import de.nova.player.core.HttpError
import de.nova.player.core.Net
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.io.IOException
import java.net.URLEncoder

class MalTracker(
    private val now: () -> Long = System::currentTimeMillis,
    private val throttle: suspend () -> Unit = { delay(1100) }
) : TrackerProvider {
    override val service = TrackingService.MAL
    override val capabilities = TrackerCapabilities(
        kinds = setOf(TrackKind.ANIME),
        status = true,
        resume = false
    )

    private val base = "https://api.myanimelist.net/v2"

    companion object {
        fun contiguousPrefix(watched: Set<MediaKey>): Int {
            val numbers = watched.asSequence()
                .filter { it.season == null && it.number > 0 }
                .map { it.number }
                .toSet()
            var prefix = 0
            while ((prefix + 1) in numbers) prefix++
            return prefix
        }
    }

    override suspend fun pull(auth: TrackerAuth): RemoteSnapshot {
        val headers = headers(auth)
            ?: throw TrackingApiException(401, null, "Anmeldung erneuern")
        val items = LinkedHashMap<String, RemoteItem>()
        val seen = mutableSetOf<String>()
        var url = "$base/users/@me/animelist?fields=list_status&limit=1000"
        var pages = 0
        try {
            while (url !in seen && pages < 10_000) {
                seen += url
                pages++
                throttle()
                val raw = Net.apiText(url, headers)
                val root = parseObject(raw)
                    ?: throw TrackingApiException(0, null, "Antwort konnte nicht gelesen werden")
                val data = root["data"] as? JsonArray
                    ?: throw TrackingApiException(0, null, "Antwort konnte nicht gelesen werden")
                for (entry in data) {
                    val obj = entry as? JsonObject ?: continue
                    val item = parseItem(obj) ?: continue
                    val old = items[item.remoteId]
                    items[item.remoteId] = if (old == null) {
                        item
                    } else {
                        old.copy(
                            watched = old.watched + item.watched,
                            watchedAt = old.watchedAt + item.watchedAt,
                            status = if (item.status != null) item.status else old.status
                        )
                    }
                }
                val paging = root["paging"] as? JsonObject
                val next = paging?.str("next")?.trim().orEmpty()
                if (next.isEmpty() || next in seen) break
                url = next
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: TrackingApiException) {
            throw e
        } catch (e: HttpError) {
            throw TrackingApiException(e.code, e.retryAfterSeconds, errorMessage(e.code))
        } catch (e: IOException) {
            throw TrackingApiException(0, null, "Netzwerkfehler")
        } catch (e: Exception) {
            throw TrackingApiException(0, null, "Antwort konnte nicht gelesen werden")
        }
        return RemoteSnapshot(service, items.values.toList(), now())
    }

    private fun parseItem(obj: JsonObject): RemoteItem? {
        val node = obj["node"] as? JsonObject ?: return null
        val id = node.int("id") ?: return null
        if (id <= 0) return null
        val title = node.str("title").orEmpty()
        val statusObj = obj["list_status"] as? JsonObject ?: return null
        val count = statusObj.int("num_episodes_watched") ?: 0
        if (count <= 0) return null
        val status = mapStatus(statusObj.str("status"))
        val cap = minOf(count, 100_000)
        val watched = (1..cap).mapTo(linkedSetOf()) { MediaKey(null, it) }
        val remoteId = "mal:$id"
        return RemoteItem(
            remoteId = remoteId,
            kind = TrackKind.ANIME,
            ids = TrackingIds(mal = id),
            title = title,
            bucket = remoteId,
            status = status,
            watched = watched,
            watchedAt = emptyMap(),
            resume = emptyList()
        )
    }

    override suspend fun refreshTitle(
        auth: TrackerAuth,
        title: TrackingTitle,
        kind: TrackKind
    ): TitleRefresh? {
        if (kind != TrackKind.ANIME) return null
        val headers = headers(auth)
            ?: throw TrackingApiException(401, null, "Anmeldung erneuern")
        val malId = title.ids.mal ?: title.malId ?: return null
        if (malId <= 0) return null
        val url = "$base/anime/$malId?fields=my_list_status,start_season"
        val raw = try {
            throttle()
            Net.apiText(url, headers)
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpError) {
            if (e.code == 404) return TitleRefresh(null)
            throw TrackingApiException(e.code, e.retryAfterSeconds, errorMessage(e.code))
        } catch (e: IOException) {
            throw TrackingApiException(0, null, "Netzwerkfehler")
        } catch (e: Exception) {
            throw TrackingApiException(0, null, "Anfrage fehlgeschlagen")
        }
        val root = parseObject(raw)
            ?: throw TrackingApiException(0, null, "Antwort konnte nicht gelesen werden")
        val statusObj = root["my_list_status"] as? JsonObject
            ?: return TitleRefresh(null)
        val count = statusObj.int("num_episodes_watched") ?: 0
        if (count <= 0) return TitleRefresh(null)
        val cap = minOf(count, 100_000)
        val watched = (1..cap).mapTo(linkedSetOf()) { MediaKey(null, it) }
        val year = (root["start_season"] as? JsonObject)?.int("year") ?: title.year
        return TitleRefresh(
            RemoteItem(
                remoteId = "mal:$malId",
                kind = TrackKind.ANIME,
                ids = TrackingIds(mal = malId),
                title = root.str("title")?.takeIf { it.isNotBlank() } ?: title.title,
                year = year,
                bucket = "mal:$malId",
                status = mapStatus(statusObj.str("status")),
                watched = watched,
                watchedAt = emptyMap(),
                resume = emptyList()
            )
        )
    }

    override suspend fun push(auth: TrackerAuth, commands: List<PushCommand>): List<PushOutcome> {
        if (commands.isEmpty()) return emptyList()
        val headers = headers(auth)
            ?: return commands.map { PushOutcome(PushStatus.AUTH, message = "Anmeldung erneuern") }

        val outcomes = ArrayList<PushOutcome>(commands.size)
        var i = 0
        while (i < commands.size) {
            val command = commands[i]
            if (command is PushCommand.Watched &&
                validRef(command.ref) &&
                watchedCount(command) > 0
            ) {
                var j = i + 1
                var maxCount = watchedCount(command)
                while (j < commands.size) {
                    val next = commands[j]
                    if (next is PushCommand.Watched &&
                        next.ref == command.ref &&
                        validRef(next.ref) &&
                        watchedCount(next) > 0
                    ) {
                        maxCount = maxOf(maxCount, watchedCount(next))
                        j++
                    } else {
                        break
                    }
                }
                val outcome = sendWatched(headers, command.ref.ids.mal!!, maxCount)
                repeat(j - i) { outcomes += outcome }
                i = j
            } else {
                outcomes += pushSingle(command, headers)
                i++
            }
        }
        return outcomes
    }

    private suspend fun pushSingle(command: PushCommand, headers: Map<String, String>): PushOutcome =
        when (command) {
            is PushCommand.Watched -> {
                if (!validRef(command.ref)) {
                    PushOutcome(PushStatus.INVALID, message = "Nur Anime mit MAL-ID")
                } else {
                    val count = watchedCount(command)
                    if (count <= 0) {
                        PushOutcome(PushStatus.INVALID, message = "Ungültige Folgenzahl")
                    } else {
                        sendWatched(headers, command.ref.ids.mal!!, count)
                    }
                }
            }

            is PushCommand.Unwatched -> {
                if (!validRef(command.ref)) {
                    PushOutcome(PushStatus.INVALID, message = "Nur Anime mit MAL-ID")
                } else {
                    send(
                        method = "DELETE",
                        url = listUrl(command.ref.ids.mal!!),
                        headers = headers,
                        form = null
                    )
                }
            }

            is PushCommand.Status -> {
                if (!validRef(command.ref)) {
                    PushOutcome(PushStatus.INVALID, message = "Nur Anime mit MAL-ID")
                } else {
                    val wire = statusWire(command.status)
                    if (wire == null) {
                        PushOutcome(PushStatus.INVALID, message = "Unbekannter Status")
                    } else {
                        send(
                            method = "PUT",
                            url = listUrl(command.ref.ids.mal!!),
                            headers = headers,
                            form = mapOf("status" to wire)
                        )
                    }
                }
            }

            is PushCommand.Playback -> PushOutcome(
                PushStatus.INVALID,
                message = "MAL hat keinen Pausenstand"
            )
        }

    private suspend fun sendWatched(
        headers: Map<String, String>,
        malId: Int,
        count: Int
    ): PushOutcome = send(
        method = "PUT",
        url = listUrl(malId),
        headers = headers,
        form = mapOf("num_watched_episodes" to count.toString()),
        onSuccess = { raw ->
            val applied = responseCount(raw)
            if (applied != null && applied < count) {
                PushOutcome(PushStatus.INVALID, message = "MAL hat nur $applied Folgen übernommen")
            } else null
        }
    )

    private suspend fun send(
        method: String,
        url: String,
        headers: Map<String, String>,
        form: Map<String, String>?,
        onSuccess: (String) -> PushOutcome? = { null }
    ): PushOutcome = try {
        throttle()
        val raw = Net.apiSend(method, url, headers, form)
        onSuccess(raw) ?: PushOutcome(PushStatus.OK)
    } catch (e: CancellationException) {
        throw e
    } catch (e: HttpError) {
        outcomeFor(e)
    } catch (e: IOException) {
        PushOutcome(PushStatus.RETRY, message = "Netzwerkfehler")
    } catch (e: Exception) {
        PushOutcome(PushStatus.RETRY, message = "Netzwerkfehler")
    }

    private fun outcomeFor(error: HttpError): PushOutcome {
        val retry = error.retryAfterSeconds?.let { it.coerceAtLeast(0L) * 1000L }
        return when (error.code) {
            401 -> PushOutcome(PushStatus.AUTH, message = "Anmeldung erneuern")
            403 -> PushOutcome(PushStatus.RETRY, retryAfterMs = retry, message = "Drosselung")
            404 -> PushOutcome(PushStatus.NOT_FOUND, message = "Nicht gefunden")
            429 -> PushOutcome(PushStatus.RATE_LIMIT, retryAfterMs = retry, message = "Zu viele Anfragen")
            in 500..599 -> PushOutcome(PushStatus.RETRY, retryAfterMs = retry, message = "Serverfehler")
            in 400..499 -> PushOutcome(PushStatus.INVALID, message = "Ungültige Anfrage")
            else -> PushOutcome(PushStatus.RETRY, retryAfterMs = retry, message = "Netzwerkfehler")
        }
    }

    override suspend fun search(auth: TrackerAuth, query: String, kind: TrackKind): List<RemoteItem> {
        if (kind != TrackKind.ANIME) return emptyList()
        val headers = headers(auth) ?: return emptyList()
        throttle()
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = "$base/anime?q=$encoded&limit=10&fields=id,title,main_picture,alternative_titles"
        val raw = try {
            Net.apiText(url, headers)
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpError) {
            throw TrackingApiException(e.code, e.retryAfterSeconds, errorMessage(e.code))
        } catch (e: IOException) {
            throw TrackingApiException(0, null, "Netzwerkfehler")
        } catch (e: Exception) {
            throw TrackingApiException(0, null, "Anfrage fehlgeschlagen")
        }
        val root = parseObject(raw)
            ?: throw TrackingApiException(0, null, "Antwort konnte nicht gelesen werden")
        val data = root["data"] as? JsonArray ?: return emptyList()
        return data.mapNotNull { entry ->
            val node = (entry as? JsonObject)?.get("node") as? JsonObject ?: return@mapNotNull null
            val id = node.int("id") ?: return@mapNotNull null
            if (id <= 0) return@mapNotNull null
            val remoteId = "mal:$id"
            RemoteItem(
                remoteId = remoteId,
                kind = TrackKind.ANIME,
                ids = TrackingIds(mal = id),
                title = node.str("title").orEmpty(),
                bucket = remoteId
            )
        }
    }

    private fun headers(auth: TrackerAuth): Map<String, String>? {
        val bearer = auth as? TrackerAuth.Bearer ?: return null
        if (bearer.accessToken.isBlank()) return null
        return mapOf(
            "Authorization" to "Bearer ${bearer.accessToken}",
            "Accept" to "application/json"
        )
    }

    private fun validRef(ref: RemoteRef): Boolean {
        if (ref.kind != TrackKind.ANIME) return false
        val mal = ref.ids.mal ?: return false
        return mal > 0
    }

    private fun watchedCount(command: PushCommand.Watched): Int =
        command.count ?: command.key.number

    private fun listUrl(malId: Int): String = "$base/anime/$malId/my_list_status"

    private fun responseCount(raw: String): Int? =
        parseObject(raw)?.int("num_episodes_watched")

    private fun mapStatus(raw: String?): WatchStatus = when (raw?.trim()?.lowercase()) {
        "watching" -> WatchStatus.WATCHING
        "completed" -> WatchStatus.COMPLETED
        "on_hold" -> WatchStatus.ON_HOLD
        "dropped" -> WatchStatus.DROPPED
        "plan_to_watch" -> WatchStatus.PLAN_TO_WATCH
        else -> WatchStatus.UNKNOWN
    }

    private fun statusWire(status: WatchStatus): String? = when (status) {
        WatchStatus.WATCHING -> "watching"
        WatchStatus.COMPLETED -> "completed"
        WatchStatus.ON_HOLD -> "on_hold"
        WatchStatus.DROPPED -> "dropped"
        WatchStatus.PLAN_TO_WATCH -> "plan_to_watch"
        WatchStatus.UNKNOWN -> null
    }

    private fun errorMessage(code: Int): String = when (code) {
        401 -> "Anmeldung erneuern"
        403 -> "Drosselung"
        404 -> "Nicht gefunden"
        429 -> "Zu viele Anfragen"
        in 400..499 -> "Ungültige Anfrage"
        in 500..599 -> "Serverfehler"
        else -> "Netzwerkfehler"
    }

    private fun parseObject(raw: String): JsonObject? =
        runCatching { Net.json.parseToJsonElement(raw) as? JsonObject }.getOrNull()

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.let { it.intOrNull ?: it.contentOrNull?.toIntOrNull() }
}
