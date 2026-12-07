package com.aiatelier.android

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.floor
import kotlin.math.roundToInt

internal object LamaInpainting {
    private const val SIDE = 512
    private const val AREA = SIDE * SIDE

    fun validate(model: File) {
        val image = FloatArray(3 * AREA)
        val mask = FloatArray(AREA) { index ->
            if (index / SIDE in 224 until 288 && index % SIDE in 224 until 288) 1f else 0f
        }
        predict(model, image, mask) { values -> check(values.get(AREA / 2).isFinite()) }
    }

    fun fill(model: File, pixels: IntArray, mask: BooleanArray, width: Int, check: () -> Unit) {
        val height = pixels.size / width
        val mapping = LamaCropMapping(width, height, SIDE)
        val imageInput = FloatArray(3 * AREA)
        val maskInput = FloatArray(AREA)
        for (y in 0 until SIDE) {
            check()
            val sourceY = mapping.sourceY(y)
            for (x in 0 until SIDE) {
                val sourceX = mapping.sourceX(x)
                val index = y * SIDE + x
                val source = sourceY * width + sourceX
                val pixel = pixels[source]
                imageInput[index] = (pixel ushr 16 and 255) / 255f
                imageInput[index + AREA] = (pixel ushr 8 and 255) / 255f
                imageInput[index + 2 * AREA] = (pixel and 255) / 255f
                if (mask[source]) maskInput[index] = 1f
            }
        }
        // Preserve thin selections that fall between model pixel centers.
        for (index in mask.indices) {
            if (index % 8192 == 0) check()
            if (mask[index]) {
                val x = mapping.modelX(index % width).roundToInt()
                val y = mapping.modelY(index / width).roundToInt()
                maskInput[y * SIDE + x] = 1f
            }
        }
        check()
        predict(model, imageInput, maskInput) { output ->
            check()
            for (index in pixels.indices) {
                if (index % 8192 == 0) check()
                if (!mask[index]) continue
                val x = mapping.modelX(index % width)
                val y = mapping.modelY(index / width)
                val r = sample(output, 0, x, y)
                val g = sample(output, AREA, x, y)
                val b = sample(output, 2 * AREA, x, y)
                pixels[index] = (pixels[index] and 0xff000000.toInt()) or (r shl 16) or (g shl 8) or b
            }
        }
    }

    private fun sample(output: FloatBuffer, channel: Int, x: Float, y: Float): Int {
        val left = floor(x).toInt()
        val top = floor(y).toInt()
        val right = minOf(left + 1, SIDE - 1)
        val bottom = minOf(top + 1, SIDE - 1)
        val dx = x - left
        val dy = y - top
        val upper = output[channel + top * SIDE + left] * (1 - dx) + output[channel + top * SIDE + right] * dx
        val lower = output[channel + bottom * SIDE + left] * (1 - dx) + output[channel + bottom * SIDE + right] * dx
        return (upper * (1 - dy) + lower * dy).roundToInt().coerceIn(0, 255)
    }

    private fun predict(model: File, image: FloatArray, mask: FloatArray, consume: (FloatBuffer) -> Unit) {
        val environment = OrtEnvironment.getEnvironment()
        val side = SIDE.toLong()
        val imageShape = longArrayOf(1, 3, side, side)
        OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(2)
            environment.createSession(model.path, options).use { session ->
                check(session.inputNames == setOf("image", "mask"))
                OnnxTensor.createTensor(environment, FloatBuffer.wrap(image), imageShape).use { imageTensor ->
                    OnnxTensor.createTensor(environment, FloatBuffer.wrap(mask),
                        longArrayOf(1, 1, side, side)).use { maskTensor ->
                        session.run(mapOf("image" to imageTensor, "mask" to maskTensor)).use { result ->
                            val output = result[0] as OnnxTensor
                            check(result.size() == 1 && output.info.shape.contentEquals(imageShape))
                            consume(output.floatBuffer)
                        }
                    }
                }
            }
        }
    }
}

internal class LamaCropMapping(private val width: Int, private val height: Int, private val side: Int) {
    private val scale = side.toFloat() / maxOf(width, height)
    private val left = (side - width * scale) / 2f
    private val top = (side - height * scale) / 2f

    fun sourceX(x: Int) = floor((x + 0.5f - left) / scale).toInt().coerceIn(0, width - 1)
    fun sourceY(y: Int) = floor((y + 0.5f - top) / scale).toInt().coerceIn(0, height - 1)
    fun modelX(x: Int) = ((x + 0.5f) * scale + left - 0.5f).coerceIn(0f, side - 1f)
    fun modelY(y: Int) = ((y + 0.5f) * scale + top - 0.5f).coerceIn(0f, side - 1f)
}
