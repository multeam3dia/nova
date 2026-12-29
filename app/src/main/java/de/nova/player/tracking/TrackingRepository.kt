package de.nova.player.tracking

import androidx.room.withTransaction
import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import de.nova.player.data.db.NovaDatabase
import de.nova.player.data.db.TrackingBaselineEntity
import de.nova.player.data.db.TrackingBindingEntity
import de.nova.player.data.db.TrackingConflictEntity
import de.nova.player.data.db.TrackingOutboxEntity
import de.nova.player.data.db.TrackingRemoteEntity
import de.nova.player.data.db.TrackingResumeEntity
import de.nova.player.data.db.TrackingSyncStateEntity
import de.nova.player.metadata.ServiceEpisode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

private val trackingJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

private fun JsonObject.text(name: String): String? =
    (this[name] as? JsonPrimitive)?.contentOrNull

private fun JsonObject.int(name: String): Int? =
    (this[name] as? JsonPrimitive)?.intOrNull

private fun JsonObject.long(name: String): Long? =
    (this[name] as? JsonPrimitive)?.longOrNull

private fun JsonObject.bool(name: String): Boolean? =
    (this[name] as? JsonPrimitive)?.booleanOrNull

private fun JsonObject.obj(name: String): JsonObject? =
    this[name] as? JsonObject

private fun JsonObject.arr(name: String): JsonArray? =
    this[name] as? JsonArray

private fun JsonObjectBuilder.put(name: String, value: String) {
    put(name, JsonPrimitive(value))
}

private fun JsonObjectBuilder.put(name: String, value: Int) {
    put(name, JsonPrimitive(value))
}

private fun JsonObjectBuilder.put(name: String, value: Long) {
    put(name, JsonPrimitive(value))
}

private fun JsonObjectBuilder.put(name: String, value: Boolean) {
    put(name, JsonPrimitive(value))
}

private fun JsonObjectBuilder.putNullable(name: String, value: String?) {
    if (value == null) put(name, JsonNull) else put(name, JsonPrimitive(value))
}

private fun JsonObjectBuilder.putNullable(name: String, value: Int?) {
    if (value == null) put(name, JsonNull) else put(name, JsonPrimitive(value))
}

private fun JsonObjectBuilder.putNullable(name: String, value: Long?) {
    if (value == null) put(name, JsonNull) else put(name, JsonPrimitive(value))
}

object TrackingCodec {

    fun encodeState(state: TrackingState): String = buildJsonObject {
        put("watched", buildJsonArray { state.watched.forEach { add(JsonPrimitive(it.wire())) } })
        put("resume", buildJsonArray {
            state.resume.forEach { (key, percent) ->
                add(buildJsonObject {
                    put("key", key.wire())
                    put("percent", percent)
                })
            }
        })
        put("status", state.status.name)
    }.toString()

    fun decodeState(raw: String): TrackingState = runCatching {
        val obj = trackingJson.parseToJsonElement(raw).jsonObject
        val watched = obj.arr("watched").orEmpty().mapNotNull { element ->
            val wire = (element as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            runCatching { MediaKey.parse(wire) }.getOrNull()
        }.toSet()
        val resume = obj.arr("resume").orEmpty().mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val wire = item.text("key") ?: return@mapNotNull null
            val key = runCatching { MediaKey.parse(wire) }.getOrNull() ?: return@mapNotNull null
            val percent = item.int("percent") ?: return@mapNotNull null
            key to percent
        }.toMap()
        val status = WatchStatus.entries.firstOrNull { it.name == obj.text("status") }
            ?: WatchStatus.UNKNOWN
        TrackingState(watched, resume, status)
    }.getOrDefault(TrackingState())

    fun encodeIntent(intent: TrackingIntent): String = buildJsonObject {
        put("type", when (intent) {
            is TrackingIntent.Watch -> "watch"
            is TrackingIntent.Unwatch -> "unwatch"
            is TrackingIntent.Playback -> "playback"
            is TrackingIntent.Status -> "status"
        })
        put("titleKey", intent.titleKey)
        put("kind", intent.kind.name)
        put("title", intent.title)
        put("source", intent.source.name)
        put("season", intent.season)
        put("number", intent.number)
        put("episodeKey", intent.episodeKey)
        put("eventId", intent.eventId)
        put("at", intent.at)
        when (intent) {
            is TrackingIntent.Playback -> {
                put("signal", intent.signal.name)
                put("percent", intent.percent)
            }
            is TrackingIntent.Status -> put("status", intent.status.name)
            else -> Unit
        }
    }.toString()

    fun decodeIntent(raw: String): TrackingIntent {
        val obj = trackingJson.parseToJsonElement(raw).jsonObject
        val titleKey = obj.text("titleKey") ?: error("titleKey fehlt")
        val kind = Kind.valueOf(obj.text("kind") ?: error("kind fehlt"))
        val title = obj.text("title") ?: ""
        val source = SourceId.valueOf(obj.text("source") ?: error("source fehlt"))
        val season = obj.int("season") ?: 0
        val number = obj.int("number") ?: 0
        val episodeKey = obj.text("episodeKey") ?: error("episodeKey fehlt")
        val eventId = obj.text("eventId") ?: error("eventId fehlt")
        val at = obj.long("at") ?: 0L
        return when (obj.text("type")) {
            "watch" -> TrackingIntent.Watch(titleKey, kind, title, source, season, number, episodeKey, eventId, at)
            "unwatch" -> TrackingIntent.Unwatch(titleKey, kind, title, source, season, number, episodeKey, eventId, at)
            "playback" -> TrackingIntent.Playback(
                titleKey, kind, title, source, season, number, episodeKey, eventId, at,
                signal = PlaybackSignal.entries.firstOrNull { it.name == obj.text("signal") }
                    ?: PlaybackSignal.PAUSE,
                percent = obj.int("percent") ?: 0
            )
            "status" -> TrackingIntent.Status(
                titleKey, kind, title, source, season, number, episodeKey, eventId, at,
                status = WatchStatus.entries.firstOrNull { it.name == obj.text("status") }
                    ?: WatchStatus.UNKNOWN
            )
            else -> error("Unbekannter TrackingIntent-Typ")
        }
    }

    fun encodeRemoteSnapshot(snapshot: RemoteSnapshot): String = buildJsonObject {
        put("service", snapshot.service.name)
        put("fetchedAt", snapshot.fetchedAt)
        put("items", buildJsonArray {
            snapshot.items.forEach { add(encodeRemoteItem(it)) }
        })
    }.toString()

    fun decodeRemoteSnapshot(raw: String): RemoteSnapshot? = runCatching {
        val obj = trackingJson.parseToJsonElement(raw).jsonObject
        val service = TrackingService.valueOf(obj.text("service") ?: error("service fehlt"))
        val fetchedAt = obj.long("fetchedAt") ?: 0L
        val items = obj.arr("items").orEmpty().mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            decodeRemoteItem(item)
        }
        RemoteSnapshot(service, items, fetchedAt)
    }.getOrNull()

    private fun encodeRemoteItem(item: RemoteItem): JsonObject = buildJsonObject {
        put("remoteId", item.remoteId)
        put("kind", item.kind.name)
        put("ids", buildJsonObject {
            putNullable("imdb", item.ids.imdb)
            putNullable("tmdb", item.ids.tmdb)
            putNullable("tvdb", item.ids.tvdb)
            putNullable("mal", item.ids.mal)
            putNullable("kitsu", item.ids.kitsu)
            putNullable("mdblist", item.ids.mdblist)
            putNullable("simkl", item.ids.simkl)
        })
        put("title", item.title)
        putNullable("year", item.year)
        put("bucket", item.bucket)
        putNullable("status", item.status?.name)
        put("watched", buildJsonArray { item.watched.forEach { add(JsonPrimitive(it.wire())) } })
        put("watchedAt", buildJsonArray {
            item.watchedAt.forEach { (key, at) ->
                add(buildJsonObject {
                    put("key", key.wire())
                    put("at", at)
                })
            }
        })
        put("resume", buildJsonArray {
            item.resume.forEach { resume ->
                add(buildJsonObject {
                    put("key", resume.key.wire())
                    put("percent", resume.percent)
                    put("pausedAt", resume.pausedAt)
                })
            }
        })
        if (item.tvdbEpisodes.isNotEmpty()) {
            put("tvdbEpisodes", buildJsonArray {
                item.tvdbEpisodes.forEach { (key, coordinate) ->
                    add(buildJsonObject {
                        put("key", key.wire())
                        put("season", coordinate.season)
                        put("episode", coordinate.episode)
                    })
                }
            })
        }
        if (item.mappedTvdbSeasons.isNotEmpty()) {
            put("mappedTvdbSeasons", buildJsonArray {
                item.mappedTvdbSeasons.forEach { add(JsonPrimitive(it)) }
            })
        }
        if (item.coveredSeasons.isNotEmpty()) {
            put("coveredSeasons", buildJsonArray {
                item.coveredSeasons.sorted().forEach { add(JsonPrimitive(it)) }
            })
        }
    }

    private fun decodeRemoteItem(obj: JsonObject): RemoteItem? {
        val idsObj = obj.obj("ids") ?: JsonObject(emptyMap())
        val ids = decodeIdsObject(idsObj)
        val watched = obj.arr("watched").orEmpty().mapNotNull { element ->
            val wire = (element as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            runCatching { MediaKey.parse(wire) }.getOrNull()
        }.toSet()
        val watchedAt = obj.arr("watchedAt").orEmpty().mapNotNull { element ->
            val entry = element as? JsonObject ?: return@mapNotNull null
            val key = entry.text("key")?.let { runCatching { MediaKey.parse(it) }.getOrNull() }
                ?: return@mapNotNull null
            val at = entry.long("at") ?: return@mapNotNull null
            key to at
        }.toMap()
        val resume = obj.arr("resume").orEmpty().mapNotNull { element ->
            val entry = element as? JsonObject ?: return@mapNotNull null
            val key = entry.text("key")?.let { runCatching { MediaKey.parse(it) }.getOrNull() }
                ?: return@mapNotNull null
            RemoteResume(
                key,
                entry.int("percent") ?: 0,
                entry.long("pausedAt") ?: 0L
            )
        }
        val tvdbEpisodes = obj.arr("tvdbEpisodes").orEmpty().mapNotNull { element ->
            val entry = element as? JsonObject ?: return@mapNotNull null
            val key = entry.text("key")?.let { runCatching { MediaKey.parse(it) }.getOrNull() }
                ?: return@mapNotNull null
            val season = entry.int("season") ?: return@mapNotNull null
            val episode = entry.int("episode") ?: return@mapNotNull null
            key to ServiceEpisode(season, episode)
        }.toMap()
        val mappedTvdbSeasons = obj.arr("mappedTvdbSeasons").orEmpty().mapNotNull { element ->
            (element as? JsonPrimitive)?.intOrNull
                ?: (element as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
        }
        val coveredSeasons = obj.arr("coveredSeasons").orEmpty().mapNotNull { element ->
            (element as? JsonPrimitive)?.intOrNull
                ?: (element as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
        }.toSet()
        return RemoteItem(
            remoteId = obj.text("remoteId") ?: error("remoteId fehlt"),
            kind = TrackKind.valueOf(obj.text("kind") ?: error("kind fehlt")),
            ids = ids,
            title = obj.text("title") ?: "",
            year = obj.int("year"),
            bucket = obj.text("bucket") ?: "title",
            status = WatchStatus.entries.firstOrNull { it.name == obj.text("status") },
            watched = watched,
            watchedAt = watchedAt,
            resume = resume,
            tvdbEpisodes = tvdbEpisodes,
            mappedTvdbSeasons = mappedTvdbSeasons,
            coveredSeasons = coveredSeasons
        )
    }

    fun encodeIdsString(ids: TrackingIds): String = buildJsonObject {
        putNullable("imdb", ids.imdb)
        putNullable("tmdb", ids.tmdb)
        putNullable("tvdb", ids.tvdb)
        putNullable("mal", ids.mal)
        putNullable("kitsu", ids.kitsu)
        putNullable("mdblist", ids.mdblist)
        putNullable("simkl", ids.simkl)
    }.toString()

    fun decodeIdsString(raw: String): TrackingIds? {
        if (raw.isBlank()) return null
        return runCatching {
            decodeIdsObject(trackingJson.parseToJsonElement(raw).jsonObject)
        }.getOrNull()
    }

    private fun decodeIdsObject(idsObj: JsonObject): TrackingIds = TrackingIds(
        imdb = idsObj.text("imdb"),
        tmdb = idsObj.int("tmdb"),
        tvdb = idsObj.int("tvdb"),
        mal = idsObj.int("mal"),
        kitsu = idsObj.int("kitsu"),
        mdblist = idsObj.text("mdblist"),
        simkl = idsObj.int("simkl")
    )

    fun encodeReport(report: ServiceReport): String = buildJsonObject {
        put("service", report.service)
        put("at", report.at)
        put("ok", report.ok)
        put("imported", report.imported)
        put("pushed", report.pushed)
        put("failed", report.failed)
        put("unassigned", report.unassigned)
        putNullable("error", report.error)
    }.toString()

    fun decodeReport(raw: String?): ServiceReport? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            val obj = trackingJson.parseToJsonElement(raw).jsonObject
            ServiceReport(
                service = obj.text("service") ?: error("service fehlt"),
                at = obj.long("at") ?: 0L,
                ok = obj.bool("ok") ?: false,
                imported = obj.int("imported") ?: 0,
                pushed = obj.int("pushed") ?: 0,
                failed = obj.int("failed") ?: 0,
                error = obj.text("error"),
                unassigned = obj.int("unassigned") ?: 0
            )
        }.getOrNull()
    }
}

interface TrackingStore {
    fun bindingFlow(profile: String): Flow<List<TrackingBinding>>
    suspend fun bindings(profile: String): List<TrackingBinding>
    suspend fun putBinding(binding: TrackingBinding)
    suspend fun deleteBinding(profile: String, titleKey: String, service: TrackingService, bucket: String)
    suspend fun remote(profile: String, service: TrackingService): RemoteSnapshot?
    suspend fun saveRemote(profile: String, snapshot: RemoteSnapshot)
    suspend fun baseline(profile: String, titleKey: String, service: TrackingService, bucket: String): TrackingState
    suspend fun saveBaseline(profile: String, titleKey: String, service: TrackingService, bucket: String, state: TrackingState)
    suspend fun saveResume(profile: String, episodeKey: String, service: TrackingService, percent: Int, at: Long)
    suspend fun resumePercent(profile: String, episodeKey: String): Int?
    suspend fun remoteResumePercent(profile: String, episodeKey: String, service: TrackingService): Int? =
        resumePercent(profile, episodeKey)
    suspend fun consumeResume(profile: String, episodeKey: String)
    suspend fun enqueue(profile: String, plan: TrackingPlan, intent: TrackingIntent): Boolean
    suspend fun pending(profile: String, service: TrackingService): List<TrackingOutboxRow>
    suspend fun updateOutbox(id: Long, state: OutboxState, nextAttemptAt: Long, lastError: String?)
    fun pendingCount(profile: String): Flow<Int>
    fun needsBinding(profile: String): Flow<List<TrackingOutboxRow>>
    suspend fun saveConflict(profile: String, conflict: TrackingConflict): Long
    fun conflicts(profile: String): Flow<List<TrackingConflict>>
    suspend fun conflict(profile: String, id: Long): TrackingConflict?
    suspend fun resolveConflict(profile: String, id: Long, resolvedAt: Long)
    suspend fun saveServiceReport(profile: String, report: ServiceReport)
    fun reports(profile: String): Flow<List<ServiceReport>>
    suspend fun clearService(profile: String, service: TrackingService)
}

class TrackingRepository(private val db: NovaDatabase) : TrackingStore {

    private val dao = db.trackingDao()

    override fun bindingFlow(profile: String): Flow<List<TrackingBinding>> =
        dao.bindingFlow(profile).map { rows -> rows.mapNotNull { it.toDomain() } }

    override suspend fun bindings(profile: String): List<TrackingBinding> =
        dao.bindings(profile).mapNotNull { it.toDomain() }

    override suspend fun putBinding(binding: TrackingBinding) {
        dao.putBinding(
            TrackingBindingEntity(
                profile = binding.profile,
                titleKey = binding.titleKey,
                service = binding.service.name,
                bucket = binding.bucket,
                remoteId = binding.remoteId,
                manual = binding.manual,
                numbering = binding.numbering,
                title = binding.title,
                updatedAt = binding.updatedAt,
                kind = binding.kind?.name.orEmpty(),
                source = binding.source?.name.orEmpty(),
                remoteKind = binding.remoteKind?.name.orEmpty(),
                remoteIds = binding.remoteIds?.let(TrackingCodec::encodeIdsString).orEmpty()
            )
        )
    }

    override suspend fun deleteBinding(profile: String, titleKey: String, service: TrackingService, bucket: String) {
        dao.deleteBinding(profile, titleKey, service.name, bucket)
    }

    override suspend fun remote(profile: String, service: TrackingService): RemoteSnapshot? {
        val row = dao.remote(profile, service.name) ?: return null
        return TrackingCodec.decodeRemoteSnapshot(row.payload)
    }

    override suspend fun saveRemote(profile: String, snapshot: RemoteSnapshot) {
        db.withTransaction {
            dao.deleteRemote(profile, snapshot.service.name)
            dao.putRemote(
                TrackingRemoteEntity(
                    profile = profile,
                    service = snapshot.service.name,
                    remoteId = "snapshot",
                    payload = TrackingCodec.encodeRemoteSnapshot(snapshot),
                    fetchedAt = snapshot.fetchedAt
                )
            )
        }
    }

    override suspend fun baseline(profile: String, titleKey: String, service: TrackingService, bucket: String): TrackingState {
        val row = dao.baseline(profile, titleKey, service.name, bucket) ?: return TrackingState()
        return TrackingCodec.decodeState(row.payload)
    }

    override suspend fun saveBaseline(
        profile: String,
        titleKey: String,
        service: TrackingService,
        bucket: String,
        state: TrackingState
    ) {
        dao.putBaseline(
            TrackingBaselineEntity(
                profile = profile,
                titleKey = titleKey,
                service = service.name,
                bucket = bucket,
                payload = TrackingCodec.encodeState(state),
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    override suspend fun saveResume(
        profile: String,
        episodeKey: String,
        service: TrackingService,
        percent: Int,
        at: Long
    ) {
        dao.putResume(
            TrackingResumeEntity(
                profile = profile,
                episodeKey = episodeKey,
                service = service.name,
                percent = percent,
                updatedAt = at,
                consumed = false
            )
        )
    }

    override suspend fun resumePercent(profile: String, episodeKey: String): Int? =
        dao.resume(profile, episodeKey)?.percent

    override suspend fun remoteResumePercent(
        profile: String,
        episodeKey: String,
        service: TrackingService
    ): Int? = dao.resumeForService(profile, episodeKey, service.name)?.percent

    override suspend fun consumeResume(profile: String, episodeKey: String) {
        dao.consumeResume(profile, episodeKey)
    }

    override suspend fun enqueue(profile: String, plan: TrackingPlan, intent: TrackingIntent): Boolean {
        if (!plan.active) return false
        val scope = if (intent.kind == Kind.ANIME) MediaScope.ANIME else MediaScope.VIDEO
        val targets = plan.targets(scope)
        if (targets.isEmpty()) return false
        return db.withTransaction {
            var changed = false
            val now = System.currentTimeMillis()
            for (service in targets) {
                if (intent is TrackingIntent.Playback) {
                    val key = TrackingOutboxPolicy.coalesceKey(intent)
                        ?: error("Playback braucht einen coalesceKey")
                    val existingRow = dao.lastPendingPlayback(profile, service.name, key)
                    val existingIntent = existingRow?.let { row ->
                        runCatching { TrackingCodec.decodeIntent(row.payload) }.getOrNull()
                    }
                    if (existingRow != null && existingIntent is TrackingIntent.Playback) {
                        val applied = TrackingOutboxPolicy.apply(listOf(existingIntent), intent)
                        if (applied.size == 1) {
                            val newIntentKey = TrackingOutboxPolicy.intentKey(intent)
                            dao.deletePendingIntentKey(profile, service.name, newIntentKey, existingRow.id)
                            dao.deleteNonPendingIntentKey(profile, service.name, newIntentKey)
                            val updated = dao.updatePlayback(
                                existingRow.id,
                                newIntentKey,
                                TrackingCodec.encodeIntent(intent),
                                now
                            )
                            if (updated > 0) changed = true
                        } else {
                            val newIntentKey = TrackingOutboxPolicy.intentKey(intent)
                            dao.deleteIntentKey(profile, service.name, newIntentKey)
                            val id = dao.insertOutbox(newOutbox(profile, service, intent, now))
                            if (id != -1L) changed = true
                        }
                    } else {
                        val newIntentKey = TrackingOutboxPolicy.intentKey(intent)
                        dao.deleteIntentKey(profile, service.name, newIntentKey)
                        val id = dao.insertOutbox(newOutbox(profile, service, intent, now))
                        if (id != -1L) changed = true
                    }
                } else {
                    val id = dao.insertOutbox(newOutbox(profile, service, intent, now))
                    if (id != -1L) changed = true
                }
            }
            changed
        }
    }

    private fun newOutbox(
        profile: String,
        service: TrackingService,
        intent: TrackingIntent,
        now: Long
    ) = TrackingOutboxEntity(
        profile = profile,
        service = service.name,
        coalesceKey = TrackingOutboxPolicy.coalesceKey(intent),
        intentKey = TrackingOutboxPolicy.intentKey(intent),
        payload = TrackingCodec.encodeIntent(intent),
        state = OutboxState.PENDING.name,
        attempts = 0,
        nextAttemptAt = 0L,
        lastError = null,
        createdAt = now,
        updatedAt = now
    )

    override suspend fun pending(profile: String, service: TrackingService): List<TrackingOutboxRow> =
        dao.pending(profile, service.name).mapNotNull { row -> row.toOutboxRow() }

    override suspend fun updateOutbox(id: Long, state: OutboxState, nextAttemptAt: Long, lastError: String?) {
        dao.updateOutbox(id, state.name, nextAttemptAt, lastError, System.currentTimeMillis())
    }

    override fun pendingCount(profile: String): Flow<Int> = dao.pendingCount(profile)

    override fun needsBinding(profile: String): Flow<List<TrackingOutboxRow>> =
        dao.needsBinding(profile).map { rows -> rows.mapNotNull { it.toOutboxRow() } }

    override suspend fun saveConflict(profile: String, conflict: TrackingConflict): Long =
        dao.insertConflict(
            TrackingConflictEntity(
                profile = profile,
                service = conflict.service.name,
                titleKey = conflict.titleKey,
                bucket = conflict.bucket,
                mediaKey = conflict.mediaKey?.wire(),
                field = conflict.field,
                localValue = conflict.localValue,
                remoteValue = conflict.remoteValue,
                createdAt = System.currentTimeMillis(),
                resolvedAt = conflict.resolvedAt
            )
        )

    override fun conflicts(profile: String): Flow<List<TrackingConflict>> =
        dao.conflicts(profile).map { rows -> rows.mapNotNull { it.toDomain() } }

    override suspend fun conflict(profile: String, id: Long): TrackingConflict? =
        dao.conflict(profile, id)?.toDomain()

    override suspend fun resolveConflict(profile: String, id: Long, resolvedAt: Long) {
        dao.resolveConflict(profile, id, resolvedAt)
    }

    override suspend fun saveServiceReport(profile: String, report: ServiceReport) {
        val existing = dao.syncState(profile, report.service)
        val lastSuccess = if (report.ok) report.at else existing?.lastSuccessAt ?: 0L
        dao.putSyncState(
            TrackingSyncStateEntity(
                profile = profile,
                service = report.service,
                lastSuccessAt = lastSuccess,
                lastError = report.error,
                reportJson = TrackingCodec.encodeReport(report),
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    override fun reports(profile: String): Flow<List<ServiceReport>> =
        dao.syncStates(profile).map { rows -> rows.mapNotNull { TrackingCodec.decodeReport(it.reportJson) } }

    override suspend fun clearService(profile: String, service: TrackingService) {
        db.withTransaction {
            val name = service.name
            dao.deleteBindings(profile, name)
            dao.deleteBaselines(profile, name)
            dao.deleteResumes(profile, name)
            dao.deleteRemote(profile, name)
            dao.deleteOutbox(profile, name)
            dao.deleteConflicts(profile, name)
            dao.deleteSyncState(profile, name)
        }
    }
}

private fun TrackingOutboxEntity.toOutboxRow(): TrackingOutboxRow? {
    val intent = runCatching { TrackingCodec.decodeIntent(payload) }.getOrNull()
        ?: return null
    val rowService = TrackingService.entries.firstOrNull { it.name == service }
        ?: return null
    val state = OutboxState.entries.firstOrNull { it.name == state } ?: OutboxState.PENDING
    return TrackingOutboxRow(
        id = id,
        profile = profile,
        service = rowService,
        intent = intent,
        state = state,
        attempts = attempts,
        nextAttemptAt = nextAttemptAt,
        lastError = lastError
    )
}

private fun TrackingBindingEntity.toDomain(): TrackingBinding? {
    val svc = TrackingService.entries.firstOrNull { it.name == service } ?: return null
    return TrackingBinding(
        profile = profile,
        titleKey = titleKey,
        service = svc,
        bucket = bucket,
        remoteId = remoteId,
        manual = manual,
        numbering = numbering,
        title = title,
        updatedAt = updatedAt,
        kind = Kind.entries.firstOrNull { it.name == kind },
        source = SourceId.entries.firstOrNull { it.name == source },
        remoteKind = TrackKind.entries.firstOrNull { it.name == remoteKind },
        remoteIds = TrackingCodec.decodeIdsString(remoteIds)
    )
}

private fun TrackingConflictEntity.toDomain(): TrackingConflict? {
    val svc = TrackingService.entries.firstOrNull { it.name == service } ?: return null
    return TrackingConflict(
        id = id,
        service = svc,
        titleKey = titleKey,
        bucket = bucket,
        mediaKey = mediaKey?.let { runCatching { MediaKey.parse(it) }.getOrNull() },
        field = field,
        localValue = localValue,
        remoteValue = remoteValue,
        resolvedAt = resolvedAt
    )
}
