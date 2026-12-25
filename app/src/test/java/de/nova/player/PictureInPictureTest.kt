package de.nova.player

import de.nova.player.player.PictureInPicture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PictureInPictureTest {

    @Test
    fun phoneWithFeatureAndAndroid8CanUsePip() {
        assertTrue(PictureInPicture.supported(sdk = 26, hasFeature = true, isTv = false))
        assertTrue(PictureInPicture.supported(sdk = 34, hasFeature = true, isTv = false))
    }

    @Test
    fun oldAndroidCannotUsePip() {
        assertFalse(PictureInPicture.supported(sdk = 25, hasFeature = true, isTv = false))
        assertFalse(PictureInPicture.supported(sdk = 22, hasFeature = true, isTv = false))
    }

    @Test
    fun tvNeverUsesPip() {
        assertFalse(PictureInPicture.supported(sdk = 34, hasFeature = true, isTv = true))
        assertFalse(PictureInPicture.supported(sdk = 28, hasFeature = false, isTv = true))
    }

    @Test
    fun deviceWithoutFeatureCannotUsePip() {
        assertFalse(PictureInPicture.supported(sdk = 34, hasFeature = false, isTv = false))
    }

    @Test
    fun autoEnterStartsOnAndroid12() {
        assertFalse(PictureInPicture.autoEnters(26))
        assertFalse(PictureInPicture.autoEnters(30))
        assertTrue(PictureInPicture.autoEnters(31))
        assertTrue(PictureInPicture.autoEnters(34))
    }

    @Test
    fun aspectRatioUsesTheVideoSize() {
        assertEquals(16f / 9f, PictureInPicture.aspectRatio(1920, 1080), 0.001f)
        assertEquals(4f / 3f, PictureInPicture.aspectRatio(640, 480), 0.001f)
        assertEquals(9f / 16f, PictureInPicture.aspectRatio(1080, 1920), 0.001f)
    }

    @Test
    fun aspectRatioStaysInTheRangeAndroidAccepts() {
        assertEquals(PictureInPicture.MAX_ASPECT_RATIO, PictureInPicture.aspectRatio(4000, 500), 0.001f)
        assertEquals(PictureInPicture.MIN_ASPECT_RATIO, PictureInPicture.aspectRatio(100, 1000), 0.001f)
    }

    @Test
    fun aspectRatioFallsBackWithoutVideoSize() {
        assertEquals(PictureInPicture.DEFAULT_ASPECT_RATIO, PictureInPicture.aspectRatio(0, 0), 0.001f)
        assertEquals(PictureInPicture.DEFAULT_ASPECT_RATIO, PictureInPicture.aspectRatio(1920, 0), 0.001f)
        assertEquals(PictureInPicture.DEFAULT_ASPECT_RATIO, PictureInPicture.aspectRatio(-1, 1080), 0.001f)
    }

    @Test
    fun aspectRatioForAndroidStaysInRange() {
        val denominator = 100_000
        val min = 1f / 2.39f
        for ((width, height) in listOf(100 to 1000, 1080 to 1920, 1920 to 1080, 4000 to 500)) {
            val ratio = PictureInPicture.aspectRatio(width, height)
            val value =
                PictureInPicture.aspectNumerator(ratio, denominator).toFloat() / denominator
            assertTrue("$width x $height: $value", value in min..2.39f)
        }
    }
}
