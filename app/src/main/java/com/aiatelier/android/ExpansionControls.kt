package com.aiatelier.android

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
internal fun ExpansionViewport(
    modifier: Modifier, bitmap: Bitmap, input: UpscaleSize, expansion: Expansion, label: String,
    enabled: Boolean, setPixels: (Int) -> Unit,
    comparison: Boolean = false, expandedResult: Boolean = false,
) {
    val (width, height) = input
    val limit = expansionLimit(input, expansion.edge)
    val tint = MaterialTheme.colorScheme.primaryContainer
    val handle = MaterialTheme.colorScheme.primary
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    val current by rememberUpdatedState(expansion)
    val update by rememberUpdatedState(setPixels)
    fun fit(viewWidth: Float, viewHeight: Float) =
        minOf(viewWidth / (width * 1.5f), viewHeight / (height * 1.5f))
    fun grip(center: Offset, factor: Float, value: Expansion): Offset = when (value.edge) {
        ExpandEdge.LEFT -> center.copy(x = center.x - (width / 2f + value.pixels) * factor)
        ExpandEdge.RIGHT -> center.copy(x = center.x + (width / 2f + value.pixels) * factor)
        ExpandEdge.TOP -> center.copy(y = center.y - (height / 2f + value.pixels) * factor)
        ExpandEdge.BOTTOM -> center.copy(y = center.y + (height / 2f + value.pixels) * factor)
    }
    Canvas(modifier.semantics { contentDescription = label }.pointerInput(input, expansion.edge, enabled) {
        if (!enabled) return@pointerInput
        var amount = 0f
        var factor = 1f
        var dragging = false
        detectDragGestures(onDragStart = { touch ->
            val center = Offset(size.width / 2f, size.height / 2f)
            factor = fit(size.width.toFloat(), size.height.toFloat())
            amount = current.pixels.toFloat()
            dragging = factor > 0f && (touch - grip(center, factor, current)).getDistance() <= 36.dp.toPx()
        }) { change, delta ->
            if (dragging) {
                change.consume()
                val movement = if (current.edge.horizontal) delta.x else delta.y
                amount = (amount + movement * (if (current.edge.leading) -1 else 1) / factor)
                    .coerceIn(0f, limit.toFloat())
                update(amount.roundToInt())
            }
        }
    }) {
        val factor = fit(size.width, size.height)
        if (factor <= 0f) return@Canvas
        val output = expansion.output(width, height)
        val original = center - Offset(width * factor / 2, height * factor / 2)
        val start = original - Offset(expansion.left() * factor, expansion.top() * factor)
        val frame = Size(output.width * factor, output.height * factor)
        if (!comparison) drawRect(tint, start, frame)
        val imageOrigin = if (expandedResult) start else original
        val imageSize = if (expandedResult) frame else Size(width * factor, height * factor)
        drawImage(image, dstOffset = IntOffset(imageOrigin.x.roundToInt(), imageOrigin.y.roundToInt()),
            dstSize = IntSize(imageSize.width.roundToInt().coerceAtLeast(1), imageSize.height.roundToInt().coerceAtLeast(1)))
        if (!comparison) {
            drawRect(handle, start, frame, style = Stroke(1.dp.toPx()))
            drawCircle(handle, 6.dp.toPx(), grip(center, factor, expansion))
        }
    }
}

internal fun expansionLimit(input: UpscaleSize, edge: ExpandEdge): Int =
    (if (edge.horizontal) input.width else input.height) / 4

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExpansionControls(
    studio: StudioViewModel, input: UpscaleSize, expansion: Expansion,
    selectEdge: (ExpandEdge) -> Unit, setPixels: (Int) -> Unit, run: () -> Unit,
) {
    val (width, height) = input
    val edge = expansion.edge
    val limit = expansionLimit(input, edge)
    val output = expansion.output(width, height)
    val ready = studio.modelStatus(LocalModel.LAMA).ready
    Text(stringResource(R.string.pixel_dimensions, output.width, output.height))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ExpandEdge.entries.forEach { side ->
            FilterChip(edge == side, onClick = { selectEdge(side); setPixels(0) },
                label = { Text(stringResource(side.label)) })
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(1 to 1, 4 to 5, 16 to 9, 9 to 16).forEach { (w, h) ->
            val horizontal = width.toLong() * h < height.toLong() * w
            val amount = if (horizontal) (height.toDouble() * w / h).roundToInt() - width
                else (width.toDouble() * h / w).roundToInt() - height
            val side = if (edge.horizontal == horizontal) edge else if (horizontal) ExpandEdge.RIGHT else ExpandEdge.BOTTOM
            FilterChip(edge == side && expansion.pixels == amount && amount > 0,
                onClick = { selectEdge(side); setPixels(amount) },
                label = { Text("$w:$h") }, enabled = amount in 1..expansionLimit(input, side))
        }
    }
    var pixelText by remember(expansion.edge) { mutableStateOf(expansion.pixels.toString()) }
    LaunchedEffect(expansion.pixels) {
        if ((pixelText.toIntOrNull() ?: 0).coerceAtMost(limit) != expansion.pixels) {
            pixelText = expansion.pixels.toString()
        }
    }
    OutlinedTextField(pixelText, { text ->
        if (text.length <= 6 && text.all(Char::isDigit)) {
            pixelText = text
            val amount = text.toIntOrNull() ?: 0
            if (amount <= limit) setPixels(amount)
        }
    }, label = { Text(stringResource(R.string.expand_pixels)) },
        isError = (pixelText.toIntOrNull() ?: 0) > limit,
        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
    Slider(expansion.pixels.toFloat(), {
        val amount = it.roundToInt()
        pixelText = amount.toString()
        setPixels(amount)
    },
        valueRange = 0f..limit.coerceAtLeast(1).toFloat(), enabled = limit > 0)
    if (!ready || studio.activeModel == LocalModel.LAMA) {
        ModelControls(studio, LocalModel.LAMA)
    } else {
        AtelierAction(ActionIcon.Play, R.string.offline_start, emphasis = true,
            enabled = expansion.pixels > 0 && (pixelText.toIntOrNull() ?: 0) <= limit && studio.modelOperation == null, onClick = run)
    }
}
