package de.nova.player.data

import android.Manifest
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

/**
 * Writes downloads directly into the public Movies/Nova folder. Android 10
 * and up uses a pending MediaStore item, older versions write a .part file
 * next to the target and rename it when the download is complete. No second
 * copy is needed.
 */
object PublicStorage {

    data class Published(
        val localUri: String,
        val relativePath: String,
        val fileName: String,
        val mimeType: String,
        val sizeBytes: Long
    )

    /** One open destination. Only one of commit or abort is kept. */
    class Output internal constructor(
        private val stream: OutputStream,
        private val finalize: (Long) -> Published,
        private val discard: () -> Unit
    ) {
        private var done = false
        private var bytes = 0L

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
    }

    fun hasPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return true
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
        return context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_GRANTED
    }

    /** Opens the final destination in Movies/Nova and returns a writer for it. */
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
        val discard: () -> Unit = { runCatching { resolver.delete(uri, null, null) } }
        return Output(
            stream = BufferedOutputStream(raw),
            finalize = { size ->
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
            discard = discard
        )
    }

    /** Deletes pending MediaStore items left behind when the app process was killed. */
    fun cleanupPending(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val resolver = context.contentResolver
        val collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val uris = ArrayList<Uri>()
        runCatching {
            resolver.query(
                collection,
                arrayOf(MediaStore.MediaColumns._ID),
                "${MediaStore.MediaColumns.IS_PENDING} = 1 AND " +
                    "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? AND " +
                    "${MediaStore.MediaColumns.OWNER_PACKAGE_NAME} = ?",
                arrayOf("${Environment.DIRECTORY_MOVIES}/$OFFLINE_FOLDER/%", context.packageName),
                null
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    uris.add(android.content.ContentUris.withAppendedId(collection, id))
                }
            }
        }
        uris.forEach { uri -> runCatching { resolver.delete(uri, null, null) } }
    }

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
        val discard: () -> Unit = { runCatching { part.delete() } }
        return Output(
            stream = BufferedOutputStream(raw),
            finalize = { size ->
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
            discard = discard
        )
    }

    /** Removes a file after a cancelled download that was already committed. */
    fun deletePublished(context: Context, published: Published) {
        val uri = runCatching { Uri.parse(published.localUri) }.getOrNull() ?: return
        if (uri.scheme == "content") {
            runCatching { context.contentResolver.delete(uri, null, null) }
        } else {
            uri.path?.let { runCatching { File(it).delete() } }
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
            return deleted || !exists(context, entry)
        }
        val file = uri.path?.let { File(it) } ?: return false
        val ok = runCatching { !file.exists() || file.delete() }.getOrDefault(false)
        if (ok) pruneEmptyFolders(file.parentFile)
        return ok
    }

    private fun pruneEmptyFolders(start: File?) {
        val movies = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)
        val root = File(movies, OFFLINE_FOLDER)
        var dir = start
        while (dir != null &&
            dir.absolutePath.startsWith(root.absolutePath) &&
            dir.absolutePath != root.absolutePath &&
            dir.list()?.isEmpty() == true
        ) {
            if (!dir.delete()) break
            dir = dir.parentFile
        }
    }
}
