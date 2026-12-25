package de.nova.player

import de.nova.player.data.AtomicFiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AtomicFilesTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun writesANewFile() {
        val file = File(folder.root, "cache.json")
        AtomicFiles.write(file, """{"a":1}""")
        assertEquals("""{"a":1}""", file.readText())
        assertFalse(File(folder.root, "cache.json.tmp").exists())
    }

    @Test
    fun replacesAnExistingFileWithoutLeavingATempFile() {
        val file = File(folder.root, "cache.json")
        file.writeText("""{"alt":true}""")
        AtomicFiles.write(file, """{"neu":true}""")
        assertEquals("""{"neu":true}""", file.readText())
        assertEquals(listOf("cache.json"), folder.root.list()?.toList())
    }

    @Test
    fun aFailedWriteKeepsTheOldFile() {
        val file = File(folder.root, "cache.json")
        file.writeText("""{"alt":true}""")
        // A folder at the temp path makes the write fail before the rename.
        val blocker = File(folder.root, "cache.json.tmp")
        assertTrue(blocker.mkdir())
        File(blocker, "blocker").writeText("x")
        val failed = runCatching { AtomicFiles.write(file, """{"neu":true}""") }.isFailure
        assertTrue(failed)
        assertEquals("""{"alt":true}""", file.readText())
        assertFalse(File(folder.root, "cache.json.tmp").isFile)
    }
}
