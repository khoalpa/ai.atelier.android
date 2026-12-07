package com.aiatelier.android

import java.io.DataOutputStream
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater

/** Writes RGBA scanlines without allocating the complete output bitmap. */
internal fun writeUpscalePng(
    output: OutputStream, width: Int, height: Int, render: ((IntArray, Int, Int) -> Unit) -> Unit,
) {
    val stream = DataOutputStream(output)
    fun chunk(type: String, bytes: ByteArray, count: Int = bytes.size) {
        val name = type.encodeToByteArray()
        val crc = CRC32().apply {
            update(name)
            update(bytes, 0, count)
        }
        stream.writeInt(count)
        stream.write(name)
        stream.write(bytes, 0, count)
        stream.writeInt(crc.value.toInt())
    }
    stream.writeLong(0x89504E470D0A1A0AuL.toLong())
    chunk("IHDR", java.nio.ByteBuffer.allocate(13).putInt(width).putInt(height)
        .put(8).put(6).put(0).put(0).put(0).array())
    val compressor = Deflater(3)
    val compressed = ByteArray(64 * 1024)
    val row = ByteArray(1 + width * 4)
    row[0] = 1 // PNG Sub filter.
    var written = 0
    try {
        render { pixels, offset, count ->
            check(count == width && written < height)
            var previous = 0
            for (x in 0 until width) {
                val pixel = pixels[offset + x]
                val index = 1 + x * 4
                row[index] = ((pixel ushr 16) - (previous ushr 16)).toByte()
                row[index + 1] = ((pixel ushr 8) - (previous ushr 8)).toByte()
                row[index + 2] = (pixel - previous).toByte()
                row[index + 3] = ((pixel ushr 24) - (previous ushr 24)).toByte()
                previous = pixel
            }
            compressor.setInput(row)
            while (!compressor.needsInput()) {
                val size = compressor.deflate(compressed)
                if (size > 0) chunk("IDAT", compressed, size)
            }
            written++
        }
        check(written == height)
        compressor.finish()
        while (!compressor.finished()) {
            val size = compressor.deflate(compressed)
            if (size > 0) chunk("IDAT", compressed, size)
        }
    } finally {
        compressor.end()
    }
    chunk("IEND", ByteArray(0))
}
