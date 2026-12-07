package com.aiatelier.android

import kotlin.math.roundToInt
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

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
    val straighten: Float = 0f,
    val keepCorners: Boolean = false,
    val localColors: List<LocalColorEdit> = emptyList(),
) {
    fun rotate(clockwise: Boolean = true): Edits {
        val angle = if (clockwise != flip) 90 else 270
        val rotated = copy(rotation = (rotation + angle) % 360)
        return if (clockwise) rotated.copy(left = bottom, top = left, right = top, bottom = right)
        else rotated.copy(left = top, top = right, right = bottom, bottom = left)
    }

    fun mirror() = copy(flip = !flip, left = right, right = left, straighten = -straighten)

    fun flipVertical() = copy(
        rotation = (rotation + 180) % 360, flip = !flip, top = bottom, bottom = top,
        straighten = -straighten,
    )

    fun crop(width: Int, height: Int): Crop {
        val x = (left * width).roundToInt().coerceIn(0, width - 1)
        val y = (top * height).roundToInt().coerceIn(0, height - 1)
        val endX = ((1f - right) * width).roundToInt().coerceIn(x + 1, width)
        val endY = ((1f - bottom) * height).roundToInt().coerceIn(y + 1, height)
        return Crop(x, y, endX - x, endY - y)
    }
}

internal data class LocalColorEdit(
    val brightness: Float, val contrast: Float, val saturation: Float, val strokes: List<MaskStroke>,
)

internal data class Crop(val x: Int, val y: Int, val width: Int, val height: Int)

internal class StraightenFrame(
    private val inputWidth: Int, private val inputHeight: Int, angle: Float, keepCorners: Boolean,
) {
    private val radians = Math.toRadians(angle.toDouble())
    private val sine = sin(radians)
    private val cosine = cos(radians)
    private val w = inputWidth.toDouble()
    private val h = inputHeight.toDouble()
    private val scale = minOf(w / (w * cosine + h * abs(sine)), h / (h * cosine + w * abs(sine)))
    val width = if (keepCorners) ceil(w * cosine + h * abs(sine)).toInt()
        else floor(w * scale).toInt().coerceAtLeast(1)
    val height = if (keepCorners) ceil(h * cosine + w * abs(sine)).toInt()
        else floor(h * scale).toInt().coerceAtLeast(1)

    fun toOutput(point: MaskPoint): MaskPoint {
        val x = point.x - inputWidth / 2.0
        val y = point.y - inputHeight / 2.0
        return MaskPoint((x * cosine - y * sine + width / 2.0).toFloat(),
            (x * sine + y * cosine + height / 2.0).toFloat())
    }

    fun toInput(x: Float, y: Float): MaskPoint {
        val dx = x - width / 2.0
        val dy = y - height / 2.0
        return MaskPoint((dx * cosine + dy * sine + inputWidth / 2.0).toFloat(),
            (-dx * sine + dy * cosine + inputHeight / 2.0).toFloat())
    }
}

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
