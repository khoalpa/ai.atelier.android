package com.aiatelier.android

import org.junit.Assert.assertEquals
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
            val expansion = Expansion(edge, 600)
            assertEquals(geometry, Triple(expansion.output(3000, 4000), expansion.left(), expansion.top()))
        }
    }
}

