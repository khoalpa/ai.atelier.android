package com.aiatelier.android

import org.junit.Assert.assertEquals
import org.junit.Test

class PixelViewportTest {
    @Test fun sameAnchorMapsToSameAreaAcrossThreeTimesUpscale() {
        val original = pixelAxis(800, 200, 0.75f)
        val enhanced = pixelAxis(2400, 200, 0.75f)
        assertEquals(200, original.length)
        assertEquals(200, enhanced.length)
        assertEquals(original.center(800), enhanced.center(2400), 0.001f)
    }

    @Test fun doubleZoomKeepsTheAnchorAndCentersSmallImages() {
        val crop = pixelAxis(800, 200, 0.75f, zoom = 2)
        assertEquals(PixelAxis(550, 0, 100), crop)
        assertEquals(0.75f, crop.center(800), 0.001f)
        assertEquals(PixelAxis(0, 10, 40), pixelAxis(40, 100, 0.9f, zoom = 2))
    }

    @Test fun edgesClampAndSmallImagesAreCenteredWithoutUpscaling() {
        assertEquals(PixelAxis(780, 0, 20), pixelAxis(800, 20, 1f))
        assertEquals(PixelAxis(0, 30, 40), pixelAxis(40, 100, 0.9f))
    }
}
