package de.nova.player.data

import android.content.Context
import android.os.StatFs
import coil.Coil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * Shows how much space the app uses and frees the cache. Favorites, progress
 * and settings live in [Context.getFilesDir] and stay untouched.
 */
object StorageInfo {

    data class Usage(
        val dataBytes: Long,
        val cacheBytes: Long,
        val freeBytes: Long
    )

    suspend fun usage(context: Context): Usage = withContext(Dispatchers.IO) {
        Usage(
            // The Room database lives in databases/, next to the files.
            dataBytes = dirSize(context.filesDir) +
                dirSize(File(context.applicationInfo.dataDir, "databases")),
            cacheBytes = dirSize(context.cacheDir),
            freeBytes = runCatching {
                StatFs(context.cacheDir.path).availableBytes
            }.getOrDefault(0L)
        )
    }

    /**
     * Removes loaded covers and update files. Returns the number of bytes that
     * were freed.
     */
    suspend fun clearCache(context: Context): Long = withContext(Dispatchers.IO) {
        val before = dirSize(context.cacheDir)
        val loader = runCatching { Coil.imageLoader(context) }.getOrNull()
        runCatching { loader?.memoryCache?.clear() }
        runCatching { loader?.diskCache?.clear() }
        // Old update files and other temp files. A fresh APK may still be in
        // use by the installer or a running download, so it stays. The image
        // cache directory stays, because the image loader keeps using it.
        clearUpdatesIn(context.cacheDir)
        context.cacheDir.listFiles()?.forEach { child ->
            if (child.name != IMAGE_CACHE_DIR && child.name != UPDATES_DIR) {
                deleteRecursively(child)
            }
        }
        (before - dirSize(context.cacheDir)).coerceAtLeast(0L)
    }

    /** Deletes update APKs left over from an earlier app start. */
    fun clearOldUpdates(context: Context) {
        clearUpdatesIn(context.cacheDir)
    }

    /**
     * Deletes update files older than [maxAgeMs]. A fresh APK is kept, because
     * the installer may still read it. The file part of [clearOldUpdates], so
     * it can be tested without Android.
     */
    fun clearUpdatesIn(
        cacheDir: File,
        maxAgeMs: Long = UPDATE_MAX_AGE_MS,
        now: Long = System.currentTimeMillis()
    ) {
        val dir = File(cacheDir, UPDATES_DIR)
        dir.listFiles()?.forEach { child ->
            if (now - child.lastModified() > maxAgeMs) deleteRecursively(child)
        }
    }

    /** Size of all files in [dir], or 0 when it does not exist. */
    fun dirSize(dir: File?): Long {
        if (dir == null || !dir.exists()) return 0L
        if (dir.isFile) return dir.length()
        return dir.listFiles()?.sumOf { dirSize(it) } ?: 0L
    }

    /** Size in a short German form, e.g. "12,5 MB". */
    fun formatBytes(bytes: Long): String {
        val kb = 1024.0
        val mb = kb * 1024
        val gb = mb * 1024
        return when {
            bytes >= gb -> String.format(Locale.GERMANY, "%.2f GB", bytes / gb)
            bytes >= mb -> String.format(Locale.GERMANY, "%.1f MB", bytes / mb)
            bytes >= kb -> String.format(Locale.GERMANY, "%.0f KB", bytes / kb)
            else -> "$bytes Bytes"
        }
    }

    private fun deleteRecursively(file: File) {
        runCatching {
            if (file.isDirectory) file.listFiles()?.forEach { deleteRecursively(it) }
            file.delete()
        }
    }

    private const val UPDATES_DIR = "updates"
    private const val IMAGE_CACHE_DIR = "image_cache"
    const val UPDATE_MAX_AGE_MS = 24L * 60L * 60L * 1000L
}
