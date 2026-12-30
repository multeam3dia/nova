package de.nova.player

import de.nova.player.source.Trailers
import de.nova.player.ui.trailerTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TvTrailerTest {
    @Test fun youtubeTrailerUsesEmbedFrameWithAppReferer() {
        val target = trailerTarget("https://www.youtube.com/watch?v=LHtdKWJdif4")
        assertEquals("https://de.nova.player/", target.url)
        val html = target.html
        assertTrue(html != null && html.contains("<iframe"))
        assertTrue(
            html!!.contains(
                "https://www.youtube-nocookie.com/embed/LHtdKWJdif4?autoplay=1&amp;playsinline=1" +
                    "&amp;rel=0&amp;enablejsapi=1&amp;origin=https%3A%2F%2Fde.nova.player"
            )
        )
        assertTrue(html.contains("referrerpolicy=\"strict-origin-when-cross-origin\""))
        assertTrue(html.contains("<meta name=\"referrer\" content=\"strict-origin-when-cross-origin\">"))
        assertTrue(target.reportPlayback)
        assertTrue(html.contains("youtube.com/iframe_api"))
        assertTrue(html.contains("NovaTrailer") || html.contains("novaFailed"))
    }

    @Test fun appIdIsTheBaseUrlForTheReferer() {
        val target = trailerTarget("https://www.youtube.com/watch?v=LHtdKWJdif4", "com.example.app")
        assertEquals("https://com.example.app/", target.url)
        assertTrue(target.html!!.contains("youtube-nocookie.com/embed/LHtdKWJdif4"))
        assertTrue(target.html!!.contains("origin=https%3A%2F%2Fcom.example.app"))
    }

    @Test fun vimeoAndDailymotionUseEmbedFrame() {
        val vimeo = trailerTarget("https://vimeo.com/12345678")
        assertEquals("https://de.nova.player/", vimeo.url)
        assertTrue(vimeo.html!!.contains("https://player.vimeo.com/video/12345678?autoplay=1"))
        assertTrue(!vimeo.reportPlayback)
        val dailymotion = trailerTarget("https://www.dailymotion.com/video/x8abc12")
        assertEquals("https://de.nova.player/", dailymotion.url)
        assertTrue(
            dailymotion.html!!.contains(
                "https://www.dailymotion.com/embed/video/x8abc12?autoplay=1"
            )
        )
        assertTrue(!dailymotion.reportPlayback)
    }

    @Test fun directVideoPlaysInVideoTag() {
        val target = trailerTarget("https://cdn.example.test/trailer.mp4?token=a&b=1")
        val html = target.html
        assertTrue(html != null && html.contains("<video"))
        assertTrue(html!!.contains("https://cdn.example.test/trailer.mp4?token=a&amp;b=1"))
        assertTrue(html.contains("autoplay"))
        assertTrue(target.reportPlayback)
        assertTrue(html.contains("NovaTrailer.started()"))
        assertTrue(html.contains("NovaTrailer.failed()"))
    }

    @Test fun pageLinkLoadsThePage() {
        val target = trailerTarget("https://example.test/anime/trailer")
        assertEquals("https://example.test/anime/trailer", target.url)
        assertNull(target.html)
        assertTrue(!target.reportPlayback)
    }

    @Test fun embedLinkKeepsDirectVideosAndPagesOut() {
        assertNull(Trailers.embedLink("https://cdn.example.test/trailer.mp4"))
        assertNull(Trailers.embedLink("https://example.test/anime/trailer"))
        assertEquals(
            "https://cdn.example.test/trailer.mp4",
            Trailers.directVideoLink("https://cdn.example.test/trailer.mp4")
        )
        assertNull(Trailers.directVideoLink("https://www.youtube.com/watch?v=LHtdKWJdif4"))
    }
}
