package com.aiatelier.android

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import android.graphics.Bitmap
import java.io.OutputStream
import java.nio.FloatBuffer
import kotlin.math.roundToInt

/** ESPCN predicts luminance. Interpolation supplies chroma and alpha. */
internal class OfflineUpscaler(private val model: File) {
    fun write(
        width: Int, height: Int, output: OutputStream, read: (Int, Int, Int, Int) -> Bitmap,
        progress: (Int, Int) -> Unit,
    ) = writeUpscalePng(output, width * SCALE, height * SCALE) { row ->
        render(width, height, read, progress, row)
    }

    private fun render(
        width: Int, height: Int, read: (Int, Int, Int, Int) -> Bitmap,
        progress: (Int, Int) -> Unit, row: (IntArray, Int, Int) -> Unit,
    ) {
        val env = OrtEnvironment.getEnvironment()
        val total = ((width + CORE - 1) / CORE) * ((height + CORE - 1) / CORE)
        val stride = width * SCALE
        val band = IntArray(stride * minOf(height, CORE) * SCALE)
        val input = FloatArray(TILE * TILE)
        val pixels = IntArray(TILE * TILE)
        val chroma = IntArray(CORE * SCALE)
        OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(2)
            env.createSession(model.path, options).use { session ->
                val name = session.inputNames.single()
                var completed = 0
                progress(0, total)
                for (top in 0 until height step CORE) {
                    val rows = minOf(CORE, height - top) * SCALE
                    for (left in 0 until width step CORE) {
                        val firstX = maxOf(0, left - HALO)
                        val firstY = maxOf(0, top - HALO)
                        val w = minOf(width, left - HALO + TILE) - firstX
                        val h = minOf(height, top - HALO + TILE) - firstY
                        val tile = read(firstX, firstY, w, h)
                        val color = try {
                            tile.getPixels(pixels, 0, w, 0, 0, w, h)
                            for (y in 0 until TILE) {
                                val sy = (top - HALO + y - firstY).coerceIn(0, h - 1)
                                for (x in 0 until TILE) {
                                    val sx = (left - HALO + x - firstX).coerceIn(0, w - 1)
                                    input[y * TILE + x] = luma(pixels[sy * w + sx]) / 255f
                                }
                            }
                            Bitmap.createScaledBitmap(tile, w * SCALE, h * SCALE, true)
                        } finally {
                            tile.recycle()
                        }
                        try {
                            val columns = minOf(CORE, width - left) * SCALE
                            OnnxTensor.createTensor(env, FloatBuffer.wrap(input), longArrayOf(1, 1, TILE.toLong(), TILE.toLong())).use { tensor ->
                                session.run(mapOf(name to tensor)).use { values ->
                                    val prediction = (values[0] as OnnxTensor).floatBuffer
                                    check(prediction.remaining() == TILE * TILE * SCALE * SCALE)
                                    for (y in 0 until rows) {
                                        color.getPixels(chroma, 0, columns, (left - firstX) * SCALE,
                                            (top - firstY) * SCALE + y, columns, 1)
                                        val offset = (y + HALO * SCALE) * TILE * SCALE + HALO * SCALE
                                        val destination = y * stride + left * SCALE
                                        for (x in 0 until columns) {
                                            band[destination + x] = replaceLuma(chroma[x], prediction.get(offset + x))
                                        }
                                    }
                                }
                            }
                        } finally {
                            color.recycle()
                        }
                        if (left + CORE < width) progress(++completed, total)
                    }
                    for (y in 0 until rows) row(band, y * stride, stride)
                    progress(++completed, total)
                }
            }
        }
    }

    private fun replaceLuma(argb: Int, predicted: Float): Int {
        val delta = predicted.coerceIn(0f, 1f) * 255f - luma(argb)
        val r = (channel(argb, 16) + delta).roundToInt().coerceIn(0, 255)
        val g = (channel(argb, 8) + delta).roundToInt().coerceIn(0, 255)
        val b = (channel(argb, 0) + delta).roundToInt().coerceIn(0, 255)
        return (argb and 0xff000000.toInt()) or (r shl 16) or (g shl 8) or b
    }

    private fun luma(argb: Int) =
        0.299f * channel(argb, 16) + 0.587f * channel(argb, 8) + 0.114f * channel(argb, 0)

    private fun channel(argb: Int, shift: Int) = (argb ushr shift) and 255

    companion object {
        const val SCALE = 3
        private const val TILE = 224
        private const val HALO = 8
        private const val CORE = TILE - 2 * HALO

        fun validate(model: File) {
            val env = OrtEnvironment.getEnvironment()
            OrtSession.SessionOptions().use { options ->
                options.setIntraOpNumThreads(2)
                env.createSession(model.path, options).use { session ->
                    val name = session.inputNames.single()
                    val side = TILE.toLong()
                    OnnxTensor.createTensor(env, FloatBuffer.wrap(FloatArray(TILE * TILE)),
                        longArrayOf(1, 1, side, side)).use { tensor ->
                        session.run(mapOf(name to tensor)).use { result ->
                            check(result.size() == 1)
                            val output = result[0] as OnnxTensor
                            check(output.info.shape.contentEquals(longArrayOf(1, 1, side * SCALE, side * SCALE)))
                            check(output.floatBuffer.remaining() == TILE * TILE * SCALE * SCALE)
                        }
                    }
                }
            }
        }

        fun bandBytes(width: Int, height: Int): Long =
            width.toLong() * SCALE * minOf(height, CORE) * SCALE * Int.SIZE_BYTES
    }
}

internal fun Bitmap.copyTile(x: Int, y: Int, width: Int, height: Int): Bitmap {
    val pixels = IntArray(width * height)
    getPixels(pixels, 0, width, x, y, width, height)
    return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
}

