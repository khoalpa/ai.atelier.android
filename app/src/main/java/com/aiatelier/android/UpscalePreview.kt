package com.aiatelier.android

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

internal const val UPSCALE_SAMPLE_EDGE = 128

internal fun sampleOffset(center: Float, length: Int, edge: Int) =
    (center * length - edge / 2f).roundToInt().coerceIn(0, length - edge)

internal data class UpscalePreview(val original: Bitmap, val enhanced: Bitmap, val center: Offset)

@Composable
internal fun UpscalePreviewDialog(
    studio: StudioViewModel, draft: Draft, plan: UpscalePlan, moveAnchor: (Offset) -> Unit, close: () -> Unit,
) {
    var thumbnailLoaded by remember(draft) { mutableStateOf(false) }
    val thumbnail by produceState<Bitmap?>(null, draft) {
        value = imageOrNull { studio.upscalePreviewThumbnail(draft) }
        thumbnailLoaded = true
    }
    var center by remember { mutableStateOf(Offset(0.5f, 0.5f)) }
    var request by remember { mutableStateOf<Offset?>(null) }
    var result by remember { mutableStateOf<UpscalePreview?>(null) }
    var failed by remember { mutableStateOf(false) }
    var showOriginal by remember { mutableStateOf(false) }
    var zoom by remember { mutableIntStateOf(1) }
    var pan by remember { mutableStateOf(Offset(0.5f, 0.5f)) }
    LaunchedEffect(request) {
        val point = request ?: return@LaunchedEffect
        val sample = imageOrNull { studio.upscalePreview(draft, plan, point) }
        result = sample
        failed = sample == null
        if (sample != null) {
            moveAnchor(sample.center)
            pan = Offset(0.5f, 0.5f)
            showOriginal = false
        }
        request = null
    }
    val completed = result
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.upscale_preview)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (completed == null) {
                    Text(stringResource(R.string.upscale_sample_pick))
                    thumbnail?.let { UpscaleSamplePicker(it, plan.input, center, request == null) { center = it } }
                    if (request != null || !thumbnailLoaded) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (failed || thumbnailLoaded && thumbnail == null) {
                        Text(stringResource(R.string.preview_unavailable), color = MaterialTheme.colorScheme.error)
                    }
                } else {
                    val frame = if (showOriginal) completed.original else completed.enhanced
                    val bitmap = remember(frame) { frame.asImageBitmap() }
                    val width = completed.enhanced.width * zoom
                    val height = completed.enhanced.height * zoom
                    val description = stringResource(if (showOriginal) R.string.compare_before else R.string.compare_after)
                    Box(Modifier.fillMaxWidth().height(210.dp).background(ViewportColor)) {
                        Canvas(Modifier.fillMaxSize().semantics { contentDescription = description }
                            .pointerInput(width, height) {
                                detectDragGestures { change, delta ->
                                    change.consume()
                                    val xInset = (size.width / (2f * width)).coerceAtMost(0.5f)
                                    val yInset = (size.height / (2f * height)).coerceAtMost(0.5f)
                                    pan = Offset(
                                        (pan.x - delta.x / width).coerceIn(xInset, 1f - xInset),
                                        (pan.y - delta.y / height).coerceIn(yInset, 1f - yInset),
                                    )
                                }
                            }) {
                            val xInset = (size.width / (2f * width)).coerceAtMost(0.5f)
                            val yInset = (size.height / (2f * height)).coerceAtMost(0.5f)
                            clipRect {
                                drawImage(bitmap, dstSize = IntSize(width, height), dstOffset = IntOffset(
                                    (size.width / 2 - width * pan.x.coerceIn(xInset, 1f - xInset)).roundToInt(),
                                    (size.height / 2 - height * pan.y.coerceIn(yInset, 1f - yInset)).roundToInt(),
                                ))
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { showOriginal = !showOriginal }) { Text(description) }
                        Spacer(Modifier.weight(1f))
                        FilterChip(zoom == 1, { zoom = 1 }, { Text("1:1") })
                        Spacer(Modifier.width(4.dp))
                        FilterChip(zoom == 2, { zoom = 2 }, { Text("2:1") })
                    }
                }
            }
        },
        confirmButton = {
            if (completed == null) {
                TextButton(enabled = thumbnail != null && request == null, onClick = {
                    failed = false
                    request = center
                }) { Text(stringResource(R.string.upscale_preview)) }
            } else {
                TextButton(onClick = { result = null }) { Text(stringResource(R.string.upscale_sample_another)) }
            }
        },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun UpscaleSamplePicker(
    thumbnail: Bitmap, input: UpscaleSize, center: Offset, enabled: Boolean, select: (Offset) -> Unit,
) {
    val bitmap = remember(thumbnail) { thumbnail.asImageBitmap() }
    val width = minOf(UPSCALE_SAMPLE_EDGE, input.width)
    val height = minOf(UPSCALE_SAMPLE_EDGE, input.height)
    val color = MaterialTheme.colorScheme.inversePrimary
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val ratio = thumbnail.width.toFloat() / thumbnail.height
        Box(Modifier.width(minOf(maxWidth, 210.dp * ratio)).aspectRatio(ratio)
            .pointerInput(enabled) {
                if (enabled) detectTapGestures { point ->
                    select(Offset((point.x / size.width).coerceIn(0f, 1f),
                        (point.y / size.height).coerceIn(0f, 1f)))
                }
            }) {
            Image(bitmap, stringResource(R.string.compare_before), Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
            Canvas(Modifier.fillMaxSize()) {
                drawRect(color, Offset(size.width * sampleOffset(center.x, input.width, width) / input.width,
                    size.height * sampleOffset(center.y, input.height, height) / input.height),
                    Size(size.width * width / input.width, size.height * height / input.height),
                    style = Stroke(2.dp.toPx()))
            }
        }
    }
}
