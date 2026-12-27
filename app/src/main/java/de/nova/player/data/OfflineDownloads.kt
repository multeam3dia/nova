package de.nova.player.data

import android.content.Context
import de.nova.player.core.HttpError
import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.core.SourceId
import de.nova.player.core.readBytesLimited
import de.nova.player.core.readTextLimited
import de.nova.player.data.db.DownloadEntity
import de.nova.player.data.db.DownloadQueueEntity
import de.nova.player.data.db.NovaDatabase
import de.nova.player.player.PlaybackChoice
import de.nova.player.source.Sources
import de.nova.player.work.DownloadService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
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
 * Waiting tasks and unfinished destination files survive an app restart and
 * continue automatically.
 */
class OfflineDownloads(
    private val context: Context,
    private val settings: SettingsStore,
    private val cache: ContentCache? = null
) {

    private val dao = NovaDatabase.get(context).downloadDao()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queueLock = Any()
    private val queue = ArrayDeque<DownloadTask>()
    private var worker: Job? = null
    private var currentJob: Job? = null
    private var currentKey: String? = null
    private var ready = false
    private var sequence = 0L
    private val cancelledBeforeReady = HashSet<String>()
    private val keepPartialOnCancel = HashSet<String>()
    private val persistOps = Channel<suspend () -> Unit>(Channel.UNLIMITED)

    private val _entries = MutableStateFlow<Map<String, DownloadEntry>>(emptyMap())
    val entries: StateFlow<Map<String, DownloadEntry>> = _entries.asStateFlow()

    private val _tasks = MutableStateFlow<List<DownloadTask>>(emptyList())
    val tasks: StateFlow<List<DownloadTask>> = _tasks.asStateFlow()

    init {
        scope.launch {
            dao.downloads().collect { rows ->
                val entries = rows.associate { it.key to it.toDomain() }
                _entries.value = entries
                syncPinnedTitles(entries)
            }
        }
        // One consumer keeps the order of saved queue changes. It starts at
        // once so a new download is saved without waiting for cleanup.
        scope.launch {
            for (op in persistOps) runCatching { op() }
        }
        scope.launch {
            val rows = runCatching { dao.queueRows() }.getOrDefault(emptyList())
            val keep = rows.mapNotNull { it.partialUri }.toSet()
            runCatching { PublicStorage.cleanupPending(context, keep) }
            val completed = runCatching { dao.all() }
                .getOrDefault(emptyList())
                .mapTo(HashSet()) { it.key }
            rows.filter { it.key in completed }.forEach { row ->
                runCatching { dao.deleteQueue(row.key) }
            }
            val saved = rows
                .filter { it.key !in completed }
                .mapNotNull { row -> runCatching { row.toQueued() }.getOrNull() }
            synchronized(queueLock) {
                sequence = maxOf(sequence, rows.maxOfOrNull { it.sequence } ?: 0L)
                val occupied = buildSet {
                    addAll(completed)
                    addAll(_entries.value.keys)
                    addAll(_tasks.value.map { it.request.key })
                    addAll(queue.map { it.request.key })
                    addAll(cancelledBeforeReady)
                }
                val restored = DownloadLogic.restoredTasks(saved, occupied)
                if (restored.isNotEmpty()) {
                    _tasks.value = restored + _tasks.value
                    restored.filter { it.state is DownloadState.Queued }.asReversed()
                        .forEach { task -> queue.addFirst(task) }
                }
                cancelledBeforeReady.clear()
                ready = true
            }
            if (DownloadLogic.hasActive(_tasks.value)) ensureDownloadService()
            ensureWorker()
        }
        // Files deleted outside Nova leave the Offline list.
        scope.launch {
            val rows = runCatching { dao.all() }.getOrNull().orEmpty()
            var removed = false
            for (row in rows) {
                val entry = row.toDomain()
                if (!PublicStorage.exists(context, entry)) {
                    runCatching { dao.delete(row.key) }
                    PublicStorage.pruneEmptyFolders(context, entry.relativePath)
                    removed = true
                    Diagnose.log("Download", "Datei fehlt und wurde entfernt: Art=${entry.kind.name}")
                }
            }
            if (removed) {
                _entries.value = _entries.value.filterValues { PublicStorage.exists(context, it) }
                syncPinnedTitles(_entries.value)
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
                if (queue.any { it.request.key == request.key }) continue
                sequence += 1
                val task = DownloadTask(request, DownloadState.Queued, sequence)
                updateTasks {
                    it.filterNot { old -> old.request.key == request.key } + task
                }
                queue.addLast(task)
                persist {
                    dao.upsertQueue(
                        request.toQueueEntity(sequence, STATE_QUEUED, DownloadPartial(), null)
                    )
                }
                added = true
            }
            if (added) {
                ensureDownloadService()
                ensureWorker()
            }
        }
    }

    /**
     * Saves the direct download choice first, then queues the requests. The
     * app scope keeps the order even when the screen closes right away.
     */
    fun enqueueDirect(requests: List<DownloadRequest>, directDownload: Boolean) {
        if (requests.isEmpty()) return
        scope.launch {
            runCatching { settings.setDirectDownload(directDownload) }
            enqueue(requests)
        }
    }

    /** Cancels a queued or running download, or removes a failed entry. */
    fun cancel(key: String) {
        var job: Job? = null
        var partialUri: String? = null
        synchronized(queueLock) {
            if (!ready) cancelledBeforeReady.add(key)
            keepPartialOnCancel.remove(key)
            queue.removeAll { it.request.key == key }
            val task = _tasks.value.firstOrNull { it.request.key == key }
            partialUri = task?.partial?.uri
            if (currentKey == key && task?.state is DownloadState.Running) {
                job = currentJob
            }
            updateTasks { list -> list.filterNot { it.request.key == key } }
        }
        persist { dao.deleteQueue(key) }
        job?.cancel()
        val stalePartial = partialUri
        if (job == null && stalePartial != null) {
            scope.launch { PublicStorage.deletePartial(context, stalePartial) }
        }
    }

    /** Pauses a waiting or running download and keeps its partial file. */
    fun pause(key: String) {
        var job: Job? = null
        synchronized(queueLock) {
            val task = _tasks.value.firstOrNull { it.request.key == key } ?: return
            val state = task.state
            if (state !is DownloadState.Queued && state !is DownloadState.Running) return
            val paused = when (state) {
                is DownloadState.Running -> DownloadState.Paused(
                    percent = state.percent,
                    loadedBytes = state.loadedBytes,
                    totalBytes = state.totalBytes,
                    approxTotal = state.approxTotal
                )
                else -> DownloadState.Paused(loadedBytes = task.partial.bytes)
            }
            keepPartialOnCancel.add(key)
            queue.removeAll { it.request.key == key }
            updateTasks { list ->
                list.map {
                    if (it.request.key == key) it.copy(state = paused) else it
                }
            }
            persist {
                dao.upsertQueue(
                    task.request.toQueueEntity(task.sequence, STATE_PAUSED, task.partial, null)
                )
            }
            if (currentKey == key) job = currentJob
        }
        job?.cancel()
    }

    /** Continues a paused download from its saved partial file. */
    fun resume(key: String) {
        var start = false
        synchronized(queueLock) {
            val task = _tasks.value.firstOrNull { it.request.key == key } ?: return
            if (task.state !is DownloadState.Paused) return
            if (_entries.value.containsKey(key)) return
            if (queue.any { it.request.key == key }) return
            val queued = task.copy(state = DownloadState.Queued)
            updateTasks { list ->
                list.map { if (it.request.key == key) queued else it }
            }
            queue.addLast(queued)
            persist {
                dao.upsertQueue(
                    task.request.toQueueEntity(task.sequence, STATE_QUEUED, task.partial, null)
                )
            }
            start = true
        }
        if (start) {
            ensureDownloadService()
            ensureWorker()
        }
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
                syncPinnedTitles(_entries.value)
                Diagnose.log(
                    "Download",
                    "Gelöscht: Art=${entry.kind.name}, Staffel=${entry.season}, Folge=${entry.number}"
                )
            }
        }
    }

    /** Keeps the cached title pages of the saved downloads until the last one is removed. */
    private fun syncPinnedTitles(entries: Map<String, DownloadEntry>) {
        val contentCache = cache ?: return
        runCatching {
            contentCache.setPinnedTitles(
                DownloadLogic.pinnedTitles(entries.values) { contentCache.savedDetails(it) }
            )
        }
    }

    private fun ensureWorker() {
        synchronized(queueLock) {
            if (!ready || worker?.isActive == true) return
            worker = scope.launch {
                ensureDownloadService()
                while (true) {
                    val nextTask = synchronized(queueLock) { queue.removeFirstOrNull() } ?: break
                    val next = nextTask.request
                    if (_entries.value.containsKey(next.key)) {
                        updateTasks { list ->
                            list.filterNot {
                                it.request.key == next.key && it.sequence == nextTask.sequence
                            }
                        }
                        persist { dao.deleteQueue(next.key) }
                        continue
                    }
                    var taskJob: Job? = null
                    var startPartial = nextTask.partial
                    synchronized(queueLock) {
                        // A cancel or pause may have changed the task right after it left the queue.
                        val current = _tasks.value.firstOrNull {
                            it.request.key == next.key && it.sequence == nextTask.sequence
                        }
                        if (current != null && current.state is DownloadState.Queued) {
                            startPartial = current.partial
                            currentKey = next.key
                            updateTasks { list ->
                                list.map {
                                    if (it.request.key == next.key &&
                                        it.sequence == nextTask.sequence
                                    ) {
                                        it.copy(
                                            state = DownloadState.Running(
                                                null,
                                                startPartial.bytes
                                            )
                                        )
                                    } else it
                                }
                            }
                            persist {
                                dao.upsertQueue(
                                    next.toQueueEntity(
                                        nextTask.sequence,
                                        STATE_RUNNING,
                                        startPartial,
                                        null
                                    )
                                )
                            }
                            taskJob = launch {
                                var partial = startPartial
                                var published: PublicStorage.Published? = null
                                try {
                                    val result = downloadOne(
                                        next,
                                        partial,
                                        onProgress = { progress ->
                                            updateTasks { list ->
                                                list.map {
                                                    if (it.request.key == next.key &&
                                                        it.sequence == nextTask.sequence &&
                                                        it.state is DownloadState.Running
                                                    ) {
                                                        it.copy(
                                                            state = DownloadState.Running(
                                                                progress.percent,
                                                                progress.loadedBytes,
                                                                progress.totalBytes,
                                                                progress.approxTotal
                                                            )
                                                        )
                                                    } else it
                                                }
                                            }
                                        },
                                        onPartial = { updated ->
                                            partial = updated
                                            updateTasks { list ->
                                                list.map {
                                                    if (it.request.key == next.key &&
                                                        it.sequence == nextTask.sequence
                                                    ) {
                                                        val withPartial = it.copy(partial = updated)
                                                        val state = it.state
                                                        if (state is DownloadState.Running) {
                                                            withPartial.copy(
                                                                state = state.copy(
                                                                    loadedBytes = maxOf(
                                                                        state.loadedBytes,
                                                                        updated.bytes
                                                                    )
                                                                )
                                                            )
                                                        } else {
                                                            withPartial
                                                        }
                                                    } else it
                                                }
                                            }
                                            persistAndWait {
                                                dao.upsertQueue(
                                                    next.toQueueEntity(
                                                        nextTask.sequence,
                                                        STATE_RUNNING,
                                                        updated,
                                                        null
                                                    )
                                                )
                                            }
                                        }
                                    )
                                    published = result
                                    currentCoroutineContext().ensureActive()
                                    val entry = next.toEntry(result, System.currentTimeMillis())
                                    dao.upsert(entry.toEntity())
                                    // The user may have cancelled while the database was saving.
                                    val keep = synchronized(queueLock) {
                                        val wanted = _tasks.value.any {
                                            it.request.key == next.key &&
                                                it.sequence == nextTask.sequence
                                        }
                                        if (wanted) {
                                            keepPartialOnCancel.remove(next.key)
                                            persist { dao.deleteQueue(next.key) }
                                            _entries.value = _entries.value + (entry.key to entry)
                                            updateTasks { list ->
                                                list.filterNot {
                                                    it.request.key == next.key &&
                                                        it.sequence == nextTask.sequence
                                                }
                                            }
                                        }
                                        wanted
                                    }
                                    if (!keep) {
                                        throw CancellationException("Download abgebrochen.")
                                    }
                                    Diagnose.log(
                                        "Download",
                                        "Fertig: Art=${next.kind.name}, Staffel=${next.season}, " +
                                            "Folge=${next.number}, Größe=${entry.sizeBytes}"
                                    )
                                } catch (c: CancellationException) {
                                    val keptState = synchronized(queueLock) {
                                        val current = _tasks.value.firstOrNull {
                                            it.request.key == next.key &&
                                                it.sequence == nextTask.sequence
                                        }?.state
                                        if (current is DownloadState.Paused ||
                                            current is DownloadState.Queued
                                        ) {
                                            updateTasks { list ->
                                                list.map {
                                                    if (it.request.key == next.key &&
                                                        it.sequence == nextTask.sequence &&
                                                        (it.state is DownloadState.Paused ||
                                                            it.state is DownloadState.Queued)
                                                    ) {
                                                        it.copy(partial = partial)
                                                    } else it
                                                }
                                            }
                                            if (current is DownloadState.Queued) {
                                                val queuedIndex = queue.indexOfFirst {
                                                    it.request.key == next.key &&
                                                        it.sequence == nextTask.sequence
                                                }
                                                if (queuedIndex >= 0) {
                                                    queue[queuedIndex] =
                                                        queue[queuedIndex].copy(partial = partial)
                                                }
                                            }
                                            current
                                        } else {
                                            null
                                        }
                                    }
                                    if (keptState != null) {
                                        // The file and its checkpoint stay for pause/resume.
                                        withContext(NonCancellable) {
                                            val stateName = if (keptState is DownloadState.Paused) {
                                                STATE_PAUSED
                                            } else {
                                                STATE_QUEUED
                                            }
                                            persistAndWait {
                                                dao.upsertQueue(
                                                    next.toQueueEntity(
                                                        nextTask.sequence,
                                                        stateName,
                                                        partial,
                                                        null
                                                    )
                                                )
                                            }
                                        }
                                        throw c
                                    }
                                    val replaced = synchronized(queueLock) {
                                        _tasks.value.any {
                                            it.request.key == next.key &&
                                                it.sequence != nextTask.sequence
                                        }
                                    }
                                    withContext(NonCancellable) {
                                        published?.let {
                                            PublicStorage.deletePublished(context, it)
                                        }
                                        runCatching { dao.delete(next.key) }
                                        partial.uri?.let { uri ->
                                            PublicStorage.deletePartial(context, uri)
                                        }
                                    }
                                    if (!replaced) persist { dao.deleteQueue(next.key) }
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
                                    var saveFailed = false
                                    var replaced = false
                                    var deleteRow = false
                                    synchronized(queueLock) {
                                        keepPartialOnCancel.remove(next.key)
                                        val wanted = _tasks.value.any {
                                            it.request.key == next.key &&
                                                it.sequence == nextTask.sequence
                                        }
                                        if (wanted) {
                                            updateTasks { list ->
                                                list.map {
                                                    if (it.request.key == next.key &&
                                                        it.sequence == nextTask.sequence
                                                    ) {
                                                        it.copy(
                                                            state = DownloadState.Failed(message)
                                                        )
                                                    } else it
                                                }
                                            }
                                            persist {
                                                dao.upsertQueue(
                                                    next.toQueueEntity(
                                                        nextTask.sequence,
                                                        STATE_FAILED,
                                                        DownloadPartial(),
                                                        message
                                                    )
                                                )
                                            }
                                            saveFailed = true
                                        } else {
                                            replaced = _tasks.value.any {
                                                it.request.key == next.key &&
                                                    it.sequence != nextTask.sequence
                                            }
                                            deleteRow = !replaced
                                        }
                                    }
                                    partial.uri?.let { uri ->
                                        PublicStorage.deletePartial(context, uri)
                                    }
                                    if (!saveFailed && deleteRow) {
                                        persist { dao.deleteQueue(next.key) }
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
    }

    private suspend fun downloadOne(
        request: DownloadRequest,
        partial: DownloadPartial,
        onProgress: (DownloadProgress) -> Unit,
        onPartial: suspend (DownloadPartial) -> Unit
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
                    writeHls(
                        request,
                        headers,
                        finalUrl,
                        text,
                        prefs.directDownload,
                        partial,
                        onProgress,
                        onPartial
                    )
                } else {
                    downloadProgressive(
                        request,
                        stream.url,
                        headers,
                        prefs.directDownload,
                        partial,
                        onProgress,
                        onPartial
                    )
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                if (isTaskPaused(request.key)) {
                    throw CancellationException("Download pausiert.")
                }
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
        directDownload: Boolean,
        partial: DownloadPartial,
        onProgress: (DownloadProgress) -> Unit,
        onPartial: suspend (DownloadPartial) -> Unit
    ): PublicStorage.Published {
        val (resolved, list) = loadHlsMedia(finalUrl, text, headers, directDownload)
        val currentUrl = resolved.first
        if (list.unsupportedEncryption) {
            throw OfflineException("Die Datei ist geschützt und nicht speicherbar.")
        }
        if (list.encrypted && list.keys.size != list.segments.size) {
            throw OfflineException("Die Datei ist geschützt und nicht speicherbar.")
        }
        if (list.byteRange) throw OfflineException("Dieser Stream lässt sich nicht speichern.")
        if (!list.complete) throw OfflineException("Die Wiedergabeliste ist unvollständig.")
        if (list.segments.isEmpty()) throw OfflineException("Kein Stream gefunden.")
        val items = buildList {
            list.initUrl?.let { add(HlsItem(it, null, 0L)) }
            list.segments.forEachIndexed { index, url ->
                add(
                    HlsItem(
                        url,
                        list.keys.getOrNull(index),
                        list.mediaSequence + index
                    )
                )
            }
        }
        val total = items.size
        val tag = DownloadLogic.hlsTag(
            currentUrl,
            total,
            list.initUrl != null,
            list.fmp4
        )
        val (extension, mime) = DownloadLogic.extensionFor(finalUrl, hls = true, fmp4 = list.fmp4)
        var done = 0
        var existing: PublicStorage.PartialFile? = null
        var exactSize = false
        if (partial.uri != null) {
            val info = PublicStorage.inspectPartial(context, partial.uri)
            val plan = if (info != null) {
                DownloadLogic.hlsResume(partial, tag, total, info.bytes)
            } else {
                null
            }
            if (info != null && plan != null) {
                val cut = plan.truncateTo
                val truncated = cut?.let { size ->
                    PublicStorage.truncatePartial(context, info, size)
                } ?: true
                if (truncated) {
                    existing = cut?.let { size -> info.copy(bytes = size) } ?: info
                    done = plan.step
                } else if (cut != null) {
                    // Cut failed: reopen at the checkpoint and overwrite the
                    // unsaved tail with the same segments. Commit trims it.
                    existing = info.copy(bytes = cut)
                    done = plan.step
                    exactSize = true
                } else {
                    PublicStorage.deletePartial(context, info.uri)
                }
            } else {
                PublicStorage.deletePartial(context, partial.uri)
            }
        }
        var output: PublicStorage.Output
        if (existing != null) {
            val reopened = PublicStorage.reopenPartial(
                context,
                existing,
                DownloadLogic.folderPath(request),
                DownloadLogic.fileBase(request),
                extension,
                mime,
                exactSize
            )
            if (reopened != null) {
                output = reopened
            } else {
                PublicStorage.deletePartial(context, existing.uri)
                done = 0
                output = PublicStorage.open(
                    context,
                    DownloadLogic.folderPath(request),
                    DownloadLogic.fileBase(request),
                    extension,
                    mime
                )
            }
        } else {
            output = PublicStorage.open(
                context,
                DownloadLogic.folderPath(request),
                DownloadLogic.fileBase(request),
                extension,
                mime
            )
        }
        fun reportProgress() {
            val percent = if (total > 0) done * 100 / total else null
            val estimate = DownloadLogic.hlsTotalBytes(output.bytesWritten, done, total)
            onProgress(
                DownloadProgress(
                    percent = percent,
                    loadedBytes = output.bytesWritten,
                    totalBytes = estimate?.first,
                    approxTotal = estimate?.second ?: false
                )
            )
        }
        try {
            // Save the pending file URI (and the last checkpoint) before more
            // bytes follow, so a crash never leaves an unknown partial file.
            onPartial(DownloadPartial(output.partialUri, output.bytesWritten, done, tag))
            reportProgress()
            var savedBytes = output.bytesWritten
            var savedDone = done
            var savedAt = System.currentTimeMillis()
            val keyCache = HashMap<String, ByteArray>()
            for (index in done until items.size) {
                currentCoroutineContext().ensureActive()
                val item = items[index]
                val keyInfo = item.key
                if (keyInfo == null) {
                    // Clear segments go straight into the file, never fully into memory.
                    streamSegment(item.url, headers, output)
                } else {
                    val keyBytes = keyCache.getOrPut(keyInfo.uri) {
                        fetchBytes(keyInfo.uri, headers, MAX_KEY_BYTES)
                    }
                    if (keyBytes.size != 16) {
                        throw OfflineException("Die Datei ist geschützt und nicht speicherbar.")
                    }
                    // Encrypted segments stay in memory twice (cipher and plain),
                    // so they get a much lower limit than clear segments.
                    val data = fetchBytes(item.url, headers, MAX_ENCRYPTED_SEGMENT_BYTES)
                    val iv = keyInfo.iv ?: DownloadLogic.sequenceIv(item.sequence)
                    val plain = try {
                        DownloadLogic.decryptAes128(data, keyBytes, iv)
                    } catch (c: CancellationException) {
                        throw c
                    } catch (_: Throwable) {
                        throw OfflineException(
                            "Der geschützte Abschnitt konnte nicht entschlüsselt werden."
                        )
                    }
                    output.write(plain)
                }
                output.flush()
                done = index + 1
                reportProgress()
                val now = System.currentTimeMillis()
                // Save the resume state only after enough progress, not after
                // every single segment. A checkpoint always ends at a full segment.
                if (DownloadLogic.shouldSaveHlsCheckpoint(
                        segmentsSince = done - savedDone,
                        bytesSince = output.bytesWritten - savedBytes,
                        elapsedMs = now - savedAt
                    )
                ) {
                    onPartial(DownloadPartial(output.partialUri, output.bytesWritten, done, tag))
                    savedBytes = output.bytesWritten
                    savedDone = done
                    savedAt = now
                }
            }
            currentCoroutineContext().ensureActive()
            if (output.bytesWritten <= 0L) throw OfflineException("Die Datei ist leer.")
            if (done != savedDone) {
                onPartial(DownloadPartial(output.partialUri, output.bytesWritten, done, tag))
            }
            return output.commit()
        } catch (c: CancellationException) {
            if (isTaskPaused(request.key)) output.keep() else output.abort()
            throw c
        } catch (t: Throwable) {
            if (isTaskPaused(request.key)) {
                output.keep()
                throw CancellationException("Download pausiert.")
            }
            output.abort()
            throw t
        }
    }

    /**
     * Follows a master playlist to a media playlist. With direct download on,
     * every usable variant is tried and the best fMP4 variant wins. When none
     * exists, the best variant is used as before.
     */
    private suspend fun loadHlsMedia(
        url: String,
        text: String,
        headers: Map<String, String>,
        directDownload: Boolean,
        depth: Int = 0
    ): Pair<Pair<String, String>, HlsPlaylist.Media> {
        return when (val parsed = HlsPlaylist.parse(text, url)) {
            is HlsPlaylist.Parsed.MasterList -> {
                if (depth >= 3) throw OfflineException("Kein Stream gefunden.")
                val variants = HlsPlaylist.downloadVariants(parsed.master)
                if (variants.isEmpty()) {
                    if (parsed.master.separateAudio) {
                        throw OfflineException(
                            "Dieser Stream hat getrennten Ton und lässt sich nicht speichern."
                        )
                    }
                    throw OfflineException("Kein Stream gefunden.")
                }
                if (!directDownload) {
                    val fetched = fetchText(variants.first().url, headers)
                    loadHlsMedia(fetched.first, fetched.second, headers, false, depth + 1)
                } else {
                    var fallback: Pair<Pair<String, String>, HlsPlaylist.Media>? = null
                    var last: Throwable? = null
                    for (variant in variants) {
                        val resolved = try {
                            val fetched = fetchText(variant.url, headers)
                            loadHlsMedia(fetched.first, fetched.second, headers, true, depth + 1)
                        } catch (c: CancellationException) {
                            throw c
                        } catch (t: Throwable) {
                            last = t
                            continue
                        }
                        val good = HlsPlaylist.downloadable(resolved.second)
                        if (fallback == null ||
                            (!HlsPlaylist.downloadable(fallback.second) && good)
                        ) {
                            fallback = resolved
                        }
                        if (resolved.second.fmp4 && good) return resolved
                    }
                    fallback ?: throw last ?: OfflineException("Kein Stream gefunden.")
                }
            }
            is HlsPlaylist.Parsed.MediaList -> (url to text) to parsed.media
            HlsPlaylist.Parsed.Invalid -> throw OfflineException("Kein Stream gefunden.")
        }
    }

    private data class HlsItem(
        val url: String,
        val key: HlsPlaylist.MediaKey?,
        val sequence: Long
    )

    private class RangeUnusable : Exception()

    private suspend fun downloadProgressive(
        request: DownloadRequest,
        url: String,
        headers: Map<String, String>,
        directDownload: Boolean,
        partial: DownloadPartial,
        onProgress: (DownloadProgress) -> Unit,
        onPartial: suspend (DownloadPartial) -> Unit
    ): PublicStorage.Published {
        val (extension, mime) = DownloadLogic.extensionFor(url, hls = false)
        val tag = DownloadLogic.progressiveTag(url, extension, mime)
        var existing: PublicStorage.PartialFile? = null
        var offset = 0L
        if (partial.uri != null) {
            val info = PublicStorage.inspectPartial(context, partial.uri)
            offset = if (info != null) {
                DownloadLogic.progressiveResumeBytes(partial, tag, info.bytes)
            } else {
                0L
            }
            // Keep the saved partial until the response shows whether this URL
            // is an HLS playlist. An old HLS partial must reach writeHls.
            if (offset > 0L && info != null) {
                existing = info
            }
        }
        var retried = false
        while (true) {
            val useExisting = existing
            val useOffset = offset
            val requestHeaders = if (useOffset > 0L) {
                headers + ("Range" to "bytes=$useOffset-")
            } else {
                headers
            }
            try {
                return streamRequest(url, requestHeaders) { response ->
                    val body = response.body ?: throw OfflineException("Die Datei ist leer.")
                    val source = body.source()
                    runCatching { source.request(16) }
                    val peek = source.peek()
                    val headSize = minOf(16, peek.buffer.size)
                    val head = if (headSize > 0) peek.readByteArray(headSize) else ByteArray(0)
                    if (HlsPlaylist.isPlaylist(String(head, Charsets.UTF_8))) {
                        useExisting?.uri?.let { PublicStorage.deletePartial(context, it) }
                        val text = readTextLimited(body, MAX_PLAYLIST_BYTES)
                        writeHls(
                            request,
                            headers,
                            response.request.url.toString(),
                            text,
                            directDownload,
                            partial,
                            onProgress,
                            onPartial
                        )
                    } else {
                        if (partial.uri != null && useExisting == null) {
                            PublicStorage.deletePartial(context, partial.uri)
                        }
                        var resumeOffset = useOffset
                        var existingFile = useExisting
                        if (resumeOffset > 0L && existingFile != null) {
                            if (response.code != 206) {
                                PublicStorage.deletePartial(context, existingFile.uri)
                                existingFile = null
                                resumeOffset = 0L
                            } else {
                                val start = DownloadLogic.contentRangeStart(
                                    response.header("Content-Range")
                                )
                                if (start != resumeOffset) throw RangeUnusable()
                            }
                        } else {
                            existingFile = null
                            resumeOffset = 0L
                        }
                        val output = if (resumeOffset > 0L && existingFile != null) {
                            PublicStorage.reopenPartial(
                                context,
                                existingFile,
                                DownloadLogic.folderPath(request),
                                DownloadLogic.fileBase(request),
                                extension,
                                mime
                            ) ?: throw RangeUnusable()
                        } else {
                            PublicStorage.open(
                                context,
                                DownloadLogic.folderPath(request),
                                DownloadLogic.fileBase(request),
                                extension,
                                mime
                            )
                        }
                        try {
                            onPartial(
                                DownloadPartial(output.partialUri, output.bytesWritten, 0, tag)
                            )
                            val length = body.contentLength()
                            val startBytes = output.bytesWritten
                            val total = if (resumeOffset > 0L && length >= 0L) {
                                startBytes + length
                            } else {
                                length
                            }
                            var done = startBytes
                            var last = -1
                            onProgress(
                                DownloadProgress(
                                    percent = if (total > 0L) {
                                        ((done * 100) / total).toInt().coerceIn(0, 100)
                                    } else {
                                        null
                                    },
                                    loadedBytes = done,
                                    totalBytes = total.takeIf { it > 0L }
                                )
                            )
                            val buffer = ByteArray(64 * 1024)
                            var lastFlushBytes = startBytes
                            var lastFlushTime = System.currentTimeMillis()
                            body.byteStream().use { input ->
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val read = input.read(buffer)
                                    if (read < 0) break
                                    output.write(buffer, 0, read)
                                    done += read
                                    if (total > 0L) {
                                        val percent =
                                            ((done * 100) / total).toInt().coerceIn(0, 100)
                                        if (percent != last) {
                                            last = percent
                                            onProgress(
                                                DownloadProgress(
                                                    percent = percent,
                                                    loadedBytes = done,
                                                    totalBytes = total
                                                )
                                            )
                                        }
                                    }
                                    val now = System.currentTimeMillis()
                                    val changed = output.bytesWritten > lastFlushBytes
                                    if (changed && (output.bytesWritten - lastFlushBytes >=
                                            1024L * 1024L || now - lastFlushTime >= 2000L)
                                    ) {
                                        output.flush()
                                        lastFlushBytes = output.bytesWritten
                                        lastFlushTime = now
                                        onPartial(
                                            DownloadPartial(
                                                output.partialUri,
                                                output.bytesWritten,
                                                0,
                                                tag
                                            )
                                        )
                                    }
                                }
                            }
                            currentCoroutineContext().ensureActive()
                            if (output.bytesWritten <= 0L) {
                                throw OfflineException("Die Datei ist leer.")
                            }
                            if (output.bytesWritten > lastFlushBytes) {
                                output.flush()
                                lastFlushBytes = output.bytesWritten
                                onPartial(
                                    DownloadPartial(
                                        output.partialUri,
                                        output.bytesWritten,
                                        0,
                                        tag
                                    )
                                )
                            }
                            output.commit()
                        } catch (c: CancellationException) {
                            if (isTaskPaused(request.key)) output.keep() else output.abort()
                            throw c
                        } catch (t: Throwable) {
                            if (isTaskPaused(request.key)) {
                                output.keep()
                                throw CancellationException("Download pausiert.")
                            }
                            output.abort()
                            throw t
                        }
                    }
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                if (isTaskPaused(request.key)) {
                    throw CancellationException("Download pausiert.")
                }
                val unusable = t is RangeUnusable || (t is HttpError && t.code == 416)
                if (useOffset > 0L && !retried && unusable) {
                    useExisting?.uri?.let { PublicStorage.deletePartial(context, it) }
                    existing = null
                    offset = 0L
                    retried = true
                    continue
                }
                throw t
            }
        }
    }

    private suspend fun fetchText(url: String, headers: Map<String, String>): Pair<String, String> =
        streamRequest(url, headers) { response ->
            val text = response.body?.let { readTextLimited(it, MAX_PLAYLIST_BYTES) }.orEmpty()
            if (!HlsPlaylist.isPlaylist(text)) throw OfflineException("Kein Stream gefunden.")
            response.request.url.toString() to text
        }

    private suspend fun fetchBytes(
        url: String,
        headers: Map<String, String>,
        limitBytes: Long = MAX_SEGMENT_BYTES
    ): ByteArray {
        var last: Throwable? = null
        for (attempt in 0..1) {
            try {
                val bytes = streamRequest(url, headers) { response ->
                    response.body?.let { readBytesLimited(it, limitBytes) } ?: ByteArray(0)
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

    /** Streams one clear HLS segment into the output file with a size limit. */
    private suspend fun streamSegment(
        url: String,
        headers: Map<String, String>,
        output: PublicStorage.Output
    ) {
        var last: Throwable? = null
        for (attempt in 0..1) {
            var written = 0L
            try {
                streamRequest(url, headers) { response ->
                    val body = response.body ?: throw OfflineException("Die Datei ist leer.")
                    if (body.contentLength() > MAX_SEGMENT_BYTES) {
                        throw OfflineException("Die Datei ist zu groß.")
                    }
                    body.byteStream().use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            written += read
                            if (written > MAX_SEGMENT_BYTES) {
                                throw OfflineException("Die Datei ist zu groß.")
                            }
                            output.write(buffer, 0, read)
                        }
                    }
                    if (written <= 0L) throw OfflineException("Die Datei ist leer.")
                }
                return
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                last = t
                // A retry after partial writes would append the segment twice.
                if (written > 0L) throw t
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

    /** Queues one save operation; the single consumer keeps their order. */
    private fun persist(op: suspend () -> Unit) {
        persistOps.trySend(op)
    }

    /** Saves one checkpoint and waits until it is written, before more data follows. */
    private suspend fun persistAndWait(op: suspend () -> Unit) {
        val done = CompletableDeferred<Unit>()
        val sent = persistOps.trySend {
            runCatching { op() }
            done.complete(Unit)
        }.isSuccess
        if (!sent) {
            runCatching { op() }
            return
        }
        done.await()
    }

    private fun isTaskPaused(key: String): Boolean = synchronized(queueLock) {
        key in keepPartialOnCancel ||
            _tasks.value.any { it.request.key == key && it.state is DownloadState.Paused }
    }

    /** Starts the foreground service when waiting or running tasks exist. */
    fun ensureService() {
        if (DownloadLogic.hasActive(_tasks.value)) ensureDownloadService()
    }

    private fun ensureDownloadService() {
        runCatching { DownloadService.start(context) }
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

    private fun DownloadRequest.toQueueEntity(
        sequence: Long,
        state: String,
        partial: DownloadPartial,
        message: String?
    ) = DownloadQueueEntity(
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
        sequence = sequence,
        state = state,
        message = message,
        partialUri = partial.uri,
        partialBytes = partial.bytes,
        partialSegments = partial.segmentsDone,
        partialTag = partial.tag
    )

    private fun DownloadQueueEntity.toQueued(): QueuedDownload {
        val request = DownloadRequest(
            key = key,
            showTitle = showTitle,
            title = title,
            kind = runCatching { Kind.valueOf(kind) }.getOrDefault(Kind.ANIME),
            source = runCatching { SourceId.valueOf(source) }.getOrDefault(SourceId.ANIWORLD),
            poster = poster,
            season = season,
            number = number,
            seasonLabel = seasonLabel,
            pageUrl = pageUrl
        )
        val restored = when (state) {
            STATE_FAILED -> DownloadState.Failed(
                message?.takeIf { it.isNotBlank() } ?: "Download fehlgeschlagen."
            )
            STATE_PAUSED -> DownloadState.Paused(loadedBytes = partialBytes)
            else -> DownloadState.Queued
        }
        val partial = DownloadPartial(
            uri = partialUri,
            bytes = partialBytes,
            segmentsDone = partialSegments,
            tag = partialTag
        )
        return QueuedDownload(request, sequence, restored, partial)
    }

    companion object {
        private const val MAX_PLAYLIST_BYTES = 4L * 1024 * 1024
        private const val MAX_SEGMENT_BYTES = 64L * 1024 * 1024
        private const val MAX_ENCRYPTED_SEGMENT_BYTES = 16L * 1024 * 1024
        private const val MAX_KEY_BYTES = 64L
        private const val STATE_QUEUED = "QUEUED"
        private const val STATE_RUNNING = "RUNNING"
        private const val STATE_PAUSED = "PAUSED"
        private const val STATE_FAILED = "FAILED"
        private val STORAGE_ERRORS = setOf(
            "Speicherberechtigung fehlt.",
            "Die Datei konnte nicht gespeichert werden."
        )
    }
}
