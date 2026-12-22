package de.nova.player

import de.nova.player.data.HlsPlaylist
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HlsPlaylistTest {

    @Test
    fun recognizesPlaylistWithBomAndSpaces() {
        assertTrue(HlsPlaylist.isPlaylist("\uFEFF\n  #EXTM3U\n#EXT-X-ENDLIST"))
        assertFalse(HlsPlaylist.isPlaylist("<html>blocked</html>"))
        assertFalse(HlsPlaylist.isPlaylist(""))
    }

    @Test
    fun parsesMasterAndChoosesBestVariant() {
        val text = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360
            low/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2500000,RESOLUTION=1280x720
            https://cdn.example.test/high/index.m3u8?token=1
            #EXT-X-STREAM-INF:BANDWIDTH=1800000,RESOLUTION=1280x720
            mid/index.m3u8
        """.trimIndent()
        val parsed = HlsPlaylist.parse(text, "https://cdn.example.test/hls/master.m3u8")
        assertTrue(parsed is HlsPlaylist.Parsed.MasterList)
        val master = (parsed as HlsPlaylist.Parsed.MasterList).master
        assertEquals(3, master.variants.size)
        assertFalse(master.separateAudio)
        assertEquals("https://cdn.example.test/hls/low/index.m3u8", master.variants[0].url)
        assertEquals("https://cdn.example.test/high/index.m3u8?token=1", master.variants[1].url)
        assertEquals(640, master.variants[0].width)
        val best = HlsPlaylist.bestVariant(master)
        assertEquals("https://cdn.example.test/high/index.m3u8?token=1", best?.url)
        assertEquals(2500000L, best?.bandwidth)
    }

    @Test
    fun marksSeparateAudioTracks() {
        val text = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="Deutsch"
            #EXT-X-STREAM-INF:BANDWIDTH=2000000,RESOLUTION=1280x720,AUDIO="aud"
            video.m3u8
        """.trimIndent()
        val master = (HlsPlaylist.parse(text, "https://h.test/master.m3u8") as HlsPlaylist.Parsed.MasterList).master
        assertTrue(master.separateAudio)
        assertTrue(master.variants.single().separateAudio)
        assertNull(HlsPlaylist.bestMuxedVariant(master))
    }

    @Test
    fun bestMuxedVariantSkipsSeparateAudioVariants() {
        val text = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="Deutsch"
            #EXT-X-STREAM-INF:BANDWIDTH=3000000,RESOLUTION=1920x1080,AUDIO="aud"
            high-audio.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2000000,RESOLUTION=1280x720
            muxed-720.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=1000000,RESOLUTION=640x360
            muxed-360.m3u8
        """.trimIndent()
        val master = (HlsPlaylist.parse(text, "https://h.test/master.m3u8")
            as HlsPlaylist.Parsed.MasterList).master
        assertEquals(
            "https://h.test/muxed-720.m3u8",
            HlsPlaylist.bestMuxedVariant(master)?.url
        )
    }

    @Test
    fun downloadVariantsSkipsSeparateAudioAndSortsBestFirst() {
        val text = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="Deutsch"
            #EXT-X-STREAM-INF:BANDWIDTH=3000000,RESOLUTION=1920x1080,AUDIO="aud"
            high-audio.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=1000000,RESOLUTION=640x360
            muxed-360.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2000000,RESOLUTION=1280x720
            muxed-720.m3u8
        """.trimIndent()
        val master = (HlsPlaylist.parse(text, "https://h.test/master.m3u8")
            as HlsPlaylist.Parsed.MasterList).master
        assertEquals(
            listOf("https://h.test/muxed-720.m3u8", "https://h.test/muxed-360.m3u8"),
            HlsPlaylist.downloadVariants(master).map { it.url }
        )

        val plain = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360
            low.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2500000,RESOLUTION=1280x720
            high.m3u8
        """.trimIndent()
        val plainMaster = (HlsPlaylist.parse(plain, "https://h.test/master.m3u8")
            as HlsPlaylist.Parsed.MasterList).master
        assertEquals(
            listOf("https://h.test/high.m3u8", "https://h.test/low.m3u8"),
            HlsPlaylist.downloadVariants(plainMaster).map { it.url }
        )
    }

    @Test
    fun downloadableAcceptsClearAndAesVodAndRejectsProtectedOrBrokenLists() {
        fun media(extra: String) = (HlsPlaylist.parse(
            "#EXTM3U\n$extra\n#EXTINF:10.0,\nseg.ts\n#EXT-X-ENDLIST",
            "https://h.test/a.m3u8"
        ) as HlsPlaylist.Parsed.MediaList).media

        assertTrue(HlsPlaylist.downloadable(media("")))
        assertTrue(HlsPlaylist.downloadable(media("""#EXT-X-KEY:METHOD=AES-128,URI="key.bin""")))
        assertFalse(HlsPlaylist.downloadable(media("#EXT-X-BYTERANGE:1000@0")))
        assertFalse(HlsPlaylist.downloadable(media("#EXT-X-KEY:METHOD=SAMPLE-AES,URI=\"key.bin\"")))

        val fmp4 = (HlsPlaylist.parse(
            """
                #EXTM3U
                #EXT-X-MAP:URI="init.mp4"
                #EXT-X-KEY:METHOD=AES-128,URI="key.bin"
                #EXTINF:10.0,
                chunk.m4s
                #EXT-X-ENDLIST
            """.trimIndent(),
            "https://h.test/a.m3u8"
        ) as HlsPlaylist.Parsed.MediaList).media
        assertTrue(fmp4.fmp4)
        assertFalse(HlsPlaylist.downloadable(fmp4))

        val live = (HlsPlaylist.parse(
            "#EXTM3U\n#EXTINF:10.0,\nseg.ts",
            "https://h.test/a.m3u8"
        ) as HlsPlaylist.Parsed.MediaList).media
        assertFalse(HlsPlaylist.downloadable(live))
    }

    @Test
    fun parsesMediaPlaylistAndResolvesSegments() {
        val text = """
            #EXTM3U
            #EXT-X-VERSION:3
            #EXT-X-TARGETDURATION:10
            #EXTINF:10.0,
            seg-1.ts
            #EXTINF:10.0,
            https://cdn2.example.test/seg-2.ts?x=1
            #EXTINF:9.5,
            ../other/seg-3.ts
            #EXT-X-ENDLIST
        """.trimIndent()
        val media = (HlsPlaylist.parse(text, "https://cdn.example.test/hls/show/index.m3u8?token=9")
            as HlsPlaylist.Parsed.MediaList).media
        assertEquals(
            listOf(
                "https://cdn.example.test/hls/show/seg-1.ts",
                "https://cdn2.example.test/seg-2.ts?x=1",
                "https://cdn.example.test/hls/other/seg-3.ts"
            ),
            media.segments
        )
        assertFalse(media.encrypted)
        assertFalse(media.fmp4)
        assertFalse(media.byteRange)
        assertTrue(media.complete)
        assertNull(media.initUrl)
    }

    @Test
    fun readsInitSegmentForFmp4AndVodType() {
        val text = """
            #EXTM3U
            #EXT-X-PLAYLIST-TYPE:VOD
            #EXT-X-MAP:URI="init.mp4"
            #EXTINF:6.0,
            chunk-1.m4s
            #EXTINF:6.0,
            chunk-2.m4s
        """.trimIndent()
        val media = (HlsPlaylist.parse(text, "https://cdn.example.test/v/index.m3u8")
            as HlsPlaylist.Parsed.MediaList).media
        assertEquals("https://cdn.example.test/v/init.mp4", media.initUrl)
        assertEquals(2, media.segments.size)
        assertTrue(media.fmp4)
        assertTrue(media.complete)
    }

    @Test
    fun detectsEncryptionByteRangeAndLiveStream() {
        val encrypted = """
            #EXTM3U
            #EXT-X-KEY:METHOD=AES-128,URI="key.bin"
            #EXTINF:10.0,
            seg.ts
            #EXT-X-ENDLIST
        """.trimIndent()
        val enc = (HlsPlaylist.parse(encrypted, "https://h.test/a.m3u8")
            as HlsPlaylist.Parsed.MediaList).media
        assertTrue(enc.encrypted)
        assertFalse(enc.unsupportedEncryption)
        assertEquals("https://h.test/key.bin", enc.keys.single()?.uri)

        val clear = """
            #EXTM3U
            #EXT-X-KEY:METHOD=NONE
            #EXTINF:10.0,
            seg.ts
            #EXT-X-ENDLIST
        """.trimIndent()
        val plain = (HlsPlaylist.parse(clear, "https://h.test/a.m3u8")
            as HlsPlaylist.Parsed.MediaList).media
        assertFalse(plain.encrypted)

        val range = """
            #EXTM3U
            #EXT-X-BYTERANGE:1000@0
            #EXTINF:10.0,
            all.ts
            #EXT-X-ENDLIST
        """.trimIndent()
        val ranged = (HlsPlaylist.parse(range, "https://h.test/a.m3u8")
            as HlsPlaylist.Parsed.MediaList).media
        assertTrue(ranged.byteRange)

        val live = """
            #EXTM3U
            #EXT-X-TARGETDURATION:10
            #EXTINF:10.0,
            seg.ts
        """.trimIndent()
        val liveMedia = (HlsPlaylist.parse(live, "https://h.test/a.m3u8")
            as HlsPlaylist.Parsed.MediaList).media
        assertFalse(liveMedia.complete)
    }

    @Test
    fun supportsAes128WithExplicitIvAndRejectsSampleAes() {
        val aes = """
            #EXTM3U
            #EXT-X-MEDIA-SEQUENCE:7
            #EXT-X-KEY:METHOD=AES-128,URI="key.bin",IV=0x000102030405060708090A0B0C0D0E0F
            #EXTINF:10.0,
            seg-1.ts
            #EXT-X-ENDLIST
        """.trimIndent()
        val media = (HlsPlaylist.parse(aes, "https://h.test/a.m3u8")
            as HlsPlaylist.Parsed.MediaList).media
        assertTrue(media.encrypted)
        assertFalse(media.unsupportedEncryption)
        assertEquals(7L, media.mediaSequence)
        assertEquals("https://h.test/key.bin", media.keys.single()?.uri)
        assertEquals(0, media.keys.single()?.iv?.get(0)?.toInt())
        assertEquals(15, media.keys.single()?.iv?.get(15)?.toInt())

        val sample = """
            #EXTM3U
            #EXT-X-KEY:METHOD=SAMPLE-AES,URI="key.bin"
            #EXTINF:10.0,
            seg-1.ts
            #EXT-X-ENDLIST
        """.trimIndent()
        val sampleMedia = (HlsPlaylist.parse(sample, "https://h.test/a.m3u8")
            as HlsPlaylist.Parsed.MediaList).media
        assertTrue(sampleMedia.encrypted)
        assertTrue(sampleMedia.unsupportedEncryption)
    }

    @Test
    fun invalidPlaylistIsRejected() {
        assertEquals(HlsPlaylist.Parsed.Invalid, HlsPlaylist.parse("<html>Gesperrt</html>", "https://h.test/a.m3u8"))
        assertEquals(HlsPlaylist.Parsed.Invalid, HlsPlaylist.parse("#EXTM3U\n#EXT-X-ENDLIST", "https://h.test/a.m3u8"))
    }
}
