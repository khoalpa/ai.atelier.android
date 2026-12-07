package com.aiatelier.android

import org.junit.Assert.assertEquals
import org.junit.Test

class EditsTest {
    @Test fun rotateMovesCropWithTheImage() {
        val source = Edits(left = 0.1f, right = 0.2f, top = 0.3f, bottom = 0.4f)
        val clockwise = source.rotate()
        assertEquals(Crop(40, 20, 30, 140), clockwise.crop(100, 200))
        assertEquals(source, clockwise.rotate().rotate().rotate())
        val flipped = source.mirror()
        assertEquals(270, flipped.rotate().rotation)
        assertEquals(flipped, flipped.rotate().rotate().rotate().rotate())
    }

    @Test fun cropNeverDiscardsTheOnlyPixel() {
        assertEquals(Crop(0, 0, 1, 1), Edits(left = 0.9f).crop(1, 1))
    }

    @Test fun workingAfterUndoReplacesTheRedoBranch() {
        val first = Edits(rotation = 90)
        val alternate = Edits(flip = true)
        val history = History().push(first).undo().push(alternate)
        assertEquals(alternate, history.redo().current)
        assertEquals(Edits(), history.undo().current)
    }
}
