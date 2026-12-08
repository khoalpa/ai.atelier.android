package com.aiatelier.android

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlin.math.abs

private enum class CropRatio(val label: String, val ratio: Float? = null) {
    Free(""), Original(""), Square("1:1", 1f), Portrait("4:5", 4f / 5),
    Print("3:4", 3f / 4), Story("9:16", 9f / 16), Wide("16:9", 16f / 9),
}

@Composable
internal fun CropEditor(
    bitmap: Bitmap?, width: Int, height: Int, initial: Edits, studio: StudioViewModel,
    fullscreen: Boolean, setFullscreen: (Boolean) -> Unit,
    cancel: () -> Unit, apply: (Edits) -> Unit,
) {
    var edits by remember(initial) { mutableStateOf(initial) }
    var ratio by remember { mutableStateOf(CropRatio.Free) }
    var reversed by remember { mutableStateOf(false) }
    var precise by remember { mutableStateOf(false) }
    val aspect = ratio.ratio ?: if (ratio == CropRatio.Original) width.toFloat() / height else null
    val normalized = aspect?.let { (if (reversed) 1 / it else it) * height / width }
    val frame = Rect(edits.left, edits.top, 1 - edits.right, 1 - edits.bottom)
    val crop = edits.crop(width, height)
    fun update(rect: Rect) {
        edits = initial.copy(left = rect.left, top = rect.top, right = 1 - rect.right, bottom = 1 - rect.bottom)
    }
    fun fit(aspect: Float?, center: Offset = Offset(0.5f, 0.5f), scale: Float = 1f): Rect {
        val w = minOf(1f, aspect ?: 1f) * scale
        val h = minOf(1f, 1 / (aspect ?: 1f)) * scale
        val left = (center.x - w / 2).coerceIn(0f, 1 - w)
        val top = (center.y - h / 2).coerceIn(0f, 1 - h)
        return Rect(left, top, left + w, top + h)
    }

    PhotoWorkspace(
        fullscreen, setFullscreen, PhotoScale.FIT, {},
        showScale = false,
        toolTitle = R.string.crop,
        image = { viewport ->
            Box(viewport, contentAlignment = Alignment.Center) {
                if (bitmap == null) {
                    Text(stringResource(R.string.preview_unavailable), color = Color.White)
                } else {
                    Image(bitmap.asImageBitmap(), stringResource(R.string.crop),
                        Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    CropOverlay(bitmap.width, bitmap.height, frame, normalized,
                        1f / width, 1f / height, ::update)
                }
            }
        },
        footer = {
            AtelierAction(ActionIcon.Refresh, R.string.crop_reset) {
                edits = initial
                ratio = CropRatio.Free
                reversed = false
            }
            Spacer(Modifier.weight(1f))
            AtelierAction(ActionIcon.Close, R.string.cancel, onClick = cancel)
            LabeledPhotoAction(R.string.apply_edit, enabled = !studio.busy && bitmap != null) {
                apply(edits)
            }
        },
    ) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CropRatio.entries.forEach { choice ->
                val label = when (choice) {
                    CropRatio.Free -> stringResource(R.string.crop_free)
                    CropRatio.Original -> stringResource(R.string.original)
                    else -> choice.label
                }
                FilterChip(selected = ratio == choice, onClick = {
                    ratio = choice
                    reversed = false
                    val target = choice.ratio ?: if (choice == CropRatio.Original) width.toFloat() / height else null
                    if (target != null) update(fit(target * height / width, frame.center))
                }, label = { Text(label) })
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { precise = true }) {
                Text(stringResource(R.string.export_dimensions, crop.width, crop.height))
            }
            AtelierAction(ActionIcon.Rotate, R.string.crop_swap,
                enabled = normalized != null && aspect != 1f) {
                aspect?.let { update(fit((if (reversed) it else 1 / it) * height / width, frame.center)) }
                reversed = !reversed
            }
            if (bitmap != null) CropSuggestion(bitmap, studio, normalized) { center, scale ->
                update(fit(normalized ?: 1f, center, scale))
            }
        }
    }
    if (precise) CropPixels(crop, width, height, onDismiss = { precise = false }) { value ->
        ratio = CropRatio.Free
        reversed = false
        update(Rect(value.x.toFloat() / width, value.y.toFloat() / height,
            (value.x + value.width).toFloat() / width, (value.y + value.height).toFloat() / height))
        precise = false
    }
}

@Composable
private fun CropPixels(crop: Crop, width: Int, height: Int, onDismiss: () -> Unit, apply: (Crop) -> Unit) {
    val values = remember { mutableStateListOf(crop.x.toString(), crop.y.toString(), crop.width.toString(), crop.height.toString()) }
    val x = values[0].toIntOrNull() ?: -1
    val y = values[1].toIntOrNull() ?: -1
    val w = values[2].toIntOrNull() ?: 0
    val h = values[3].toIntOrNull() ?: 0
    val valid = x in 0 until width && y in 0 until height && w in 1..(width - x) && h in 1..(height - y)
    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.crop_pixels)) },
        text = {
            Column {
                listOf(R.string.crop_left, R.string.crop_top, R.string.crop_width, R.string.crop_height)
                    .forEachIndexed { index, label ->
                        OutlinedTextField(values[index], { values[index] = it.filter(Char::isDigit).take(9) },
                            label = { Text(stringResource(label)) }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    }
            }
        },
        confirmButton = {
            AtelierAction(ActionIcon.Check, R.string.apply_edit, enabled = valid) { apply(Crop(x, y, w, h)) }
        },
        dismissButton = { AtelierAction(ActionIcon.Close, R.string.cancel, onClick = onDismiss) })
}

private fun imageRect(view: Size, width: Int, height: Int): Rect {
    val scale = minOf(view.width / width, view.height / height)
    return Rect(Offset((view.width - width * scale) / 2, (view.height - height * scale) / 2),
        Size(width * scale, height * scale))
}

@Composable
private fun CropOverlay(
    width: Int, height: Int, frame: Rect, ratio: Float?, minWidth: Float, minHeight: Float,
    update: (Rect) -> Unit,
) {
    val currentFrame by rememberUpdatedState(frame)
    val onUpdate by rememberUpdatedState(update)
    Canvas(Modifier.fillMaxSize().pointerInput(width, height, ratio, minWidth, minHeight) {
        val hit = 24.dp.toPx()
        var start = Rect.Zero
        var delta = Offset.Zero
        var horizontal = 0
        var vertical = 0
        var active = false
        detectDragGestures(onDragStart = { point ->
            val image = imageRect(Size(size.width.toFloat(), size.height.toFloat()), width, height)
            start = currentFrame
            delta = Offset.Zero
            val p = Offset((point.x - image.left) / image.width, (point.y - image.top) / image.height)
            val dx = hit / image.width
            val dy = hit / image.height
            active = p.x in (start.left - dx)..(start.right + dx) && p.y in (start.top - dy)..(start.bottom + dy)
            fun edge(value: Float, a: Float, b: Float, threshold: Float): Int {
                val near = abs(value - a)
                val far = abs(value - b)
                return when {
                    near <= threshold && near <= far -> -1
                    far <= threshold -> 1
                    else -> 0
                }
            }
            horizontal = edge(p.x, start.left, start.right, dx)
            vertical = edge(p.y, start.top, start.bottom, dy)
        }) { change, drag ->
            if (active) {
                change.consume()
                val image = imageRect(Size(size.width.toFloat(), size.height.toFloat()), width, height)
                delta += Offset(drag.x / image.width, drag.y / image.height)
                onUpdate(resizeCrop(start, delta, horizontal, vertical, ratio, minWidth, minHeight))
            }
        }
    }) {
        val image = imageRect(size, width, height)
        val left = image.left + frame.left * image.width
        val top = image.top + frame.top * image.height
        val right = image.left + frame.right * image.width
        val bottom = image.top + frame.bottom * image.height
        val shade = Color.Black.copy(alpha = 0.57f)
        drawRect(shade, image.topLeft, Size(image.width, top - image.top))
        drawRect(shade, Offset(image.left, bottom), Size(image.width, image.bottom - bottom))
        drawRect(shade, Offset(image.left, top), Size(left - image.left, bottom - top))
        drawRect(shade, Offset(right, top), Size(image.right - right, bottom - top))
        drawRect(Color.White, Offset(left, top), Size(right - left, bottom - top), style = Stroke(2.dp.toPx()))
        for (i in 1..2) {
            val x = left + (right - left) * i / 3
            val y = top + (bottom - top) * i / 3
            val grid = Color.White.copy(alpha = 0.65f)
            drawLine(grid, Offset(x, top), Offset(x, bottom))
            drawLine(grid, Offset(left, y), Offset(right, y))
        }
        for (x in listOf(left, (left + right) / 2, right)) {
            for (y in listOf(top, (top + bottom) / 2, bottom)) {
                if (x == left || x == right || y == top || y == bottom) {
                    drawCircle(Color.White, 3.dp.toPx(), Offset(x, y))
                }
            }
        }
    }
}

internal fun resizeCrop(
    rect: Rect, delta: Offset, x: Int, y: Int, ratio: Float?, minWidth: Float, minHeight: Float,
): Rect {
    if (x == 0 && y == 0) return rect.translate(
        delta.x.coerceIn(-rect.left, 1 - rect.right), delta.y.coerceIn(-rect.top, 1 - rect.bottom))
    if (ratio == null) return Rect(
        if (x < 0) (rect.left + delta.x).coerceIn(0f, (rect.right - minWidth).coerceAtLeast(0f)) else rect.left,
        if (y < 0) (rect.top + delta.y).coerceIn(0f, (rect.bottom - minHeight).coerceAtLeast(0f)) else rect.top,
        if (x > 0) (rect.right + delta.x).coerceIn((rect.left + minWidth).coerceAtMost(1f), 1f) else rect.right,
        if (y > 0) (rect.bottom + delta.y).coerceIn((rect.top + minHeight).coerceAtMost(1f), 1f) else rect.bottom,
    )
    val anchorX = if (x < 0) rect.right else if (x > 0) rect.left else rect.center.x
    val anchorY = if (y < 0) rect.bottom else if (y > 0) rect.top else rect.center.y
    val maxWidth = if (x < 0) anchorX else if (x > 0) 1 - anchorX else 2 * minOf(anchorX, 1 - anchorX)
    val maxHeight = if (y < 0) anchorY else if (y > 0) 1 - anchorY else 2 * minOf(anchorY, 1 - anchorY)
    val limit = minOf(maxWidth, maxHeight * ratio)
    val dx = delta.x * x
    val dy = delta.y * y * ratio
    val w = (rect.width + if (x == 0 || y != 0 && abs(dy) > abs(dx)) dy else dx)
        .coerceIn(minOf(limit, maxOf(minWidth, minHeight * ratio)), limit)
    val h = w / ratio
    val left = anchorX - when { x < 0 -> w; x == 0 -> w / 2; else -> 0f }
    val top = anchorY - when { y < 0 -> h; y == 0 -> h / 2; else -> 0f }
    return Rect(left.coerceAtLeast(0f), top.coerceAtLeast(0f), (left + w).coerceAtMost(1f), (top + h).coerceAtMost(1f))
}

