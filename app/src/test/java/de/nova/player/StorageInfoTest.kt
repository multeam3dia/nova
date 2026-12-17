package de.nova.player

import de.nova.player.data.StorageInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class StorageInfoTest {

    @Test
    fun formatsBytesInGerman() {
        assertEquals("0 Bytes", StorageInfo.formatBytes(0))
        assertEquals("512 Bytes", StorageInfo.formatBytes(512))
        assertEquals("2 KB", StorageInfo.formatBytes(2048))
        assertEquals("5,0 MB", StorageInfo.formatBytes(5L * 1024 * 1024))
        assertEquals("2,50 GB", StorageInfo.formatBytes((2.5 * 1024 * 1024 * 1024).toLong()))
    }

    @Test
    fun dirSizeCountsAllFilesInSubdirectories() {
        val root = Files.createTempDirectory("nova-size").toFile()
        try {
            File(root, "a.txt").writeBytes(ByteArray(100))
            val sub = File(root, "sub").apply { mkdirs() }
            File(sub, "b.txt").writeBytes(ByteArray(250))
            assertEquals(350L, StorageInfo.dirSize(root))
            assertEquals(0L, StorageInfo.dirSize(File(root, "fehlt")))
            assertEquals(0L, StorageInfo.dirSize(null))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun clearOldUpdatesRemovesOnlyOldUpdateFiles() {
        val cache = Files.createTempDirectory("nova-cache").toFile()
        try {
            val now = 10_000_000_000L
            val updates = File(cache, "updates").apply { mkdirs() }
            val old = File(updates, "old.apk").apply {
                writeBytes(ByteArray(1024))
                setLastModified(now - 2 * StorageInfo.UPDATE_MAX_AGE_MS)
            }
            val fresh = File(updates, "fresh.apk").apply {
                writeBytes(ByteArray(1024))
                setLastModified(now - 60_000L)
            }
            val cover = File(cache, "image_cache").apply { mkdirs() }
            val image = File(cover, "cover.jpg").apply { writeBytes(ByteArray(64)) }
            StorageInfo.clearUpdatesIn(cache, now = now)
            assertFalse(old.exists())
            assertTrue(fresh.exists())
            assertTrue(image.exists())
        } finally {
            cache.deleteRecursively()
        }
    }
}
