package com.aiatelier.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class UpscalePlanTest {
    private val heap = 512L * 1024 * 1024

    @Test
    fun roundsEachDimensionAndSelectsModelByBothAxes() {
        val input = UpscaleSize(101, 53)
        val sizes = listOf(
            UpscaleSize(101, 53), UpscaleSize(152, 80), UpscaleSize(202, 106), UpscaleSize(253, 133),
            UpscaleSize(303, 159), UpscaleSize(404, 212), UpscaleSize(606, 318), UpscaleSize(808, 424),
        )
        assertEquals(sizes, upscalePresets.map { input.scaled(it.toDouble()) })
        assertEquals(LocalModel.ESRGAN_X2, sizes[2].modelFor(input))
        assertEquals(LocalModel.ESRGAN_X4, UpscaleSize(101, 107).modelFor(input))
        assertFalse(UpscaleSize(100, 111).validFor(input))
        assertFalse(UpscaleSize(809, 424).validFor(input))
    }

    @Test
    fun checksLimitsAgainstSelectedOutput() {
        val input = UpscaleSize(1800, 1350)
        val available = 100L * 1024 * 1024
        assertNull(upscaleLimit(input, input.scaled(2.0), heap, available))
        assertEquals(R.string.offline_storage_limit, upscaleLimit(input, input.scaled(4.0), heap, available))
        assertEquals(R.string.offline_size_limit, upscaleLimit(input, input.scaled(8.0), heap, Long.MAX_VALUE))
        val wide = UpscaleSize(8193, 100)
        assertEquals(R.string.offline_size_limit, upscaleLimit(wide, wide, heap, Long.MAX_VALUE))
        assertEquals(R.string.offline_size_limit, upscaleLimit(input, input.scaled(4.0), 16L * 1024 * 1024, Long.MAX_VALUE))
    }
}
