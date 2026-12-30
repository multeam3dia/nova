package de.nova.player

import de.nova.player.source.Trailers
import de.nova.player.ui.trailerTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TvTrailerTest {
    @Test fun youtubeTrailerUsesEmbedPlayer() {
        val target = trailerTarget("https://www.youtube.com/watch?v=LHtdKWJdif4")
        assertEquals(
            "https://www.youtube-nocookie.com/embed/LHtdKWJdif4?autoplay=1&playsinline=1&rel=0",
            target.url
        )
        assertNull(target.html)
    }

    @Test fun vimeoAndDailymotionUseEmbedPlayer() {
        assertEquals(
            "https://player.vimeo.com/video/12345678?autoplay=1",
            trailerTarget("https://vimeo.com/12345678").url
        )
        assertEquals(
            "https://www.dailymotion.com/embed/video/x8abc12?autoplay=1",
            trailerTarget("https://www.dailymotion.com/video/x8abc12").url
        )
    }

    @Test fun directVideoPlaysInVideoTag() {
        val target = trailerTarget("https://cdn.example.test/trailer.mp4?token=a&b=1")
        val html = target.html
        assertTrue(html != null && html.contains("<video"))
        assertTrue(html!!.contains("https://cdn.example.test/trailer.mp4?token=a&amp;b=1"))
        assertTrue(html.contains("autoplay"))
    }

    @Test fun pageLinkLoadsThePage() {
        val target = trailerTarget("https://example.test/anime/trailer")
        assertEquals("https://example.test/anime/trailer", target.url)
        assertNull(target.html)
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
