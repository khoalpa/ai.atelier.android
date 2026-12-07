package com.aiatelier.android

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class UpscalePngTest {
    @Test fun streamsMultipleChunksWithExactDimensionsAndAlpha() {
        val width = 257
        val height = 129
        val random = Random(15)
        val pixels = IntArray(width * height) { random.nextInt() }
        val output = ByteArrayOutputStream()
        writeUpscalePng(output, width, height) { row ->
            repeat(height) { y -> row(pixels, y * width, width) }
        }

        val image = ImageIO.read(ByteArrayInputStream(output.toByteArray()))
        assertEquals(width, image.width)
        assertEquals(height, image.height)
        assertArrayEquals(pixels, image.getRGB(0, 0, width, height, null, 0, width))
    }
}
