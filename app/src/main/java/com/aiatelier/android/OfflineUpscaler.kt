package com.aiatelier.android

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import java.nio.FloatBuffer
import kotlin.math.roundToInt

/** ESPCN predicts luminance. Interpolation supplies chroma and alpha. */
internal class OfflineUpscaler(private val context: Context) {
    fun upscale(source: Bitmap, progress: (Int, Int) -> Unit): Bitmap {
        val output = Bitmap.createScaledBitmap(source, source.width * SCALE, source.height * SCALE, true)
        val result = if (output.isMutable) output else {
            val mutable = checkNotNull(output.copy(Bitmap.Config.ARGB_8888, true))
            output.recycle()
            mutable
        }
        try {
            val env = OrtEnvironment.getEnvironment()
            val model = context.assets.open("espcn-x3.onnx").use { it.readBytes() }
            val tilesX = (source.width + CORE - 1) / CORE
            val tilesY = (source.height + CORE - 1) / CORE
            val total = tilesX * tilesY
            val input = FloatArray(TILE * TILE)
            val inputRow = IntArray(TILE)
            val outputRow = IntArray(CORE * SCALE)
            OrtSession.SessionOptions().use { options ->
                options.setIntraOpNumThreads(2)
                env.createSession(model, options).use { session ->
                    val name = session.inputNames.single()
                    var completed = 0
                    progress(0, total)
                    for (top in 0 until source.height step CORE) {
                        for (left in 0 until source.width step CORE) {
                            fillTile(source, left, top, input, inputRow)
                            OnnxTensor.createTensor(env, FloatBuffer.wrap(input), longArrayOf(1, 1, TILE.toLong(), TILE.toLong())).use { tensor ->
                                session.run(mapOf(name to tensor)).use { values ->
                                    val prediction = (values[0] as OnnxTensor).floatBuffer
                                    check(prediction.remaining() == TILE * TILE * SCALE * SCALE)
                                    val width = minOf(CORE, source.width - left) * SCALE
                                    val height = minOf(CORE, source.height - top) * SCALE
                                    for (row in 0 until height) {
                                        val x = left * SCALE
                                        val y = top * SCALE + row
                                        result.getPixels(outputRow, 0, width, x, y, width, 1)
                                        val offset = (row + HALO * SCALE) * TILE * SCALE + HALO * SCALE
                                        for (column in 0 until width) {
                                            outputRow[column] = replaceLuma(outputRow[column], prediction.get(offset + column))
                                        }
                                        result.setPixels(outputRow, 0, width, x, y, width, 1)
                                    }
                                }
                            }
                            progress(++completed, total)
                        }
                    }
                }
            }
            return result
        } catch (error: Throwable) {
            result.recycle()
            throw error
        }
    }

    private fun fillTile(source: Bitmap, left: Int, top: Int, data: FloatArray, row: IntArray) {
        val first = (left - HALO).coerceAtLeast(0)
        val count = minOf(left - HALO + TILE, source.width) - first
        for (y in 0 until TILE) {
            val sourceY = (top + y - HALO).coerceIn(0, source.height - 1)
            source.getPixels(row, 0, count, first, sourceY, count, 1)
            for (x in 0 until TILE) {
                val index = (left + x - HALO - first).coerceIn(0, count - 1)
                data[y * TILE + x] = luma(row[index]) / 255f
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
    }
}
