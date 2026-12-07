package com.aiatelier.android

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Test

class CropEditorTest {
    @Test fun movingFrameStopsAtImageEdgeWithoutResizing() {
        val frame = Rect(0.25f, 0.25f, 0.75f, 0.75f)
        assertEquals(Rect(0.5f, 0f, 1f, 0.5f),
            resizeCrop(frame, Offset(1f, -1f), 0, 0, null, 0.01f, 0.01f))
    }

    @Test fun draggingFreeEdgeKeepsOnePixel() {
        val frame = Rect(0f, 0f, 1f, 1f)
        val result = resizeCrop(frame, Offset(-2f, 0f), 1, 0, null, 0.01f, 0.01f)
        assertEquals(0.01f, result.width, 0.00001f)
        assertEquals(1f, result.height, 0.00001f)
    }

    @Test fun lockedCornerKeepsAspectAndOppositeAnchor() {
        val frame = Rect(0.25f, 0.25f, 0.75f, 0.5f)
        val result = resizeCrop(frame, Offset(-1f, -1f), -1, -1, 2f, 0.01f, 0.01f)
        assertEquals(2f, result.width / result.height, 0.00001f)
        assertEquals(frame.bottomRight, result.bottomRight)
        assertEquals(0f, result.left, 0.00001f)
    }
}
