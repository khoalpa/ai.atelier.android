package com.aiatelier.android

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.roundToInt

/** Extracts detail from the model at the original image scale. */
internal object EsrganTexture {
    private const val SCALE = 4
    private const val CORE = 96
    private const val HALO = 20
    const val DETAIL_CONTEXT = HALO + 4

    fun validate(model: File) = withSession(model) { session ->
        predict(session, FloatArray(3 * 16 * 16) { 0.5f }, 16, 16) { check(it.get(0).isFinite()) }
    }

    fun restore(
        model: File, pixels: IntArray, selection: BooleanArray, width: Int, check: () -> Unit,
        edgeStrength: Float? = null, detailStrength: Float? = null,
    ): Boolean {
        val height = pixels.size / width
        val residual = FloatArray(pixels.size)
        withSession(model) { session ->
            for (top in 0 until height step CORE) {
                for (left in 0 until width step CORE) {
                    check()
                    val right = minOf(left + CORE, width)
                    val bottom = minOf(top + CORE, height)
                    if ((top until bottom).none { y -> (left until right).any { x -> selection[y * width + x] } }) continue
                    val x0 = maxOf(0, left - HALO)
                    val y0 = maxOf(0, top - HALO)
                    val tileWidth = minOf(width, right + HALO) - x0
                    val tileHeight = minOf(height, bottom + HALO) - y0
                    val area = tileWidth * tileHeight
                    val input = FloatArray(3 * area)
                    for (y in 0 until tileHeight) {
                        for (x in 0 until tileWidth) {
                            val color = pixels[(y0 + y) * width + x0 + x]
                            val i = y * tileWidth + x
                            input[i] = (color ushr 16 and 255) / 255f
                            input[area + i] = (color ushr 8 and 255) / 255f
                            input[2 * area + i] = (color and 255) / 255f
                        }
                    }
                    predict(session, input, tileWidth, tileHeight) { output ->
                        check()
                        val stride = tileWidth * SCALE
                        val plane = area * SCALE * SCALE
                        for (y in top until bottom) {
                            for (x in left until right) {
                                val i = y * width + x
                                if (!selection[i]) continue
                                val position = ((y - y0) * stride + x - x0) * SCALE
                                // Area downsample the 4× result to avoid inventing a larger output image.
                                var luminance = 0f
                                for (sy in 0 until SCALE) for (sx in 0 until SCALE) {
                                    val j = position + sy * stride + sx
                                    luminance += output[j].coerceIn(0f, 1f) * 77 +
                                        output[j + plane].coerceIn(0f, 1f) * 150 +
                                        output[j + 2 * plane].coerceIn(0f, 1f) * 29
                                }
                                residual[i] = luminance * (255f / (256 * SCALE * SCALE)) - textureLuma(pixels[i])
                            }
                        }
                    }
                }
            }
        }
        return blendEsrganDetail(pixels, selection, residual, width, edgeStrength, detailStrength, check)
    }

    private fun withSession(model: File, run: (OrtSession) -> Unit) {
        OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(2)
            OrtEnvironment.getEnvironment().createSession(model.path, options).use { session ->
                check(session.inputNames == setOf("input") && session.outputNames == setOf("output"))
                run(session)
            }
        }
    }

    private fun predict(session: OrtSession, input: FloatArray, width: Int, height: Int, consume: (FloatBuffer) -> Unit) {
        val env = OrtEnvironment.getEnvironment()
        OnnxTensor.createTensor(env, FloatBuffer.wrap(input), longArrayOf(1, 3, height.toLong(), width.toLong())).use { tensor ->
            session.run(mapOf("input" to tensor)).use { result ->
                val output = result[0] as OnnxTensor
                check(output.info.shape.contentEquals(longArrayOf(1, 3, height.toLong() * SCALE, width.toLong() * SCALE)))
                consume(output.floatBuffer)
            }
        }
    }
}

internal fun blendEsrganDetail(
    pixels: IntArray, selection: BooleanArray, residual: FloatArray, width: Int,
    edgeStrength: Float? = null, detailStrength: Float? = null, check: () -> Unit,
): Boolean {
    val height = pixels.size / width
    val offsets = intArrayOf(-2, 2, -2 * width, 2 * width)
    val featherOffsets = intArrayOf(-4, 4, -4 * width, 4 * width)
    val deltas = ByteArray(pixels.size)
    var changed = false
    for (y in 2 until height - 2) {
        check()
        for (x in 2 until width - 2) {
            val i = y * width + x
            if (!selection[i]) continue
            if (offsets.any { !selection[i + it] }) continue
            val average = (residual[i] * 4 + offsets.sumOf { residual[i + it].toDouble() }) / 8
            val color = pixels[i]
            val r = color ushr 16 and 255
            val g = color ushr 8 and 255
            val b = color and 255
            val edge = offsets.maxOf { abs(textureLuma(color) - textureLuma(pixels[i + it])) }
            val strength = if (edgeStrength == null) {
                (1f - edge / 36f).coerceIn(0f, 1f) * (detailStrength ?: 0.55f)
            } else {
                ((edge - 4f) / 20f).coerceIn(0f, 1f) * edgeStrength
            }
            val detail = residual[i] - average
            if (!detail.isFinite()) continue
            val feather = if (edgeStrength == null && detailStrength == null) 1f else featherOffsets.count { offset ->
                val neighbor = i + offset
                neighbor in selection.indices && (neighbor % width - x).let { abs(it) <= 4 } && selection[neighbor]
            } / featherOffsets.size.toFloat()
            val delta = (detail * strength * feather).roundToInt().coerceIn(-12, 12)
                .coerceIn(-minOf(r, g, b), 255 - maxOf(r, g, b))
            if (delta == 0) continue
            deltas[i] = delta.toByte()
            changed = true
        }
    }
    for (i in pixels.indices) {
        if (i % 8192 == 0) check()
        val delta = deltas[i].toInt()
        if (delta != 0) pixels[i] += delta * 0x010101
    }
    return changed
}

private fun textureLuma(color: Int) =
    ((color ushr 16 and 255) * 77 + (color ushr 8 and 255) * 150 + (color and 255) * 29) / 256f
