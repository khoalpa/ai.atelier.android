package com.aiatelier.android

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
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
    enabled: Boolean, selectedEdge: ExpandEdge, changeEdge: (ExpandEdge, Int) -> Unit,
    comparison: Boolean = false, expandedResult: Boolean = false,
) {
    val (width, height) = input
    val tint = MaterialTheme.colorScheme.primaryContainer
    val handle = MaterialTheme.colorScheme.primary
    val outline = MaterialTheme.colorScheme.outline
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    val current by rememberUpdatedState(expansion)
    val update by rememberUpdatedState(changeEdge)
    var dragFactor by remember { mutableStateOf<Float?>(null) }

    fun fit(viewWidth: Float, viewHeight: Float, value: Expansion, margin: Float): Float {
        val span = if (comparison) value.output(input) else UpscaleSize(
            width + 2 * maxOf(width / 4, value.left, value.right),
            height + 2 * maxOf(height / 4, value.top, value.bottom),
        )
        return minOf((viewWidth - margin * 2) / span.width, (viewHeight - margin * 2) / span.height)
    }

    fun grip(center: Offset, factor: Float, value: Expansion, edge: ExpandEdge): Offset = when (edge) {
        ExpandEdge.LEFT -> center.copy(x = center.x - (width / 2f + value.left) * factor)
        ExpandEdge.RIGHT -> center.copy(x = center.x + (width / 2f + value.right) * factor)
        ExpandEdge.TOP -> center.copy(y = center.y - (height / 2f + value.top) * factor)
        ExpandEdge.BOTTOM -> center.copy(y = center.y + (height / 2f + value.bottom) * factor)
    }

    Canvas(modifier.semantics { contentDescription = label }.pointerInput(input, enabled) {
        if (!enabled) return@pointerInput
        awaitEachGesture {
            val down = awaitFirstDown()
            val center = Offset(size.width / 2f, size.height / 2f)
            val margin = 16.dp.toPx()
            val factor = fit(size.width.toFloat(), size.height.toFloat(), current, margin)
            if (factor <= 0f) return@awaitEachGesture
            val edge = ExpandEdge.entries.minBy { (down.position - grip(center, factor, current, it)).getDistance() }
            if ((down.position - grip(center, factor, current, edge)).getDistance() > 24.dp.toPx()) {
                return@awaitEachGesture
            }
            down.consume()
            val initial = current[edge]
            val halfViewport = if (edge.horizontal) center.x else center.y
            val axis = expansionLimit(input, edge)
            val limit = ((halfViewport - 8.dp.toPx()) / factor - axis / 2f)
                .roundToInt().coerceIn(initial, axis)
            dragFactor = factor
            try {
                update(edge, initial)
                drag(down.id) { change ->
                    val delta = change.position - down.position
                    val movement = if (edge.horizontal) delta.x else delta.y
                    val amount = initial + (movement * (if (edge.leading) -1 else 1) / factor).roundToInt()
                    update(edge, amount.coerceIn(0, limit))
                    change.consume()
                }
            } finally {
                dragFactor = null
            }
        }
    }) {
        val factor = dragFactor ?: fit(size.width, size.height, expansion, 16.dp.toPx())
        if (factor <= 0f) return@Canvas
        val output = expansion.output(input)
        val frame = Size(output.width * factor, output.height * factor)
        val padding = Offset(expansion.left * factor, expansion.top * factor)
        val originalSize = Size(width * factor, height * factor)
        val original = if (comparison) center - Offset(frame.width / 2, frame.height / 2) + padding
            else center - Offset(originalSize.width / 2, originalSize.height / 2)
        val start = original - padding

        if (!comparison) {
            val tile = 10.dp.toPx()
            clipRect(start.x, start.y, start.x + frame.width, start.y + frame.height) {
                clipRect(original.x, original.y, original.x + originalSize.width,
                    original.y + originalSize.height, clipOp = ClipOp.Difference) {
                    drawRect(tint, start, frame)
                    for (row in 0..(frame.height / tile).toInt()) {
                        for (column in (row % 2)..(frame.width / tile).toInt() step 2) {
                            drawRect(outline.copy(alpha = 0.25f), start + Offset(column * tile, row * tile), Size(tile, tile))
                        }
                    }
                }
            }
        }
        val imageOrigin = if (expandedResult) start else original
        val imageSize = if (expandedResult) frame else originalSize
        drawImage(image, dstOffset = IntOffset(imageOrigin.x.roundToInt(), imageOrigin.y.roundToInt()),
            dstSize = IntSize(imageSize.width.roundToInt().coerceAtLeast(1), imageSize.height.roundToInt().coerceAtLeast(1)))
        if (!comparison) {
            drawRect(handle, start, frame, style = Stroke(1.dp.toPx()))
            drawRect(outline, original, originalSize, style = Stroke(1.dp.toPx()))
            ExpandEdge.entries.forEach { edge ->
                val point = grip(center, factor, expansion, edge)
                drawCircle(tint, 7.dp.toPx(), point)
                drawCircle(handle, 5.dp.toPx(), point, style = if (edge == selectedEdge) Fill else Stroke(2.dp.toPx()))
            }
        }
    }
}

private val expansionRatios = listOf(1 to 1, 4 to 5, 16 to 9, 9 to 16)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExpansionControls(
    studio: StudioViewModel, input: UpscaleSize, expansion: Expansion, edge: ExpandEdge,
    selectEdge: (ExpandEdge) -> Unit, setExpansion: (Expansion) -> Unit,
) {
    val output = expansion.output(input)
    val limit = expansionLimit(input, edge)
    val amount = expansion[edge]
    var percentage by rememberSaveable { mutableStateOf(false) }
    var alignToEdge by rememberSaveable { mutableStateOf(false) }
    val placement = edge.takeIf { alignToEdge }
    var free by rememberSaveable { mutableStateOf(false) }
    val preset = expansionRatios.takeUnless { free }?.firstOrNull { (w, h) ->
        expansion.hasExtension && expansion == ratioExpansion(input, w, h, placement)
    }

    Text(stringResource(R.string.expand_dimensions, input.width, input.height, output.width, output.height))
    if (!expansion.fits(input)) {
        Text(stringResource(R.string.expand_output_limit), color = MaterialTheme.colorScheme.error)
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ExpandEdge.entries.forEach { side ->
            FilterChip(edge == side, onClick = { selectEdge(side) }, label = { Text(stringResource(side.label)) })
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(preset == null, onClick = {
            free = true
        }, label = { Text(stringResource(R.string.expand_free)) })
        expansionRatios.forEach { (w, h) ->
            val target = ratioExpansion(input, w, h, placement)
            FilterChip(preset == (w to h), onClick = { free = false; setExpansion(target) },
                label = { Text("$w:$h") }, enabled = target.fits(input) && target.hasExtension)
        }
    }
    FilterChip(alignToEdge, onClick = {
        alignToEdge = !alignToEdge
        preset?.let { (w, h) ->
            val target = ratioExpansion(input, w, h, edge.takeIf { alignToEdge })
            if (target.fits(input)) setExpansion(target) else alignToEdge = false
        }
    }, label = { Text(stringResource(R.string.expand_align_edge)) })

    val displayAmount = if (percentage) (amount * 100.0 / limit).roundToInt() else amount
    val inputLimit = if (percentage) 100 else limit
    var text by remember(edge, percentage) { mutableStateOf(displayAmount.toString()) }
    LaunchedEffect(displayAmount) {
        if ((text.toIntOrNull() ?: 0) != displayAmount) text = displayAmount.toString()
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(text, { next ->
            if (next.length <= 6 && next.all(Char::isDigit)) {
                val value = (next.toIntOrNull() ?: 0).coerceAtMost(inputLimit)
                text = if (next.isEmpty()) "" else value.toString()
                val pixels = if (percentage) (value * limit / 100.0).roundToInt() else value
                setExpansion(expansion.with(edge, pixels))
            }
        }, modifier = Modifier.weight(1f),
            label = { Text(stringResource(if (percentage) R.string.expand_percent else R.string.expand_pixels)) },
            supportingText = { Text(stringResource(if (percentage) R.string.expand_max_percent else R.string.expand_max_pixels, inputLimit)) },
            singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        FilterChip(!percentage, onClick = { percentage = false }, label = { Text("px") })
        FilterChip(percentage, onClick = { percentage = true }, label = { Text("%") })
    }
    Slider(amount.toFloat(), { setExpansion(expansion.with(edge, it.roundToInt())) },
        valueRange = 0f..limit.toFloat())
    if (!studio.modelStatus(LocalModel.LAMA).ready || studio.activeModel == LocalModel.LAMA) {
        ModelControls(studio, LocalModel.LAMA)
    }
}
