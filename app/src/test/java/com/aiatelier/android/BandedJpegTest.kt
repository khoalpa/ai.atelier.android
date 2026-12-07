package com.aiatelier.android

import org.junit.Assert.assertEquals
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import javax.imageio.ImageTypeSpecifier
import javax.imageio.ImageWriteParam
import javax.imageio.IIOImage
import javax.imageio.plugins.jpeg.JPEGImageWriteParam

class BandedJpegTest {
    @Test fun joinsOptimizedBandsWithOddDimensionsAndPreservesPixels() {
        val width = 71
        val height = 149
        val encoded = ByteArrayOutputStream()
        val expected = mutableListOf<BufferedImage>()
        writeJpegBands(encoded, width, height) { emit ->
            for (top in 0 until height step 16) {
                val rows = minOf(16, height - top)
                val image = BufferedImage(width, rows, BufferedImage.TYPE_INT_RGB)
                for (y in 0 until rows) for (x in 0 until width) {
                    val green = (x * (top / 16 + 1)) and 255
                    image.setRGB(x, y, ((top + 20) shl 16) or (green shl 8) or (y * 8))
                }
                val jpeg = ByteArrayOutputStream()
                val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
                try {
                    ImageIO.createImageOutputStream(jpeg).use { output ->
                        writer.output = output
                        val options = (writer.defaultWriteParam as JPEGImageWriteParam).apply {
                            compressionMode = ImageWriteParam.MODE_EXPLICIT
                            compressionQuality = 0.9f
                            optimizeHuffmanTables = true
                        }
                        val type = ImageTypeSpecifier.createFromRenderedImage(image)
                        writer.write(null, IIOImage(image, null, writer.getDefaultImageMetadata(type, options)), options)
                    }
                } finally {
                    writer.dispose()
                }
                val bytes = jpeg.toByteArray()
                expected += ImageIO.read(bytes.inputStream())
                emit(bytes, rows)
            }
        }

        val decoded = ImageIO.read(encoded.toByteArray().inputStream())
        assertEquals(width, decoded.width)
        assertEquals(height, decoded.height)
        // Chroma upsampling across MCU rows can change pixels adjacent to the seam.
        for (y in 2 until height - 2) {
            if (y % 16 !in 2..13) continue
            for (x in 0 until width) assertEquals(expected[y / 16].getRGB(x, y % 16), decoded.getRGB(x, y))
        }
    }
}
