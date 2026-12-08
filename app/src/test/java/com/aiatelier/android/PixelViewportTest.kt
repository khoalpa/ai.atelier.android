package com.aiatelier.android

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.IntSize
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
        val crop = pixelAxis(800, 200, 0.75f, zoom = 2f)
        assertEquals(PixelAxis(550, 0, 100), crop)
        assertEquals(0.75f, crop.center(800), 0.001f)
        assertEquals(PixelAxis(0, 10, 40), pixelAxis(40, 100, 0.9f, zoom = 2f))
    }

    @Test fun edgesClampAndSmallImagesAreCenteredWithoutUpscaling() {
        assertEquals(PixelAxis(780, 0, 20), pixelAxis(800, 20, 1f))
        assertEquals(PixelAxis(0, 30, 40), pixelAxis(40, 100, 0.9f))
    }

    @Test fun pinchTracksTheSamePixelAtTheMovingCentroid() {
        val anchor = zoomAnchorOnAxis(800, 200, 0.5f, 0.5f, 1.25f, 150f, 160f)
        val visible = pixelAxis(800, 200, anchor, 1.25f)
        val sourceAtFocus = visible.source + (160 - visible.destination) / 1.25f
        assertEquals(500f, sourceAtFocus, 1f)
    }

    @Test fun pinchAndPanClampAtTheImageEdge() {
        val anchor = zoomAnchorOnAxis(800, 200, 0.125f, 1f, 1f, 100f, 500f)
        assertEquals(0.125f, anchor, 0.001f)
        val visible = pixelAxis(800, 200, anchor)
        assertEquals(0, visible.source)
        assertEquals(0, visible.destination)
    }

    @Test fun fittingASmallImageRespectsTheMaximumZoom() {
        assertEquals(4f, cappedPhotoFit(Size(24f, 16f), Size(800f, 600f), IntSize(24, 16)), 0.001f)
    }
}
