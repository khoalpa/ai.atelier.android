package com.aiatelier.android

import kotlin.math.roundToInt

internal data class Edits(
    val rotation: Int = 0,
    val flip: Boolean = false,
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 0f,
    val bottom: Float = 0f,
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val mask: List<MaskStroke> = emptyList(),
    val skinEdges: List<SkinEdgeEdit> = emptyList(),
) {
    fun rotate() = copy(
        rotation = (rotation + if (flip) 270 else 90) % 360,
        left = bottom, top = left, right = top, bottom = right,
    )

    fun mirror() = copy(flip = !flip, left = right, right = left)

    fun crop(width: Int, height: Int): Crop {
        val x = (left * width).roundToInt().coerceIn(0, width - 1)
        val y = (top * height).roundToInt().coerceIn(0, height - 1)
        val endX = ((1f - right) * width).roundToInt().coerceIn(x + 1, width)
        val endY = ((1f - bottom) * height).roundToInt().coerceIn(y + 1, height)
        return Crop(x, y, endX - x, endY - y)
    }
}

internal data class Crop(val x: Int, val y: Int, val width: Int, val height: Int)

internal data class History(val entries: List<Edits> = listOf(Edits()), val index: Int = 0) {
    val current: Edits get() = entries[index]
    fun push(edits: Edits): History {
        if (edits == current) return this
        val next = (entries.take(index + 1) + edits).takeLast(60)
        return History(next, next.lastIndex)
    }
    fun undo() = copy(index = (index - 1).coerceAtLeast(0))
    fun redo() = copy(index = (index + 1).coerceAtMost(entries.lastIndex))
}
