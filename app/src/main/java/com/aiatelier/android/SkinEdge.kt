package com.aiatelier.android

import android.graphics.Bitmap
import android.graphics.Rect
import kotlin.math.abs
import kotlin.math.roundToInt

internal data class SkinEdgeEdit(val strength: Float, val strokes: List<MaskStroke>)

internal fun applySkinEdge(bitmap: Bitmap, x: Int, y: Int, geometry: MaskGeometry, edit: SkinEdgeEdit) {
    if (edit.strength <= 0f || edit.strokes.isEmpty()) return
    val width = bitmap.width
    val height = bitmap.height
    if (width < 3 || height < 3) return
    val rowsPerBand = (131_072 / width).coerceIn(1, 64)
    val row = IntArray(width)
    val input = IntArray(width * (rowsPerBand + 2))
    val previous = IntArray(width)
    bitmap.getPixels(previous, 0, width, 0, 0, width, 1)
    for (first in 1 until height - 1 step rowsPerBand) {
        val rows = minOf(rowsPerBand, height - 1 - first)
        val mask = rasterizeMask(Rect(x, y + first - 1, x + width, y + first + rows + 1),
            geometry, edit.strokes) {}
        if (mask.none { it }) {
            bitmap.getPixels(previous, 0, width, 0, first + rows - 1, width, 1)
            continue
        }
        previous.copyInto(input)
        bitmap.getPixels(input, width, width, 0, first, width, rows + 1)
        input.copyInto(previous, 0, rows * width, (rows + 1) * width)
        for (j in 1..rows) {
            val start = j * width
            input.copyInto(row, 0, start, start + width)
            if (sharpenRow(input, row, start, mask, edit.strength)) {
                bitmap.setPixels(row, 0, width, 0, first + j - 1, width, 1)
            }
        }
    }
}

private fun sharpenRow(input: IntArray, row: IntArray, start: Int, mask: BooleanArray, strength: Float): Boolean {
    val width = row.size
    var changed = false
    for (i in 1 until width - 1) {
        val index = start + i
        if (!mask[index]) continue
        val pixel = input[index]
        if (pixel ushr 24 != 255) continue
        val left = input[index - 1]
        val right = input[index + 1]
        val top = input[index - width]
        val bottom = input[index + width]
        if (left ushr 24 != 255 || right ushr 24 != 255 ||
            top ushr 24 != 255 || bottom ushr 24 != 255) continue

        // A directional gradient rejects isolated brightness spikes.
        val horizontal = abs(luma(left) - luma(right))
        val vertical = abs(luma(top) - luma(bottom))
        val gate = ((maxOf(horizontal, vertical) - 4f) / 20f).coerceIn(0f, 1f)
        if (gate == 0f) continue
        val detail = luma(pixel) - (luma(left) + luma(right) + luma(top) + luma(bottom)) / 4f
        var covered = 1
        if (mask[index - 1]) covered++
        if (mask[index + 1]) covered++
        if (mask[index - width]) covered++
        if (mask[index + width]) covered++
        val delta = (detail.coerceIn(-12f, 12f) * strength * gate * covered / 5f).roundToInt()
        val red = pixel ushr 16 and 255
        val green = pixel ushr 8 and 255
        val blue = pixel and 255
        val shift = delta.coerceIn(-minOf(red, green, blue), 255 - maxOf(red, green, blue))
        if (shift == 0) continue
        row[i] = (pixel and -0x1000000) or ((red + shift) shl 16) or
            ((green + shift) shl 8) or (blue + shift)
        changed = true
    }
    return changed
}

private fun luma(pixel: Int): Int =
    (54 * (pixel ushr 16 and 255) + 183 * (pixel ushr 8 and 255) + 19 * (pixel and 255)) shr 8

