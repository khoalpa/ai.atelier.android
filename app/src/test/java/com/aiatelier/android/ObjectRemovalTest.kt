package com.aiatelier.android

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ObjectRemovalTest {
    @Test
    fun textureStrengthScalesModelDetailOnlyInsideSelection() {
        val width = 20
        val mask = BooleanArray(width * width) { it % width in 3..16 && it / width in 3..16 }
        val original = IntArray(mask.size) { 0xff404040.toInt() }
        val residual = FloatArray(mask.size)
        val center = 10 * width + 10
        residual[center] = 16f
        val light = original.copyOf()
        val strong = original.copyOf()
        assertTrue(blendEsrganDetail(light, mask, residual, width, detailStrength = 0.35f) {})
        assertTrue(blendEsrganDetail(strong, mask, residual, width, detailStrength = 1f) {})
        assertTrue((strong[center] and 255) > (light[center] and 255))
        for (i in mask.indices) if (!mask[i]) assertEquals(original[i], strong[i])
    }

    @Test
    fun sampleRepairSoftensOnlyInsideTheMask() {
        val width = 16
        val mask = BooleanArray(width * width) { it % width in 3..13 && it / width in 3..13 }
        val original = IntArray(mask.size) { 0xff505050.toInt() }
        val pixels = IntArray(mask.size) { if (mask[it]) 0xffa0a0a0.toInt() else original[it] }
        featherTexturePatch(pixels, original, mask, width) {}
        assertEquals(0xff606060.toInt(), pixels[width * 8 + 3])
        assertEquals(0xffa0a0a0.toInt(), pixels[width * 8 + 8])
        for (i in mask.indices) if (!mask[i]) assertEquals(original[i], pixels[i])
    }

    @Test
    fun highQualityReadsMoreContextWhenItFitsTheMemoryLimit() {
        val selection = CropBounds(0, 100, 160, 380)
        val regular = adaptiveLamaCrop(selection, 1200, 900)
        val wide = adaptiveLamaCrop(selection, 1200, 900, wide = true)
        assertEquals(0, wide.left)
        assertTrue(wide.right > regular.right)
        assertTrue(wide.bottom > regular.bottom)
        val large = CropBounds(100, 100, 1200, 1300)
        assertEquals(adaptiveLamaCrop(large, 1800, 1900),
            adaptiveLamaCrop(large, 1800, 1900, wide = true))
    }


    @Test
    fun oldRemovalMethodsAndRetryRoutingRemainRecognizable() {
        assertEquals(RemovalMethod.PATCHES, RemovalMethod.fromStored("PATCHES"))
        assertEquals(RemovalMethod.COLOR_FILL, RemovalMethod.fromStored("COLOR_FILL"))
        val oldTask = UpscaleActivity(1L, "draft", null, false, removal = true)
        assertTrue(oldTask.legacyRemoval)
        assertTrue(!oldTask.copy(highQuality = true).legacyRemoval)
    }
    @Test
    fun periodicBackgroundContinuesPhaseAndPreservesWhiteRegion() {
        val width = 80
        val height = 56
        fun gray(value: Int) = 0xff000000.toInt() or (value shl 16) or (value shl 8) or value
        fun phase(x: Int, y: Int) = (x / 4 + y / 4) % 2
        val mask = BooleanArray(width * height) { it % width in 38..63 && it / width in 12..39 }
        val pixels = IntArray(mask.size) { i ->
            val x = i % width
            val y = i / width
            when {
                x >= 32 && y < 23 -> gray(239)
                mask[i] -> gray(126)
                else -> gray(if (phase(x, y) == 0) 110 else 142)
            }
        }
        val original = pixels.copyOf()
        val pattern = analyzeBackgroundPattern(pixels, mask, width, DonorBounds(0, 0, 32, 48)) {}
        assertTrue(continueBackgroundPattern(pixels, mask, width, pattern) {})
        assertTrue((pixels[32 * width + 48] and 255) < 126)
        assertTrue((pixels[32 * width + 52] and 255) > 126)
        for (i in pixels.indices) {
            if (!mask[i] || i / width < 23) assertEquals(original[i], pixels[i])
        }
    }

    @Test
    fun periodicBackgroundSkipsFlatSample() {
        val pixels = IntArray(40 * 32) { 0xff818181.toInt() }
        val mask = BooleanArray(pixels.size) { it % 40 >= 24 }
        val original = pixels.copyOf()
        val exception = runCatching {
            analyzeBackgroundPattern(pixels, mask, 40, DonorBounds(0, 0, 24, 32)) {}
        }.exceptionOrNull() as InvalidPattern
        assertEquals(PatternIssue.NO_REPEAT, exception.issue)
        assertArrayEquals(original, pixels)
    }

    @Test
    fun patternCheckIdentifiesOverlapAndSmallSamples() {
        val pixels = IntArray(32 * 32) { 0xff818181.toInt() }
        val mask = BooleanArray(pixels.size) { it == 12 * 32 + 12 }
        fun issue(donor: DonorBounds): PatternIssue {
            val exception = runCatching { analyzeBackgroundPattern(pixels, mask, 32, donor) {} }
                .exceptionOrNull() as InvalidPattern
            return exception.issue
        }
        assertEquals(PatternIssue.OVERLAP, issue(DonorBounds(0, 0, 24, 24)))
        assertEquals(PatternIssue.TOO_SMALL, issue(DonorBounds(0, 0, 8, 24)))
    }
    @Test
    fun esrganBlendKeepsPixelsOutsideMaskAndRejectsUniformToneShift() {
        val width = 12
        val mask = BooleanArray(width * width) { it % width in 2..9 && it / width in 2..9 }
        val source = IntArray(mask.size) { 0xff808080.toInt() }
        val pixels = source.copyOf()
        val residual = FloatArray(mask.size) { if (mask[it]) 20f else 0f }
        assertTrue(!blendEsrganDetail(pixels, mask, residual, width) {})
        assertArrayEquals(source, pixels)
        residual[6 * width + 6] += 22
        assertTrue(blendEsrganDetail(pixels, mask, residual, width) {})
        for (i in pixels.indices) {
            if (!mask[i]) assertEquals(source[i], pixels[i])
            assertEquals(255, pixels[i] ushr 24)
        }
    }
    @Test
    fun texturePassAddsFineDetailOnlyWithinMask() {
        val width = 80
        val height = 56
        fun gray(value: Int) = 0xff000000.toInt() or (value shl 16) or (value shl 8) or value
        val mask = BooleanArray(width * height) { it % width in 42..64 && it / width in 16..39 }
        val pixels = IntArray(mask.size) { i ->
            if (mask[i]) gray(124) else gray(if ((i % width / 2) % 2 == 0) 116 else 132)
        }
        val before = pixels.copyOf()
        assertTrue(restoreLamaTexture(pixels, mask, width, DonorBounds(0, 0, 32, height)) {})
        for (i in pixels.indices) {
            if (!mask[i]) assertEquals(before[i], pixels[i])
            else assertTrue((pixels[i] and 255) in 112..136)
        }
    }

    @Test
    fun texturePassLeavesMismatchedFlatBackgroundAlone() {
        val width = 80
        val mask = BooleanArray(width * 56) { it % width in 42..63 && it / width in 16..39 }
        val pixels = IntArray(mask.size) { i ->
            if (i % width < 32) if (i % 2 == 0) 0xff303030.toInt() else 0xff606060.toInt()
            else 0xffeeeeee.toInt()
        }
        val before = pixels.copyOf()
        assertTrue(!restoreLamaTexture(pixels, mask, width, DonorBounds(0, 0, 32, 56)) {})
        assertArrayEquals(before, pixels)
    }
    @Test
    fun adaptiveLamaCropTightensSmallSelectionsAndKeepsMoreContextForLargeOnes() {
        assertEquals(CropBounds(268, 168, 392, 292),
            adaptiveLamaCrop(CropBounds(300, 200, 360, 260), 1800, 1350))
        assertEquals(CropBounds(288, 188, 960, 712),
            adaptiveLamaCrop(CropBounds(400, 300, 848, 600), 1800, 1350))
    }

    @Test
    fun adaptiveLamaCropShiftsContextAwayFromImageEdges() {
        assertEquals(CropBounds(0, 0, 114, 104),
            adaptiveLamaCrop(CropBounds(0, 0, 50, 40), 1800, 1350))
        assertEquals(CropBounds(1706, 1266, 1800, 1350),
            adaptiveLamaCrop(CropBounds(1770, 1330, 1800, 1350), 1800, 1350))
    }
    @Test
    fun lamaCropMappingKeepsAspectAndCentersPadding() {
        val mapping = LamaCropMapping(1024, 512, 512)
        assertEquals(0f, mapping.modelX(0), 0f)
        assertEquals(127.75f, mapping.modelY(0), 0f)
        assertEquals(383.25f, mapping.modelY(511), 0f)
        assertEquals(0, mapping.sourceY(0))
        assertEquals(511, mapping.sourceY(511))
        assertEquals(513, mapping.sourceX(256))
    }
}
