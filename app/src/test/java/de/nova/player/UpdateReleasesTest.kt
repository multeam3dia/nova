package de.nova.player

import de.nova.player.update.UpdateReleases
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateReleasesTest {

    private fun release(
        tag: String,
        apk: Boolean = true,
        prerelease: Boolean = false,
        draft: Boolean = false,
        body: String? = "Notiz $tag",
        name: String? = "Nova ${tag.removePrefix("v")}"
    ): String {
        val asset = if (apk) {
            """{"name":"Nova-${tag.removePrefix("v")}.apk",""" +
                """"browser_download_url":"https://github.com/x/y/releases/download/$tag/Nova.apk",""" +
                """"size":1234}"""
        } else ""
        return """{"tag_name":"$tag","name":${name?.let { "\"$it\"" } ?: "null"},""" +
            """"body":${body?.let { "\"$it\"" } ?: "null"},""" +
            """"draft":$draft,"prerelease":$prerelease,"assets":[$asset]}"""
    }

    private fun page(vararg entries: String): String = "[${entries.joinToString(",")}]"

    @Test
    fun newestTakesTheHighestVersionNotTheNextOrFirstOne() {
        // Installed is 0.9.50. Several newer versions exist, in mixed order.
        val parsed = UpdateReleases.parsePage(
            page(
                release("v0.9.52"),
                release("v0.9.55"),
                release("v0.9.51"),
                release("v0.9.54"),
                release("v0.9.53")
            )
        )
        assertEquals(5, parsed.rawCount)
        assertEquals("v0.9.55", UpdateReleases.newest(parsed.releases)?.tag)
    }

    @Test
    fun anOlderReleasePublishedLastDoesNotHideTheNewestVersion() {
        // GitHub lists releases by creation date, not by version.
        val parsed = UpdateReleases.parsePage(
            page(release("v0.9.54"), release("v0.9.55"), release("v0.10.0"))
        )
        assertEquals("v0.10.0", UpdateReleases.newest(parsed.releases)?.tag)
    }

    @Test
    fun parseSkipsDraftsPrereleasesAndReleasesWithoutApk() {
        val parsed = UpdateReleases.parsePage(
            page(
                release("v0.9.52"),
                release("v0.9.60", prerelease = true),
                release("v0.9.61", draft = true),
                release("v0.9.53", apk = false)
            )
        )
        assertEquals(4, parsed.rawCount)
        assertEquals(listOf("v0.9.52"), parsed.releases.map { it.tag })
        assertEquals("v0.9.52", UpdateReleases.newest(parsed.releases)?.tag)
        val only = parsed.releases.single()
        assertEquals("Nova 0.9.52", only.name)
        assertEquals("https://github.com/x/y/releases/download/v0.9.52/Nova.apk", only.apkUrl)
        assertEquals(1234L, only.apkSize)
        assertEquals("Notiz v0.9.52", only.notes)
    }

    @Test
    fun parseReadsNullFieldsAndBadInputSafely() {
        val parsed = UpdateReleases.parsePage(page(release("v0.9.55", body = null, name = null)))
        val only = parsed.releases.single()
        assertEquals("v0.9.55", only.tag)
        assertEquals("v0.9.55", only.name)
        assertTrue(only.notes.isEmpty())

        val broken = UpdateReleases.parsePage("keine Liste")
        assertEquals(0, broken.rawCount)
        assertTrue(broken.releases.isEmpty())
        assertNull(UpdateReleases.newest(emptyList()))
    }
}
