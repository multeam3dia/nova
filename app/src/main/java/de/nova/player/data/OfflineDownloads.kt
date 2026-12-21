package de.nova.player.data

import android.content.Context
import de.nova.player.core.HttpError
import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.core.SourceId
import de.nova.player.data.db.DownloadEntity
import de.nova.player.data.db.NovaDatabase
import de.nova.player.player.PlaybackChoice
import de.nova.player.source.Sources
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import okhttp3.Response

/**
 * Downloads episodes and films into Movies/Nova, one after the other. The
 * bytes go directly into the pending destination file, so only one copy of a
 * film exists at any time and "Cache leeren" cannot touch a running download.
 */
class OfflineDownloads(
    private val context: Context,
    private val settings: SettingsStore
) {

    private val dao = NovaDatabase.get(context).downloadDao()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queueLock = Any()
    private val queue = ArrayDeque<DownloadRequest>()
    private var worker: Job? = null
    private var currentJob: Job? = null
    private var currentKey: String? = null

    private val _entries = MutableStateFlow<Map<String, DownloadEntry>>(emptyMap())
    val entries: StateFlow<Map<String, DownloadEntry>> = _entries.asStateFlow()

    private val _tasks = MutableStateFlow<List<DownloadTask>>(emptyList())
    val tasks: StateFlow<List<DownloadTask>> = _tasks.asStateFlow()

    init {
        scope.launch {
            dao.downloads().collect { rows ->
                _entries.value = rows.associate { it.key to it.toDomain() }
            }
        }
        // Pending MediaStore entries from a killed process are removed.
        scope.launch { PublicStorage.cleanupPending(context) }
        // Files deleted outside Nova leave the Offline list.
        scope.launch {
            val rows = runCatching { dao.all() }.getOrNull().orEmpty()
            var removed = false
            for (row in rows) {
                val entry = row.toDomain()
                if (!PublicStorage.exists(context, entry)) {
                    runCatching { dao.delete(row.key) }
                    removed = true
                    Diagnose.log("Download", "Datei fehlt und wurde entfernt: Art=${entry.kind.name}")
                }
            }
            if (removed) {
                _entries.value = _entries.value.filterValues { PublicStorage.exists(context, it) }
            }
        }
    }

    fun enqueue(requests: List<DownloadRequest>) {
        if (requests.isEmpty()) return
        synchronized(queueLock) {
            val known = _entries.value.keys
            val active = _tasks.value
                .filter { it.state !is DownloadState.Failed }
                .mapTo(HashSet()) { it.request.key }
            var added = false
            for (request in requests) {
                if (request.key in known || request.key in active) continue
                if (queue.any { it.key == request.key }) continue
                updateTasks {
                    it.filterNot { task -> task.request.key == request.key } +
                        DownloadTask(request, DownloadState.Queued)
                }
                queue.addLast(request)
                added = true
            }
            if (added) ensureWorker()
        }
    }

    /** Cancels a queued or running download, or removes a failed entry. */
    fun cancel(key: String) {
        var job: Job? = null
        synchronized(queueLock) {
            queue.removeAll { it.key == key }
            val task = _tasks.value.firstOrNull { it.request.key == key }
            if (currentKey == key && task?.state is DownloadState.Running) {
                job = currentJob
            }
            updateTasks { list -> list.filterNot { it.request.key == key } }
        }
        job?.cancel()
    }

    /** Deletes saved files and their Offline entries. */
    fun remove(keys: Collection<String>) {
        val unique = keys.distinct()
        if (unique.isEmpty()) return
        unique.forEach { cancel(it) }
        scope.launch {
            for (key in unique) {
                val entry = _entries.value[key] ?: continue
                val deleted = PublicStorage.delete(context, entry)
                if (!deleted) {
                    Diagnose.log(
                        "Download",
                        "Löschen fehlgeschlagen: Art=${entry.kind.name}, Staffel=${entry.season}, Folge=${entry.number}"
                    )
                    continue
                }
                runCatching { dao.delete(key) }
                _entries.value = _entries.value - key
                Diagnose.log(
                    "Download",
                    "Gelöscht: Art=${entry.kind.name}, Staffel=${entry.season}, Folge=${entry.number}"
                )
            }
        }
    }

    private fun ensureWorker() {
        if (worker?.isActive == true) return
        worker = scope.launch {
            while (true) {
                val next = synchronized(queueLock) { queue.removeFirstOrNull() } ?: break
                if (_entries.value.containsKey(next.key)) {
                    updateTasks { list -> list.filterNot { it.request.key == next.key } }
                    continue
                }
                var taskJob: Job? = null
                synchronized(queueLock) {
                    // A cancel may have removed the task right after it left the queue.
                    if (_tasks.value.any { it.request.key == next.key }) {
                        currentKey = next.key
                        updateTasks { list ->
                            list.map {
                                if (it.request.key == next.key) {
                                    it.copy(state = DownloadState.Running(null))
                                } else it
                            }
                        }
                        taskJob = launch {
                            var published: PublicStorage.Published? = null
                            try {
                                val result = downloadOne(next) { percent ->
                                    updateTasks { list ->
                                        list.map {
                                            if (it.request.key == next.key &&
                                                it.state is DownloadState.Running
                                            ) {
                                                it.copy(state = DownloadState.Running(percent))
                                            } else it
                                        }
                                    }
                                }
                                published = result
                                currentCoroutineContext().ensureActive()
                                val entry = next.toEntry(result, System.currentTimeMillis())
                                dao.upsert(entry.toEntity())
                                // The user may have cancelled while the database was saving.
                                val keep = synchronized(queueLock) {
                                    val wanted = _tasks.value.any {
                                        it.request.key == next.key
                                    }
                                    if (wanted) {
                                        updateTasks { list ->
                                            list.filterNot { it.request.key == next.key }
                                        }
                                    }
                                    wanted
                                }
                                if (!keep) {
                                    throw CancellationException("Download abgebrochen.")
                                }
                                _entries.value = _entries.value + (entry.key to entry)
                                Diagnose.log(
                                    "Download",
                                    "Fertig: Art=${next.kind.name}, Staffel=${next.season}, " +
                                        "Folge=${next.number}, Größe=${entry.sizeBytes}"
                                )
                            } catch (c: CancellationException) {
                                withContext(NonCancellable) {
                                    published?.let {
                                        PublicStorage.deletePublished(context, it)
                                    }
                                    runCatching { dao.delete(next.key) }
                                }
                                throw c
                            } catch (t: Throwable) {
                                published?.let { PublicStorage.deletePublished(context, it) }
                                val message = DownloadLogic.errorMessage(t)
                                Diagnose.record(
                                    "Download",
                                    "Fehlgeschlagen: Art=${next.kind.name}, " +
                                        "Staffel=${next.season}, Folge=${next.number}",
                                    t
                                )
                                updateTasks { list ->
                                    list.map {
                                        if (it.request.key == next.key) {
                                            it.copy(state = DownloadState.Failed(message))
                                        } else it
                                    }
                                }
                            }
                        }
                        currentJob = taskJob
                    }
                }
                taskJob?.join()
                synchronized(queueLock) {
                    if (currentKey == next.key) {
                        currentKey = null
                        currentJob = null
                    }
                }
            }
        }
    }

    private suspend fun downloadOne(
        request: DownloadRequest,
        onProgress: (Int?) -> Unit
    ): PublicStorage.Published {
        val source = Sources.byId(request.source)
        val prefs = settings.flow.first()
        val hosters = source.hosters(request.pageUrl)
        if (hosters.isEmpty()) throw OfflineException("Kein Anbieter auf dieser Seite.")
        val preferred = PlaybackChoice.trackHosters(hosters, prefs.track, prefs.hoster)
        val candidates = preferred.ifEmpty { PlaybackChoice.fallbackHosters(hosters, prefs.hoster) }
        var last: Throwable? = null
        for (hoster in candidates) {
            currentCoroutineContext().ensureActive()
            try {
                val stream = source.resolve(hoster, request.pageUrl)
                val headers = buildMap {
                    val agent = stream.headers["User-Agent"]?.takeIf { it.isNotBlank() } ?: Net.UA
                    put("User-Agent", agent)
                    stream.referer?.let { put("Referer", it) }
                    putAll(stream.headers)
                }
                return if (looksLikeHls(stream.url)) {
                    val (finalUrl, text) = fetchText(stream.url, headers)
                    writeHls(request, headers, finalUrl, text, onProgress)
                } else {
                    downloadProgressive(request, stream.url, headers, onProgress)
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                if (t is OfflineException && t.message in STORAGE_ERRORS) throw t
                last = t
                Diagnose.log(
                    "Download",
                    "Anbieter fehlgeschlagen: Art=${request.kind.name}, " +
                        "Staffel=${request.season}, Fehler=${t.javaClass.simpleName}"
                )
            }
        }
        throw last ?: OfflineException("Kein Stream gefunden.")
    }

    private fun looksLikeHls(url: String): Boolean =
        url.substringBefore('?').substringBefore('#').lowercase().contains(".m3u8")

    private suspend fun writeHls(
        request: DownloadRequest,
        headers: Map<String, String>,
        finalUrl: String,
        text: String,
        onProgress: (Int?) -> Unit
    ): PublicStorage.Published {
        var media: HlsPlaylist.Media? = null
        var currentUrl = finalUrl
        var currentText = text
        var depth = 0
        while (media == null && depth < 3) {
            when (val parsed = HlsPlaylist.parse(currentText, currentUrl)) {
                is HlsPlaylist.Parsed.MasterList -> {
                    if (parsed.master.separateAudio) {
                        throw OfflineException("Dieser Stream lässt sich nicht speichern.")
                    }
                    val best = HlsPlaylist.bestVariant(parsed.master)
                        ?: throw OfflineException("Kein Stream gefunden.")
                    val fetched = fetchText(best.url, headers)
                    currentUrl = fetched.first
                    currentText = fetched.second
                    depth++
                }
                is HlsPlaylist.Parsed.MediaList -> media = parsed.media
                HlsPlaylist.Parsed.Invalid -> throw OfflineException("Kein Stream gefunden.")
            }
        }
        val list = media ?: throw OfflineException("Kein Stream gefunden.")
        if (list.encrypted) throw OfflineException("Die Datei ist geschützt und nicht speicherbar.")
        if (list.byteRange) throw OfflineException("Dieser Stream lässt sich nicht speichern.")
        if (!list.complete) throw OfflineException("Die Wiedergabeliste ist unvollständig.")
        if (list.segments.isEmpty()) throw OfflineException("Kein Stream gefunden.")
        val (extension, mime) = DownloadLogic.extensionFor(finalUrl, hls = true, fmp4 = list.fmp4)
        val output = PublicStorage.open(
            context,
            DownloadLogic.folderPath(request),
            DownloadLogic.fileBase(request),
            extension,
            mime
        )
        try {
            val total = list.segments.size + if (list.initUrl != null) 1 else 0
            var done = 0
            onProgress(0)
            list.initUrl?.let { initUrl ->
                currentCoroutineContext().ensureActive()
                output.write(fetchBytes(initUrl, headers))
                done++
                onProgress(done * 100 / total)
            }
            for (segment in list.segments) {
                currentCoroutineContext().ensureActive()
                output.write(fetchBytes(segment, headers))
                done++
                onProgress(done * 100 / total)
            }
            currentCoroutineContext().ensureActive()
            if (output.bytesWritten <= 0L) throw OfflineException("Die Datei ist leer.")
            return output.commit()
        } catch (c: CancellationException) {
            output.abort()
            throw c
        } catch (t: Throwable) {
            output.abort()
            throw t
        }
    }

    private suspend fun downloadProgressive(
        request: DownloadRequest,
        url: String,
        headers: Map<String, String>,
        onProgress: (Int?) -> Unit
    ): PublicStorage.Published = streamRequest(url, headers) { response ->
        val body = response.body ?: throw OfflineException("Die Datei ist leer.")
        val source = body.source()
        runCatching { source.request(16) }
        val peek = source.peek()
        val headSize = minOf(16, peek.buffer.size)
        val head = if (headSize > 0) peek.readByteArray(headSize) else ByteArray(0)
        if (HlsPlaylist.isPlaylist(String(head, Charsets.UTF_8))) {
            val text = body.string()
            writeHls(
                request,
                headers,
                response.request.url.toString(),
                text,
                onProgress
            )
        } else {
            val (extension, mime) = DownloadLogic.extensionFor(url, hls = false)
            val output = PublicStorage.open(
                context,
                DownloadLogic.folderPath(request),
                DownloadLogic.fileBase(request),
                extension,
                mime
            )
            try {
                val length = body.contentLength()
                var done = 0L
                var last = -1
                onProgress(null)
                val buffer = ByteArray(64 * 1024)
                body.byteStream().use { input ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        done += read
                        if (length > 0L) {
                            val percent = ((done * 100) / length).toInt().coerceIn(0, 100)
                            if (percent != last) {
                                last = percent
                                onProgress(percent)
                            }
                        }
                    }
                }
                currentCoroutineContext().ensureActive()
                if (output.bytesWritten <= 0L) throw OfflineException("Die Datei ist leer.")
                output.commit()
            } catch (c: CancellationException) {
                output.abort()
                throw c
            } catch (t: Throwable) {
                output.abort()
                throw t
            }
        }
    }

    private suspend fun fetchText(url: String, headers: Map<String, String>): Pair<String, String> =
        streamRequest(url, headers) { response ->
            val text = response.body?.string().orEmpty()
            if (!HlsPlaylist.isPlaylist(text)) throw OfflineException("Kein Stream gefunden.")
            response.request.url.toString() to text
        }

    private suspend fun fetchBytes(url: String, headers: Map<String, String>): ByteArray {
        var last: Throwable? = null
        for (attempt in 0..1) {
            try {
                val bytes = streamRequest(url, headers) { response ->
                    response.body?.bytes() ?: ByteArray(0)
                }
                if (bytes.isEmpty()) throw OfflineException("Die Datei ist leer.")
                return bytes
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                last = t
                if (attempt == 0) delay(500)
            }
        }
        throw last ?: OfflineException("Download fehlgeschlagen.")
    }

    private suspend fun <T> streamRequest(
        url: String,
        headers: Map<String, String>,
        block: suspend (Response) -> T
    ): T {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", headers["User-Agent"] ?: Net.UA)
        headers.forEach { (name, value) ->
            if (name.equals("User-Agent", ignoreCase = true)) return@forEach
            runCatching { builder.header(name, value) }
        }
        val call = Net.streamClient.newCall(builder.build())
        val job = currentCoroutineContext()[Job]
        val handle = job?.invokeOnCompletion { cause ->
            if (cause != null) runCatching { call.cancel() }
        }
        try {
            return withContext(Dispatchers.IO) {
                call.execute().use { response ->
                    if (!response.isSuccessful) throw HttpError(response.code, url)
                    block(response)
                }
            }
        } finally {
            handle?.dispose()
        }
    }

    private fun updateTasks(transform: (List<DownloadTask>) -> List<DownloadTask>) {
        synchronized(queueLock) {
            _tasks.value = transform(_tasks.value)
        }
    }

    private fun DownloadRequest.toEntry(published: PublicStorage.Published, now: Long) = DownloadEntry(
        key = key,
        showTitle = showTitle,
        title = title,
        kind = kind,
        source = source,
        poster = poster,
        season = season,
        number = number,
        seasonLabel = seasonLabel,
        pageUrl = pageUrl,
        localUri = published.localUri,
        relativePath = published.relativePath,
        fileName = published.fileName,
        mimeType = published.mimeType,
        sizeBytes = published.sizeBytes,
        addedAt = now
    )

    private fun DownloadEntry.toEntity() = DownloadEntity(
        key = key,
        showTitle = showTitle,
        title = title,
        kind = kind.name,
        source = source.name,
        poster = poster,
        season = season,
        number = number,
        seasonLabel = seasonLabel,
        pageUrl = pageUrl,
        localUri = localUri,
        relativePath = relativePath,
        fileName = fileName,
        mimeType = mimeType,
        sizeBytes = sizeBytes,
        addedAt = addedAt
    )

    private fun DownloadEntity.toDomain() = DownloadEntry(
        key = key,
        showTitle = showTitle,
        title = title,
        kind = runCatching { Kind.valueOf(kind) }.getOrDefault(Kind.ANIME),
        source = runCatching { SourceId.valueOf(source) }.getOrDefault(SourceId.ANIWORLD),
        poster = poster,
        season = season,
        number = number,
        seasonLabel = seasonLabel,
        pageUrl = pageUrl,
        localUri = localUri,
        relativePath = relativePath,
        fileName = fileName,
        mimeType = mimeType,
        sizeBytes = sizeBytes,
        addedAt = addedAt
    )

    companion object {
        private val STORAGE_ERRORS = setOf(
            "Speicherberechtigung fehlt.",
            "Die Datei konnte nicht gespeichert werden."
        )
    }
}
