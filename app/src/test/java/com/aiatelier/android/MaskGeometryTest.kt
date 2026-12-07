package com.aiatelier.android

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Test

class MaskGeometryTest {
    @Test
    fun cropRotationAndMirrorKeepSelectionAttachedToSource() {
        val point = MaskPoint(80f, 100f)
        val crop = Edits(left = 0.1f, top = 0.25f)
        val original = MaskGeometry(400, 200, crop)
        assertEquals(Offset(40f, 50f), original.toEdited(point))

        val rotated = MaskGeometry(400, 200, crop.rotate())
        assertEquals(Offset(100f, 40f), rotated.toEdited(point))

        val mirrored = MaskGeometry(400, 200, crop.rotate().mirror())
        assertEquals(Offset(50f, 40f), mirrored.toEdited(point))
        assertEquals(point, mirrored.toSource(mirrored.toEdited(point)))
    }

    @Test
    fun straightenPreservesSourceCoordinatesInBothFrameModes() {
        val initial = Edits(left = 0.1f, top = 0.2f, straighten = 12.5f)
        val point = MaskPoint(180f, 130f)
        val trimmed = MaskGeometry(400, 300, initial)
        val expanded = MaskGeometry(400, 300, initial.copy(keepCorners = true))
        assertEquals(276, trimmed.width)
        assertEquals(184, trimmed.height)
        assertEquals(404, expanded.width)
        assertEquals(313, expanded.height)
        listOf(trimmed, expanded, MaskGeometry(400, 300, initial.rotate(false).flipVertical())).forEach { geometry ->
            val restored = geometry.toSource(geometry.toEdited(point))
            assertEquals(point.x, restored.x, 0.001f)
            assertEquals(point.y, restored.y, 0.001f)
        }
    }

    @Test
    fun fitMapsThroughLetterboxAndScaledPreview() {
        val geometry = MaskGeometry(4000, 2000, Edits())
        val window = fitMaskWindow(IntSize(800, 800), IntSize(400, 200), geometry)
        assertEquals(Offset(0f, 200f), window.origin)
        assertEquals(Offset(2000f, 1000f), window.toImage(Offset(400f, 400f)))
    }
}
