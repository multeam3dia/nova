package de.nova.player

import de.nova.player.data.FolderCleanup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class FolderCleanupTest {
    private fun tempRoot(): File = Files.createTempDirectory("nova-cleanup").toFile()

    @Test
    fun removesEmptyFoldersUpToRootButKeepsRoot() {
        val root = tempRoot()
        val season = File(root, "Films/Staffel 1").apply { mkdirs() }
        val removed = FolderCleanup.pruneEmpty(season, root)
        assertEquals(2, removed)
        assertFalse(File(root, "Films").exists())
        assertTrue(root.isDirectory)
        root.deleteRecursively()
    }

    @Test
    fun keepsFolderThatStillHasAFile() {
        val root = tempRoot()
        val season = File(root, "Films/Staffel 2").apply { mkdirs() }
        val file = File(season, "Folge.mp4").apply { writeText("x") }
        val removed = FolderCleanup.pruneEmpty(season, root)
        assertEquals(0, removed)
        assertTrue(file.exists())
        root.deleteRecursively()
    }

    @Test
    fun stopsWhenMediaStoreStillListsAFile() {
        val root = tempRoot()
        val season = File(root, "Films/Staffel 3").apply { mkdirs() }
        val removed = FolderCleanup.pruneEmpty(season, root) { it == "Films/Staffel 3" }
        assertEquals(0, removed)
        assertTrue(season.isDirectory)
        root.deleteRecursively()
    }

    @Test
    fun ignoresStartAtRootOrOutsideRoot() {
        val root = tempRoot()
        val outside = File(root.parentFile, "other-${root.name}").apply { mkdirs() }
        assertEquals(0, FolderCleanup.pruneEmpty(root, root))
        assertEquals(0, FolderCleanup.pruneEmpty(outside, root))
        assertTrue(root.isDirectory)
        outside.deleteRecursively()
        root.deleteRecursively()
    }
}
