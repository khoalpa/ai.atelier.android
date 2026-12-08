package com.aiatelier.android

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.io.File
import java.nio.FloatBuffer

internal object CropSubject {
    private const val SIDE = 320
    private val inputShape = longArrayOf(1, 3, SIDE.toLong(), SIDE.toLong())
    private val outputShape = longArrayOf(1, 1, SIDE.toLong(), SIDE.toLong())

    fun validate(file: File) = withSession(file) { session ->
        val input = session.inputInfo.values.single().info as TensorInfo
        val output = session.outputInfo.values.first().info as TensorInfo
        require(input.shape.contentEquals(inputShape) && output.shape.contentEquals(outputShape))
    }

    fun detect(file: File, bitmap: Bitmap): Rect? = subjectBounds(analyze(file, bitmap).scores)

    data class Mask(val side: Int, val scores: FloatArray, val pixels: IntArray)

    fun analyze(file: File, bitmap: Bitmap): Mask {
        val resized = Bitmap.createScaledBitmap(bitmap, SIDE, SIDE, true)
        val pixels = IntArray(SIDE * SIDE)
        try {
            resized.getPixels(pixels, 0, SIDE, 0, 0, SIDE, SIDE)
        } finally {
            if (resized !== bitmap) resized.recycle()
        }
        val peak = pixels.maxOf { maxOf(it shr 16 and 255, it shr 8 and 255, it and 255) }.coerceAtLeast(1)
        val mean = floatArrayOf(0.485f, 0.456f, 0.406f)
        val deviation = floatArrayOf(0.229f, 0.224f, 0.225f)
        val input = FloatArray(pixels.size * 3)
        for (channel in 0..2) {
            val shift = (2 - channel) * 8
            pixels.forEachIndexed { index, pixel ->
                input[channel * pixels.size + index] =
                    ((pixel shr shift and 255).toFloat() / peak - mean[channel]) / deviation[channel]
            }
        }

        return withSession(file) { session ->
            OnnxTensor.createTensor(OrtEnvironment.getEnvironment(), FloatBuffer.wrap(input), inputShape).use { tensor ->
                val output = session.outputNames.first()
                session.run(mapOf(session.inputNames.single() to tensor), setOf(output)).use { results ->
                    val scores = FloatArray(pixels.size)
                    (results[0] as OnnxTensor).floatBuffer.get(scores)
                    Mask(SIDE, scores, pixels)
                }
            }
        }
    }

    private fun subjectBounds(scores: FloatArray): Rect? {
        val peak = scores.max()
        if (!peak.isFinite() || peak < 0.2f || peak - scores.min() < 0.1f) return null
        val threshold = maxOf(0.2f, peak * 0.5f)
        val columns = IntArray(SIDE)
        val rows = IntArray(SIDE)
        scores.forEachIndexed { index, score ->
            if (score >= threshold) {
                columns[index % SIDE]++
                rows[index / SIDE]++
            }
        }
        val cutoff = (rows.sum() / 100).coerceAtLeast(1)
        fun bound(counts: IntArray, reverse: Boolean): Float {
            var sum = 0
            val indices = if (reverse) counts.indices.reversed() else counts.indices
            for (index in indices) {
                sum += counts[index]
                if (sum >= cutoff) return (index + if (reverse) 1f else 0f) / SIDE
            }
            return 0f
        }
        if (rows.sum() < SIDE) return null
        return Rect(bound(columns, false), bound(rows, false), bound(columns, true), bound(rows, true))
    }

    private fun <T> withSession(file: File, run: (OrtSession) -> T): T =
        OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(2)
            OrtEnvironment.getEnvironment().createSession(file.absolutePath, options).use(run)
        }
}

@Composable
internal fun CropSuggestion(bitmap: Bitmap, studio: StudioViewModel, aspect: Float?, apply: (Offset, Float) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val model = LocalModel.CROP_SUBJECT
    val ready = studio.modelStatus(model).ready
    AtelierAction(ActionIcon.Sparkles, R.string.crop_suggest, enabled = !studio.busy) { open = true }
    if (!open) return

    val result by produceState<Result<Rect?>?>(null, bitmap, ready) {
        if (ready) {
            value = try {
                Result.success(studio.cropSubject(bitmap))
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                Result.failure(error)
            }
        }
    }
    val subject = result?.getOrNull()
    AlertDialog(onDismissRequest = { open = false }, title = { Text(stringResource(R.string.crop_suggest)) },
        text = {
            when {
                !ready -> ModelControls(studio, model)
                result == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                result?.isFailure == true -> Text(stringResource(R.string.preview_unavailable))
                subject == null -> Text(stringResource(R.string.crop_no_subject))
                else -> {
                    val maxWidth = minOf(1f, aspect ?: 1f)
                    val maxHeight = minOf(1f, 1 / (aspect ?: 1f))
                    val coverage = maxOf(subject.width / maxWidth, subject.height / maxHeight)
                    val tight = (coverage * 1.10f).coerceIn(0.35f, 1f)
                    val wide = (coverage * 1.35f).coerceIn(0.55f, 1f)
                    Column {
                        TextButton(onClick = { apply(subject.center, tight); open = false }) {
                            Text(stringResource(R.string.crop_suggest_tight))
                        }
                        if (wide - tight > 0.03f) {
                            TextButton(onClick = { apply(subject.center, wide); open = false }) {
                                Text(stringResource(R.string.crop_suggest_wide))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            AtelierAction(ActionIcon.Close, R.string.cancel) { open = false }
        })
}

