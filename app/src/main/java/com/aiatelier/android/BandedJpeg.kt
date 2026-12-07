package com.aiatelier.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.OutputStream

private const val JPEG_BAND_ROWS = 16
private val acSymbols = listOf(0, 0xf0) + (0..15).flatMap { run -> (1..10).map { (run shl 4) or it } }
private val acCodes = acSymbols.withIndex().associate { (code, symbol) -> symbol to code }

/** Reuses Android's JPEG compression with bounded bitmaps and a shared set of Huffman tables. */
internal fun writeBandedJpeg(image: RegionImage, output: OutputStream, quality: Int) {
    image.withReader { read ->
        writeJpegBands(output, image.width, image.height) { emit ->
            val bandRows = ((1_048_576 / image.width / JPEG_BAND_ROWS).coerceIn(1, 16)) * JPEG_BAND_ROWS
            for (top in 0 until image.height step bandRows) {
                val rows = minOf(bandRows, image.height - top)
                val tile = read(PixelAxis(0, 0, image.width), PixelAxis(top, 0, rows)).bitmap
                try {
                    for (offset in 0 until rows step JPEG_BAND_ROWS) {
                        val stripRows = minOf(JPEG_BAND_ROWS, rows - offset)
                        val bytes = ByteArrayOutputStream()
                        val opaque = Bitmap.createBitmap(image.width, stripRows, Bitmap.Config.ARGB_8888)
                        try {
                            val canvas = Canvas(opaque)
                            canvas.drawColor(Color.WHITE)
                            canvas.drawBitmap(tile, 0f, -offset.toFloat(), null)
                            opaque.setHasAlpha(false)
                            jpegCheck(opaque.compress(Bitmap.CompressFormat.JPEG, quality, bytes))
                        } finally {
                            opaque.recycle()
                        }
                        emit(bytes.toByteArray(), stripRows)
                    }
                } finally {
                    tile.recycle()
                }
            }
        }
    }
}

internal fun writeJpegBands(
    output: OutputStream, width: Int, height: Int, render: ((ByteArray, Int) -> Unit) -> Unit,
) {
    if (width !in 1..65535 || height !in 1..65535) throw ImageLimit()
    val stream = DataOutputStream(output)
    var reference: JpegBand? = null
    var restart = 0
    var written = 0
    render { bytes, rows ->
        jpegCheck(rows == minOf(JPEG_BAND_ROWS, height - written) && rows > 0)
        val band = JpegBand(bytes, width, height)
        val first = reference
        if (first == null) {
            reference = band
            stream.write(band.header)
            stream.writeShort(0xffc4)
            stream.writeShort(2 + 17 * 2 + 12 + acSymbols.size)
            writeTable(stream, 0, 4, (0..11).toList())
            writeTable(stream, 0x10, 8, acSymbols)
            if (height > rows) {
                val interval = band.mcuColumns * (JPEG_BAND_ROWS / band.mcuHeight)
                if (interval !in 1..65535) throw ImageLimit()
                stream.writeShort(0xffdd)
                stream.writeShort(4)
                stream.writeShort(interval)
            }
            stream.write(band.scanHeader)
        } else {
            jpegCheck(first.header.contentEquals(band.header) && first.scanHeader.contentEquals(band.scanHeader))
            stream.writeShort(0xffd0 + restart)
            restart = (restart + 1) % 8
        }
        band.writeScan(stream, rows)
        written += rows
    }
    jpegCheck(written == height)
    stream.writeShort(0xffd9)
}

private fun writeTable(out: DataOutputStream, id: Int, bits: Int, symbols: List<Int>) {
    out.writeByte(id)
    for (length in 1..16) out.writeByte(if (length == bits) symbols.size else 0)
    for (symbol in symbols) out.writeByte(symbol)
}

private fun jpegCheck(valid: Boolean) {
    if (!valid) throw IOException("Unsupported JPEG band encoding")
}

private class JpegBand(private val bytes: ByteArray, width: Int, height: Int) {
    val header: ByteArray
    val scanHeader: ByteArray
    val mcuColumns: Int
    val mcuHeight: Int
    private val scanOffset: Int
    private val sampling = mutableMapOf<Int, Int>()
    private val tables = mutableMapOf<Int, Map<Int, Int>>()
    private val scanComponents = mutableListOf<Pair<Int, Int>>()

    init {
        jpegCheck(bytes.size >= 4 && word(0) == 0xffd8 && word(bytes.size - 2) == 0xffd9)
        val prefix = ByteArrayOutputStream().apply { write(bytes, 0, 2) }
        var position = 2
        while (true) {
            jpegCheck(position + 4 <= bytes.size && byte(position) == 0xff)
            val marker = byte(position + 1)
            val length = word(position + 2)
            val end = position + 2 + length
            jpegCheck(length >= 2 && end <= bytes.size - 2)
            when (marker) {
                0xc0 -> {
                    jpegCheck(length == 17 && byte(position + 4) == 8 &&
                        byte(position + 9) == 3 && word(position + 7) == width)
                    for (component in 0 until 3) {
                        val offset = position + 10 + component * 3
                        sampling[byte(offset)] = byte(offset + 1)
                    }
                    val frame = bytes.copyOfRange(position, end)
                    frame[5] = (height ushr 8).toByte()
                    frame[6] = height.toByte()
                    prefix.write(frame)
                }
                0xc4 -> readTables(position + 4, end)
                0xdb, 0xfe, in 0xe0..0xef -> prefix.write(bytes, position, end - position)
                0xda -> {
                    jpegCheck(length == 12 && byte(position + 4) == 3 &&
                        byte(end - 3) == 0 && byte(end - 2) == 63 && byte(end - 1) == 0)
                    scanHeader = bytes.copyOfRange(position, end)
                    for (component in 0 until 3) {
                        val offset = 5 + component * 2
                        val factors = sampling[byte(position + offset)] ?: throw IOException("Missing JPEG component")
                        scanComponents.add(((factors ushr 4) * (factors and 15)) to byte(position + offset + 1))
                        scanHeader[offset + 1] = 0
                    }
                    scanOffset = end
                    break
                }
                else -> throw IOException("Unexpected JPEG band marker")
            }
            position = end
        }
        header = prefix.toByteArray()
        jpegCheck(sampling.size == 3 && sampling.values.all { (it ushr 4) in 1..4 && (it and 15) in 1..2 })
        val mcuWidth = sampling.values.maxOf { it ushr 4 } * 8
        mcuHeight = sampling.values.maxOf { it and 15 } * 8
        mcuColumns = (width + mcuWidth - 1) / mcuWidth
    }

    private fun readTables(start: Int, end: Int) {
        var position = start
        while (position < end) {
            jpegCheck(position + 17 <= end)
            val id = byte(position++)
            val counts = position
            position += 16
            var code = 0
            val symbols = mutableMapOf<Int, Int>()
            for (length in 1..16) {
                val count = byte(counts + length - 1)
                jpegCheck(position + count <= end && code + count <= (1 shl length))
                repeat(count) { symbols[(1 shl length) or code++] = byte(position++) }
                code = code shl 1
            }
            tables[id] = symbols
        }
    }

    private fun byte(index: Int) = bytes[index].toInt() and 255
    private fun word(index: Int) = (byte(index) shl 8) or byte(index + 1)

    fun writeScan(output: OutputStream, rows: Int) {
        var position = scanOffset
        var input = 0
        var remaining = 0
        var packed = 0
        var used = 0
        fun readBit(): Int {
            if (remaining == 0) {
                jpegCheck(position < bytes.size - 2)
                input = byte(position++)
                if (input == 255) jpegCheck(position < bytes.size - 2 && byte(position++) == 0)
                remaining = 8
            }
            return (input ushr --remaining) and 1
        }
        fun symbol(table: Map<Int, Int>): Int {
            var code = 1
            repeat(16) {
                code = (code shl 1) or readBit()
                table[code]?.let { return it }
            }
            throw IOException("Invalid JPEG Huffman code")
        }
        fun writeBits(value: Int, count: Int) {
            packed = (packed shl count) or value
            used += count
            while (used >= 8) {
                used -= 8
                val next = (packed ushr used) and 255
                output.write(next)
                if (next == 255) output.write(0)
            }
        }
        fun copyBits(count: Int) {
            var value = 0
            repeat(count) { value = (value shl 1) or readBit() }
            writeBits(value, count)
        }
        val components = scanComponents.map { (blocks, id) ->
            Triple(blocks, tables[id ushr 4] ?: throw IOException("Missing JPEG DC table"),
                tables[0x10 or (id and 15)] ?: throw IOException("Missing JPEG AC table"))
        }
        repeat(mcuColumns * ((rows + mcuHeight - 1) / mcuHeight)) {
            for ((blocks, dc, ac) in components) {
                repeat(blocks) {
                    val length = symbol(dc)
                    jpegCheck(length in 0..11)
                    writeBits(length, 4)
                    copyBits(length)
                    var coefficient = 1
                    while (coefficient < 64) {
                        val value = symbol(ac)
                        writeBits(acCodes[value] ?: throw IOException("Invalid JPEG AC symbol"), 8)
                        if (value == 0) break
                        copyBits(value and 15)
                        coefficient += (value ushr 4) + 1
                    }
                    jpegCheck(coefficient <= 64)
                }
            }
        }
        jpegCheck(position == bytes.size - 2)
        if (used > 0) writeBits((1 shl (8 - used)) - 1, 8 - used)
    }
}
