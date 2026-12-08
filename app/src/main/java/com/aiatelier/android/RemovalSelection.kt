package com.aiatelier.android

import android.graphics.Bitmap
import java.io.File
import kotlin.math.roundToInt

internal fun detectRemovalSelection(
    model: File, bitmap: Bitmap, geometry: MaskGeometry, point: MaskPoint,
    protect: Boolean, check: () -> Unit,
): List<MaskStroke> {
    val target = geometry.toEdited(point)
    val x = (target.x / geometry.width * bitmap.width).toInt().coerceIn(0, bitmap.width - 1)
    val y = (target.y / geometry.height * bitmap.height).toInt().coerceIn(0, bitmap.height - 1)
    val edge = (minOf(bitmap.width, bitmap.height) * 0.55f).roundToInt().coerceAtLeast(1)
    val width = if (protect) bitmap.width else edge
    val height = if (protect) bitmap.height else minOf(bitmap.height, (edge * 1.4f).roundToInt())
    val left = (x - width / 2).coerceIn(0, bitmap.width - width)
    val top = (y - height / 2).coerceIn(0, bitmap.height - height)
    val crop = Bitmap.createBitmap(bitmap, left, top, width, height)
    val prediction = try {
        CropSubject.analyze(model, crop)
    } finally {
        if (crop !== bitmap) crop.recycle()
    }
    check()
    val side = prediction.side
    val scores = prediction.scores
    val peak = scores.max()
    if (!peak.isFinite() || peak < 0.2f || peak - scores.min() < 0.1f) return emptyList()
    val threshold = maxOf(0.2f, peak * if (protect) 0.35f else 0.5f)
    val seedX = ((x - left) * side / width).coerceIn(0, side - 1)
    val seedY = ((y - top) * side / height).coerceIn(0, side - 1)
    val seed = seedY * side + seedX
    if (scores[seed] < threshold) return emptyList()

    val connected = BooleanArray(scores.size)
    val queue = IntArray(scores.size)
    var end = 0
    fun add(index: Int) {
        if (!connected[index] && scores[index] >= threshold) {
            connected[index] = true
            queue[end++] = index
        }
    }
    add(seed)
    var start = 0
    while (start < end) {
        val index = queue[start++]
        if (index % side > 0) add(index - 1)
        if (index % side < side - 1) add(index + 1)
        if (index >= side) add(index - side)
        if (index < scores.size - side) add(index + side)
    }
    fun source(col: Int, row: Int) = geometry.toSource(androidx.compose.ui.geometry.Offset(
        (left + col.toFloat() * width / side) * geometry.width / bitmap.width,
        (top + row.toFloat() * height / side) * geometry.height / bitmap.height,
    ))
    return buildList {
        for (row in 0 until side) {
            check()
            var col = 0
            while (col < side) {
                val first = col++
                if (!connected[row * side + first]) continue
                while (col < side && connected[row * side + col]) col++
                add(MaskStroke(0f, false, listOf(
                    source(first, row), source(col, row), source(col, row + 1), source(first, row + 1),
                ), fill = true))
            }
        }
    }
}

internal enum class RemovalSelectionTool { BRUSH, LASSO, OBJECT, PROTECT }

internal fun RemovalSelectionTool.usesModel() =
    this == RemovalSelectionTool.OBJECT || this == RemovalSelectionTool.PROTECT
