package de.nova.player.data

import android.Manifest
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.system.Os
import android.system.OsConstants
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.io.RandomAccessFile

/**
 * Writes downloads directly into the public Movies/Nova folder. Android 10
 * and up uses a pending MediaStore item, older versions write a .part file
 * next to the target and rename it when the download is complete. No second
 * copy is needed. Pending items and .part files can be reopened to continue
 * after an app restart.
 */
object PublicStorage {

    data class Published(
        val localUri: String,
        val relativePath: String,
        val fileName: String,
        val mimeType: String,
        val sizeBytes: Long
    )

    /** An unfinished destination found on disk or in MediaStore. */
    data class PartialFile(
        val uri: String,
        val bytes: Long,
        val fileName: String?,
        val mime: String?,
        val folder: String?
    )

    /** One open destination. Only one of commit or abort is kept. */
    class Output internal constructor(
        val partialUri: String,
        private val stream: OutputStream,
        private val finalize: (Long) -> Published,
        private val discard: () -> Unit,
        initialBytes: Long = 0L
    ) {
        private var done = false
        private var bytes = initialBytes

        val bytesWritten: Long get() = bytes

        fun write(data: ByteArray) {
            write(data, 0, data.size)
        }

        fun write(data: ByteArray, offset: Int, length: Int) {
            if (done) throw OfflineException("Die Datei konnte nicht gespeichert werden.")
            try {
                stream.write(data, offset, length)
            } catch (t: Throwable) {
                throw OfflineException("Die Datei konnte nicht gespeichert werden.")
            }
            bytes += length
        }

        fun flush() {
            if (done) throw OfflineException("Die Datei konnte nicht gespeichert werden.")
            try {
                stream.flush()
            } catch (t: Throwable) {
                throw OfflineException("Die Datei konnte nicht gespeichert werden.")
            }
        }

        fun commit(): Published {
            if (done) throw OfflineException("Die Datei konnte nicht gespeichert werden.")
            done = true
            try {
                stream.close()
            } catch (t: Throwable) {
                runCatching { discard() }
                throw OfflineException("Die Datei konnte nicht gespeichert werden.")
            }
            return try {
                finalize(bytes)
            } catch (t: Throwable) {
                runCatching { discard() }
                if (t is OfflineException) throw t
                throw OfflineException("Die Datei konnte nicht gespeichert werden.")
            }
        }

        fun abort() {
            if (done) return
            done = true
            runCatching { stream.close() }
            runCatching { discard() }
        }

        /** Closes the stream but keeps the partial file, e.g. when pausing. */
        fun keep() {
            if (done) return
            done = true
            runCatching { stream.flush() }
            runCatching { stream.close() }
        }
    }

    fun hasPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return true
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
        return context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_GRANTED
    }

    /** Opens a new final destination in Movies/Nova and returns a writer for it. */
    fun open(
        context: Context,
        folder: String,
        baseName: String,
        extension: String,
        mime: String
    ): Output {
        if (!hasPermission(context)) {
            throw OfflineException("Speicherberechtigung fehlt.")
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            openModern(context, folder, baseName, extension, mime)
        } else {
            openLegacy(folder, baseName, extension, mime)
        }
    }

    /** Reads the current state of an unfinished destination, or null if it is gone. */
    fun inspectPartial(context: Context, uriString: String): PartialFile? {
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return null
        if (uri.scheme == "content") {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
            val resolver = context.contentResolver
            var pending = false
            var owned = false
            var sizeFromDb = 0L
            var fileName: String? = null
            var mime: String? = null
            var folder = OFFLINE_FOLDER
            runCatching {
                val columns = arrayOf(
                    MediaStore.MediaColumns.DISPLAY_NAME,
                    MediaStore.MediaColumns.SIZE,
                    MediaStore.MediaColumns.MIME_TYPE,
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    MediaStore.MediaColumns.IS_PENDING,
                    MediaStore.MediaColumns.OWNER_PACKAGE_NAME
                )
                resolver.query(uri, columns, null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        pending = cursor.getInt(4) == 1
                        val owner = cursor.getString(5)
                        owned = owner == null || owner == context.packageName
                        sizeFromDb = cursor.getLong(1).coerceAtLeast(0L)
                        fileName = cursor.getString(0)
                        mime = cursor.getString(2)
                        val relative = cursor.getString(3).orEmpty().trimEnd('/')
                        folder = relative
                            .removePrefix("${Environment.DIRECTORY_MOVIES}/")
                            .ifEmpty { OFFLINE_FOLDER }
                    }
                }
            }
            if (!pending || !owned) return null
            // The MediaStore SIZE column may lag while the file is open. Ask
            // the file descriptor for the real length instead.
            val actual = runCatching {
                resolver.openFileDescriptor(uri, "r")?.use { it.statSize }
            }.getOrNull()
            val bytes = actual?.takeIf { it >= 0L } ?: sizeFromDb
            return PartialFile(
                uri = uri.toString(),
                bytes = bytes,
                fileName = fileName,
                mime = mime,
                folder = folder
            )
        }
        if (uri.scheme == "file") {
            val file = uri.path?.let { File(it) } ?: return null
            if (!file.isFile) return null
            return PartialFile(
                uri = uri.toString(),
                bytes = file.length(),
                fileName = null,
                mime = null,
                folder = null
            )
        }
        return null
    }

    /** Cuts a saved partial destination down to [size] bytes, e.g. after an unsaved segment. */
    fun truncatePartial(context: Context, existing: PartialFile, size: Long): Boolean {
        if (size < 0L) return false
        val uri = runCatching { Uri.parse(existing.uri) }.getOrNull() ?: return false
        return if (uri.scheme == "content") {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
            runCatching {
                context.contentResolver.openFileDescriptor(uri, "rw")?.use { pfd ->
                    Os.ftruncate(pfd.fileDescriptor, size)
                    pfd.statSize == size
                } ?: false
            }.getOrDefault(false)
        } else if (uri.scheme == "file") {
            val file = uri.path?.let { File(it) } ?: return false
            if (!file.isFile) return false
            runCatching {
                RandomAccessFile(file, "rw").use { it.setLength(size) }
                file.length() == size
            }.getOrDefault(false)
        } else {
            false
        }
    }

    /** Reopens a saved partial destination to append more bytes. Null if this fails. */
    fun reopenPartial(
        context: Context,
        existing: PartialFile,
        folder: String,
        baseName: String,
        extension: String,
        mime: String,
        exactSize: Boolean = false
    ): Output? {
        if (!hasPermission(context)) {
            throw OfflineException("Speicherberechtigung fehlt.")
        }
        val uri = runCatching { Uri.parse(existing.uri) }.getOrNull() ?: return null
        return if (uri.scheme == "content") {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
            reopenModern(context, existing, uri, folder, baseName, extension, mime, exactSize)
        } else if (uri.scheme == "file") {
            reopenLegacy(existing, folder, baseName, extension, mime, exactSize)
        } else {
            null
        }
    }

    private fun openModern(
        context: Context,
        folder: String,
        baseName: String,
        extension: String,
        mime: String
    ): Output {
        val resolver = context.contentResolver
        val relativeDir = "${Environment.DIRECTORY_MOVIES}/$folder"
        val taken = existingNames(resolver, relativeDir)
        val fileName = DownloadLogic.uniqueFileName(baseName, extension, taken::contains)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativeDir)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = runCatching {
            resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
        }.getOrNull() ?: throw OfflineException("Die Datei konnte nicht gespeichert werden.")
        val raw = runCatching { resolver.openOutputStream(uri) }.getOrNull()
        if (raw == null) {
            runCatching { resolver.delete(uri, null, null) }
            throw OfflineException("Die Datei konnte nicht gespeichert werden.")
        }
        return modernOutput(resolver, uri, folder, fileName, mime, raw, 0L)
    }

    private fun reopenModern(
        context: Context,
        existing: PartialFile,
        uri: Uri,
        folder: String,
        baseName: String,
        extension: String,
        mime: String,
        exactSize: Boolean
    ): Output? {
        val resolver = context.contentResolver
        val pfd = runCatching { resolver.openFileDescriptor(uri, "rw") }.getOrNull() ?: return null
        val fd = pfd.fileDescriptor
        val position = existing.bytes
        val seek = runCatching { Os.lseek(fd, position, OsConstants.SEEK_SET) }.getOrNull()
        if (seek == null) {
            runCatching { pfd.close() }
            return null
        }
        val raw = ParcelFileDescriptor.AutoCloseOutputStream(pfd)
        val finalFolder = existing.folder ?: folder
        val finalName = existing.fileName ?: "$baseName.$extension"
        val finalMime = existing.mime ?: mime
        return modernOutput(
            resolver,
            uri,
            finalFolder,
            finalName,
            finalMime,
            raw,
            position,
            exactSize
        )
    }

    private fun modernOutput(
        resolver: ContentResolver,
        uri: Uri,
        folder: String,
        fileName: String,
        mime: String,
        raw: OutputStream,
        initialBytes: Long,
        exactSize: Boolean = false
    ): Output {
        val discard: () -> Unit = { runCatching { resolver.delete(uri, null, null) } }
        return Output(
            partialUri = uri.toString(),
            stream = BufferedOutputStream(raw),
            finalize = { size ->
                if (exactSize) {
                    val trimmed = runCatching {
                        resolver.openFileDescriptor(uri, "rw")?.use { pfd ->
                            Os.ftruncate(pfd.fileDescriptor, size)
                            pfd.statSize == size
                        } ?: false
                    }.getOrDefault(false)
                    if (!trimmed) {
                        discard()
                        throw OfflineException("Die Datei konnte nicht gespeichert werden.")
                    }
                }
                val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                val updated = runCatching { resolver.update(uri, done, null, null) }.getOrDefault(0)
                if (updated <= 0) {
                    runCatching { resolver.delete(uri, null, null) }
                    throw OfflineException("Die Datei konnte nicht gespeichert werden.")
                }
                Published(
                    localUri = uri.toString(),
                    relativePath = folder,
                    fileName = fileName,
                    mimeType = mime,
                    sizeBytes = size
                )
            },
            discard = discard,
            initialBytes = initialBytes
        )
    }

    private fun openLegacy(
        folder: String,
        baseName: String,
        extension: String,
        mime: String
    ): Output {
        val baseDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)
        val dir = File(baseDir, folder)
        if (!dir.exists() && !dir.mkdirs()) {
            throw OfflineException("Die Datei konnte nicht gespeichert werden.")
        }
        val taken = dir.list()?.toSet().orEmpty()
        val fileName = DownloadLogic.uniqueFileName(baseName, extension, taken::contains)
        val target = File(dir, fileName)
        val part = File(dir, ".nova-${System.nanoTime()}.part")
        val raw = runCatching { FileOutputStream(part) }.getOrNull()
        if (raw == null) {
            throw OfflineException("Die Datei konnte nicht gespeichert werden.")
        }
        return legacyOutput(part, target, folder, fileName, mime, raw, 0L)
    }

    private fun reopenLegacy(
        existing: PartialFile,
        folder: String,
        baseName: String,
        extension: String,
        mime: String,
        exactSize: Boolean
    ): Output? {
        val uri = runCatching { Uri.parse(existing.uri) }.getOrNull() ?: return null
        val part = uri.path?.let { File(it) } ?: return null
        if (!part.isFile) return null
        val baseDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)
        val dir = File(baseDir, folder)
        if (!dir.exists() && !dir.mkdirs()) return null
        val taken = dir.list()?.toSet().orEmpty()
        val fileName = DownloadLogic.uniqueFileName(baseName, extension, taken::contains)
        val target = File(dir, fileName)
        val raf = runCatching {
            RandomAccessFile(part, "rw").apply { seek(existing.bytes) }
        }.getOrNull() ?: return null
        val raw = object : OutputStream() {
            override fun write(b: Int) = raf.write(b)
            override fun write(b: ByteArray, off: Int, len: Int) = raf.write(b, off, len)
            override fun close() = raf.close()
        }
        return legacyOutput(part, target, folder, fileName, mime, raw, existing.bytes, exactSize)
    }

    private fun legacyOutput(
        part: File,
        target: File,
        folder: String,
        fileName: String,
        mime: String,
        raw: OutputStream,
        initialBytes: Long,
        exactSize: Boolean = false
    ): Output {
        val discard: () -> Unit = { runCatching { part.delete() } }
        return Output(
            partialUri = Uri.fromFile(part).toString(),
            stream = BufferedOutputStream(raw),
            finalize = { size ->
                if (exactSize) {
                    val trimmed = runCatching {
                        RandomAccessFile(part, "rw").use { it.setLength(size) }
                        part.length() == size
                    }.getOrDefault(false)
                    if (!trimmed) {
                        discard()
                        throw OfflineException("Die Datei konnte nicht gespeichert werden.")
                    }
                }
                if (target.exists() || !part.renameTo(target)) {
                    runCatching { part.delete() }
                    throw OfflineException("Die Datei konnte nicht gespeichert werden.")
                }
                Published(
                    localUri = Uri.fromFile(target).toString(),
                    relativePath = folder,
                    fileName = fileName,
                    mimeType = mime,
                    sizeBytes = size
                )
            },
            discard = discard,
            initialBytes = initialBytes
        )
    }

    /**
     * Deletes pending MediaStore items or .part files left behind when the app
     * process was killed. Referenced partial files of saved tasks are kept.
     */
    fun cleanupPending(context: Context, keep: Set<String> = emptySet()) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            cleanupLegacyParts(keep)
            return
        }
        val resolver = context.contentResolver
        val collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val uris = ArrayList<Uri>()
        val folders = HashSet<String>()
        runCatching {
            resolver.query(
                collection,
                arrayOf(
                    MediaStore.MediaColumns._ID,
                    MediaStore.MediaColumns.RELATIVE_PATH
                ),
                "${MediaStore.MediaColumns.IS_PENDING} = 1 AND " +
                    "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? AND " +
                    "${MediaStore.MediaColumns.OWNER_PACKAGE_NAME} = ?",
                arrayOf("${Environment.DIRECTORY_MOVIES}/$OFFLINE_FOLDER/%", context.packageName),
                null
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    val uri = ContentUris.withAppendedId(collection, id)
                    if (uri.toString() !in keep) {
                        uris.add(uri)
                        cursor.getString(1)?.takeIf { it.isNotBlank() }?.let { folders.add(it) }
                    }
                }
            }
        }
        uris.forEach { uri -> runCatching { resolver.delete(uri, null, null) } }
        folders.forEach { folder -> pruneEmptyFolders(context, folder) }
    }

    /** Removes incomplete .part files from older Android versions after a crash. */
    private fun cleanupLegacyParts(keep: Set<String>) {
        val movies = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)
        val root = File(movies, OFFLINE_FOLDER)
        if (!root.exists()) return
        runCatching {
            root.walkTopDown().forEach { file ->
                if (file.isFile && file.name.startsWith(".nova-") &&
                    file.name.endsWith(".part")
                ) {
                    val uri = Uri.fromFile(file).toString()
                    if (uri !in keep) runCatching { file.delete() }
                }
            }
        }
    }

    /** Deletes one unfinished destination and its empty folders. */
    fun deletePartial(context: Context, uriString: String) {
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return
        if (uri.scheme == "content") {
            val folder = relativeFolderOf(context, uri)
            runCatching { context.contentResolver.delete(uri, null, null) }
            folder?.let { pruneEmptyFolders(context, it) }
        } else if (uri.scheme == "file") {
            val file = uri.path?.let { File(it) } ?: return
            runCatching { file.delete() }
            pruneEmptyFolders(file.parentFile)
        }
    }

    /** Folder below Movies, e.g. "Movies/Nova/Serie/Staffel 1", of a saved file. */
    private fun relativeFolderOf(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(MediaStore.MediaColumns.RELATIVE_PATH),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0)?.takeIf { it.isNotBlank() } else null
        }
    }.getOrNull()

    private fun existingNames(resolver: ContentResolver, relativeDir: String): Set<String> {
        val names = HashSet<String>()
        val dir = if (relativeDir.endsWith("/")) relativeDir else "$relativeDir/"
        runCatching {
            resolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
                "${MediaStore.MediaColumns.RELATIVE_PATH} = ?",
                arrayOf(dir),
                null
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    cursor.getString(0)?.let { names.add(it) }
                }
            }
        }
        return names
    }

    /** Removes a file after a cancelled download that was already committed. */
    fun deletePublished(context: Context, published: Published) {
        val uri = runCatching { Uri.parse(published.localUri) }.getOrNull() ?: return
        if (uri.scheme == "content") {
            runCatching { context.contentResolver.delete(uri, null, null) }
            pruneEmptyFolders(context, published.relativePath)
        } else {
            val file = uri.path?.let { File(it) }
            file?.let { runCatching { it.delete() } }
            pruneEmptyFolders(file?.parentFile)
        }
    }

    /** True when the saved file still exists, e.g. the user did not delete it outside Nova. */
    fun exists(context: Context, entry: DownloadEntry): Boolean {
        val uri = runCatching { Uri.parse(entry.localUri) }.getOrNull() ?: return false
        return if (uri.scheme == "content") {
            runCatching {
                context.contentResolver.query(
                    uri,
                    arrayOf(MediaStore.MediaColumns._ID),
                    null,
                    null,
                    null
                )?.use { it.moveToFirst() } ?: false
            }.getOrDefault(false)
        } else {
            val file = uri.path?.let { File(it) } ?: return false
            file.exists() && file.length() > 0L
        }
    }

    /** Deletes the saved file and empty folders below Movies/Nova. */
    fun delete(context: Context, entry: DownloadEntry): Boolean {
        val uri = runCatching { Uri.parse(entry.localUri) }.getOrNull() ?: return false
        if (uri.scheme == "content") {
            val deleted = runCatching { context.contentResolver.delete(uri, null, null) > 0 }
                .getOrDefault(false)
            if (!deleted && exists(context, entry)) return false
            // MediaStore removes the file, but leaves empty folders behind.
            pruneEmptyFolders(context, entry.relativePath)
            return true
        }
        val file = uri.path?.let { File(it) } ?: return false
        val ok = runCatching { !file.exists() || file.delete() }.getOrDefault(false)
        if (ok) pruneEmptyFolders(file.parentFile)
        return ok
    }

    /**
     * Removes empty folders below Movies/Nova, starting at [relativePath]. This
     * also cleans up folders whose files MediaStore deleted, e.g. Films or
     * Staffel folders. MediaStore is asked first, so a folder with a saved
     * file is never removed.
     */
    fun pruneEmptyFolders(context: Context?, relativePath: String?) {
        val raw = relativePath?.trim()?.trim('/')?.takeIf { it.isNotEmpty() } ?: return
        val movies = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)
        val root = File(movies, OFFLINE_FOLDER)
        val relative = raw.removePrefix("${Environment.DIRECTORY_MOVIES}/")
        val used = context?.let { mediaStoreFoldersWithFiles(it) }
        FolderCleanup.pruneEmpty(File(movies, relative), root) { rel ->
            val folder = "$OFFLINE_FOLDER/$rel"
            used?.any { it == folder || it.startsWith("$folder/") } == true
        }
    }

    private fun pruneEmptyFolders(start: File?) {
        val movies = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)
        FolderCleanup.pruneEmpty(start, File(movies, OFFLINE_FOLDER))
    }

    /** Folders below Movies/Nova that still hold a MediaStore file, below Movies. */
    private fun mediaStoreFoldersWithFiles(context: Context): Set<String>? = runCatching {
        val result = HashSet<String>()
        val prefix = "${Environment.DIRECTORY_MOVIES}/"
        val selection = "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
        val args = arrayOf("$prefix$OFFLINE_FOLDER/%")
        context.contentResolver.query(
            MediaStore.Files.getContentUri("external"),
            arrayOf(MediaStore.MediaColumns.RELATIVE_PATH),
            selection,
            args,
            null
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val path = cursor.getString(0).orEmpty().trimEnd('/')
                if (path.isNotEmpty()) result.add(path.removePrefix(prefix))
            }
        }
        result
    }.getOrNull()
}
