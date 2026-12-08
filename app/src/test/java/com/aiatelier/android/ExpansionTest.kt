package com.aiatelier.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExpansionTest {
    @Test
    fun originalPixelsAreOffsetOnlyForLeadingEdges() {
        val expected = mapOf(
            ExpandEdge.LEFT to Triple(UpscaleSize(3600, 4000), 600, 0),
            ExpandEdge.RIGHT to Triple(UpscaleSize(3600, 4000), 0, 0),
            ExpandEdge.TOP to Triple(UpscaleSize(3000, 4600), 0, 600),
            ExpandEdge.BOTTOM to Triple(UpscaleSize(3000, 4600), 0, 0),
        )
        for ((edge, geometry) in expected) {
            val expansion = Expansion().with(edge, 600)
            assertEquals(geometry, Triple(expansion.output(UpscaleSize(3000, 4000)), expansion.left, expansion.top))
        }
    }

    @Test
    fun portraitPresetsPreserveAllPixelsAndDistributeOddPadding() {
        val input = UpscaleSize(1365, 2048)
        val square = ratioExpansion(input, 1, 1, null)
        assertEquals(Expansion(left = 341, right = 342), square)
        assertEquals(UpscaleSize(2048, 2048), square.output(input))
        assertEquals(Expansion(left = 683), ratioExpansion(input, 1, 1, ExpandEdge.LEFT))
        assertEquals(square, ratioExpansion(input, 1, 1, ExpandEdge.TOP))
        assertEquals(UpscaleSize(3641, 2048), ratioExpansion(input, 16, 9, null).output(input))
    }

    @Test
    fun editingAnotherEdgePreservesTheExistingPadding() {
        val input = UpscaleSize(4000, 6000)
        val expansion = Expansion(left = 400, bottom = 500).with(ExpandEdge.TOP, 300)
        assertEquals(Expansion(left = 400, top = 300, bottom = 500), expansion)
        assertEquals(UpscaleSize(4400, 6800), expansion.output(input))
        assertTrue(expansion.fits(input))
        assertFalse(Expansion(left = 4000, right = 4000, top = 3000).fits(input))
    }
}
