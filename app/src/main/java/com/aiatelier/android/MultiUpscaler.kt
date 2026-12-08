package com.aiatelier.android

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import java.io.File
import java.io.OutputStream
import java.nio.FloatBuffer
import kotlin.math.roundToInt

/** Runs one inference per tile and streams final-size RGBA bands into the PNG. */
internal object MultiUpscaler {
    private const val HALO = 32

    private fun core(heap: Long) = if (heap >= 384L * 1024 * 1024) 128 else 64

    fun bandBytes(input: UpscaleSize, output: UpscaleSize, heap: Long): Long {
        val rows = (minOf(core(heap), input.height) * output.height.toLong() + input.height - 1) / input.height
        return output.width * rows * Int.SIZE_BYTES
    }

    fun validate(model: File, factor: Int) = session(model) { ort ->
        predict(ort, FloatArray(3 * 16 * 18) { 0.5f }, 16, 18, factor) {
            check(it.get(0).isFinite())
        }
    }

    fun write(
        model: File, input: UpscaleSize, output: UpscaleSize, stream: OutputStream,
        read: (Int, Int, Int, Int) -> Bitmap, progress: (Int, Int) -> Unit,
        factor: Int = if (output.modelFor(input) == LocalModel.ESRGAN_X2) 2 else 4,
    ) {
        val heap = Runtime.getRuntime().maxMemory()
        val core = core(heap)
        val total = ((input.width + core - 1) / core) * ((input.height + core - 1) / core)
        val band = IntArray((bandBytes(input, output, heap) / Int.SIZE_BYTES).toInt())
        var complete = 0
        progress(complete, total)
        session(model) { ort ->
            writeUpscalePng(stream, output.width, output.height) { row ->
                for (top in 0 until input.height step core) {
                    val bottom = minOf(top + core, input.height)
                    val firstRow = boundary(top, input.height, output.height)
                    val endRow = boundary(bottom, input.height, output.height)
                    for (left in 0 until input.width step core) {
                        val right = minOf(left + core, input.width)
                        val x = maxOf(0, left - HALO)
                        val y = maxOf(0, top - HALO)
                        val tile = read(x, y, minOf(input.width, right + HALO) - x,
                            minOf(input.height, bottom + HALO) - y)
                        try {
                            val firstColumn = boundary(left, input.width, output.width)
                            val endColumn = boundary(right, input.width, output.width)
                            val horizontal = Array(endColumn - firstColumn) { column ->
                                axis(firstColumn + column, input.width, output.width, x, tile.width, factor)
                            }
                            val vertical = Array(endRow - firstRow) { line ->
                                axis(firstRow + line, input.height, output.height, y, tile.height, factor)
                            }
                            val tileWidth = tile.width
                            val tileHeight = tile.height
                            val colors = IntArray(tileWidth * tileHeight)
                            tile.getPixels(colors, 0, tileWidth, 0, 0, tileWidth, tileHeight)

                            // The x2 network pixel-unshuffles its input, so pad odd edges by replication.
                            val paddedWidth = tileWidth + tileWidth % 2
                            val paddedHeight = tileHeight + tileHeight % 2
                            val plane = paddedWidth * paddedHeight
                            val rgb = FloatArray(3 * plane)
                            for (ty in 0 until paddedHeight) for (tx in 0 until paddedWidth) {
                                val color = colors[minOf(ty, tileHeight - 1) * tileWidth + minOf(tx, tileWidth - 1)]
                                val index = ty * paddedWidth + tx
                                rgb[index] = channel(color, 16) / 255f
                                rgb[plane + index] = channel(color, 8) / 255f
                                rgb[2 * plane + index] = channel(color, 0) / 255f
                            }
                            predict(ort, rgb, paddedWidth, paddedHeight, factor) { prediction ->
                                val stride = paddedWidth * factor
                                val outputPlane = plane * factor * factor
                                for ((line, sy) in vertical.withIndex()) {
                                    val offset = line * output.width + firstColumn
                                    for ((column, sx) in horizontal.withIndex()) {
                                        val color = sampleColor(colors, tileWidth, sx.source, sy.source)
                                        val pred = sampleLuma(prediction, stride, outputPlane, sx.ai, sy.ai)
                                        band[offset + column] = preserveColor(color, pred)
                                    }
                                }
                            }
                        } finally {
                            tile.recycle()
                        }
                        if (right < input.width) progress(++complete, total)
                    }
                    for (line in 0 until endRow - firstRow) row(band, line * output.width, output.width)
                    progress(++complete, total)
                }
            }
        }
    }

    private fun boundary(edge: Int, input: Int, output: Int) = (edge.toLong() * output / input).toInt()

    private data class Sample(val low: Int, val high: Int, val fraction: Float)
    private data class Axis(val source: Sample, val ai: Sample)

    private fun axis(index: Int, input: Int, output: Int, origin: Int, length: Int, factor: Int): Axis {
        val center = (index + 0.5) * input / output - origin
        return Axis(sample(center - 0.5, length), sample(center * factor - 0.5, length * factor))
    }

    private fun sample(coordinate: Double, length: Int): Sample {
        val position = coordinate.coerceIn(0.0, length - 1.0)
        val low = position.toInt()
        return Sample(low, minOf(low + 1, length - 1), (position - low).toFloat())
    }

    private fun sampleColor(colors: IntArray, width: Int, x: Sample, y: Sample): Int {
        val a = colors[y.low * width + x.low]
        val b = colors[y.low * width + x.high]
        val c = colors[y.high * width + x.low]
        val d = colors[y.high * width + x.high]
        var result = 0
        for (shift in 0..24 step 8) {
            val value = bilinear(channel(a, shift).toFloat(), channel(b, shift).toFloat(),
                channel(c, shift).toFloat(), channel(d, shift).toFloat(), x, y)
            result = result or (value.roundToInt() shl shift)
        }
        return result
    }

    private fun sampleLuma(rgb: FloatBuffer, stride: Int, plane: Int, x: Sample, y: Sample): Float {
        fun at(index: Int) = (0.299f * rgb[index].coerceIn(0f, 1f) +
            0.587f * rgb[plane + index].coerceIn(0f, 1f) + 0.114f * rgb[2 * plane + index].coerceIn(0f, 1f)) * 255f
        return bilinear(at(y.low * stride + x.low), at(y.low * stride + x.high),
            at(y.high * stride + x.low), at(y.high * stride + x.high), x, y)
    }

    private fun bilinear(a: Float, b: Float, c: Float, d: Float, x: Sample, y: Sample): Float {
        val upper = a + (b - a) * x.fraction
        val lower = c + (d - c) * x.fraction
        return upper + (lower - upper) * y.fraction
    }

    private fun preserveColor(color: Int, luma: Float): Int {
        check(luma.isFinite())
        val r = channel(color, 16)
        val g = channel(color, 8)
        val b = channel(color, 0)
        val delta = (luma - (0.299f * r + 0.587f * g + 0.114f * b)).roundToInt()
            .coerceIn(-minOf(r, g, b), 255 - maxOf(r, g, b))
        return (color and 0xff000000.toInt()) or ((r + delta) shl 16) or ((g + delta) shl 8) or (b + delta)
    }

    private fun channel(color: Int, shift: Int) = (color ushr shift) and 255

    private fun session(model: File, run: (OrtSession) -> Unit) {
        OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(2)
            OrtEnvironment.getEnvironment().createSession(model.path, options).use(run)
        }
    }

    private fun predict(
        session: OrtSession, rgb: FloatArray, width: Int, height: Int, factor: Int, consume: (FloatBuffer) -> Unit,
    ) {
        val shape = longArrayOf(1, 3, height.toLong(), width.toLong())
        OnnxTensor.createTensor(OrtEnvironment.getEnvironment(), FloatBuffer.wrap(rgb), shape).use { tensor ->
            session.run(mapOf(session.inputNames.single() to tensor)).use { result ->
                val output = result[0] as OnnxTensor
                check(output.info.shape.contentEquals(longArrayOf(1, 3, shape[2] * factor, shape[3] * factor)))
                consume(output.floatBuffer)
            }
        }
    }
}
