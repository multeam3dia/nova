package de.nova.player

import de.nova.player.metadata.MetadataCorrections
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MetadataCorrectionsTest {

    @Test
    fun correctionsLoadCachedOverAssetAndKeepValidIds() {
        val asset = """{"format":1,"titles":[{"key":"a","ids":{"imdb":"tt1111111","mal":10}},{"key":"onlyAsset","ids":{"imdb":"tt3333333"}}]}"""
        val cached = """{"format":1,"titles":[{"key":"a","ids":{"imdb":"tt2222222","mal":20}},{"key":"bad","ids":{"imdb":"nope","mal":-1}},{"key":"onlyMal","ids":{"imdb":"bad","mal":52299}}]}"""
        val c = MetadataCorrections.load(asset, cached)
        assertEquals("tt2222222", c.get("a")?.ids?.imdb)
        assertEquals(20, c.get("a")?.ids?.mal)
        assertEquals("tt3333333", c.get("onlyAsset")?.ids?.imdb)
        assertNull(c.get("bad"))
        assertEquals(52299, c.get("onlyMal")?.ids?.mal)
        assertNull(c.get("onlyMal")?.ids?.imdb)
    }

    @Test
    fun correctionsParseRejectsBrokenData() {
        assertNull(MetadataCorrections.parse("{ kaputt"))
        assertNull(MetadataCorrections.parse("""{"format":2,"titles":[]}"""))
        assertNull(MetadataCorrections.parse("""{"format":1,"titles":{}}"""))
        assertTrue(MetadataCorrections.load("kein json", null).get("a") == null)
    }
}
