package de.nova.player

import de.nova.player.update.Version
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionTest {

    @Test
    fun newerMajor() = assertTrue(Version.isNewer("v1.0.0", "0.9.9"))

    @Test
    fun sameIsNotNewer() = assertFalse(Version.isNewer("0.2.0", "0.2.0"))

    @Test
    fun olderIsNotNewer() = assertFalse(Version.isNewer("0.1.0", "0.2.0"))

    @Test
    fun missingPartCountsAsZero() = assertFalse(Version.isNewer("1.2", "1.2.0"))

    @Test
    fun suffixIsIgnored() = assertTrue(Version.isNewer("v0.3.0-beta2", "0.2.9"))

    @Test
    fun partsAreRead() = assertEquals(listOf(1, 4, 2), Version.numbers("v1.4.2"))

    @Test
    fun versionCodeComesFromTheVersionName() {
        assertEquals(Version.codeOf(BuildConfig.VERSION_NAME), BuildConfig.VERSION_CODE)
    }

    @Test
    fun versionCodeGrowsWithEachVersionPart() {
        assertEquals(90_099, Version.codeOf("0.9.99"))
        assertTrue(Version.codeOf("0.9.99") > 298)
        assertTrue(Version.codeOf("0.9.100") > Version.codeOf("0.9.99"))
        assertTrue(Version.codeOf("0.10.0") > Version.codeOf("0.9.100"))
        assertTrue(Version.codeOf("1.0.0") > Version.codeOf("0.10.0"))
        assertTrue(Version.codeOf("v0.9.99") == Version.codeOf("0.9.99"))
    }
}
