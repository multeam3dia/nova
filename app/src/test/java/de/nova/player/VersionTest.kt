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
}
