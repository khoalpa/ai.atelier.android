package com.aiatelier.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import java.io.File
import kotlin.math.roundToInt

internal enum class ExpandEdge(val label: Int, val horizontal: Boolean, val leading: Boolean) {
    LEFT(R.string.expand_left, true, true),
    RIGHT(R.string.expand_right, true, false),
    TOP(R.string.expand_top, false, true),
    BOTTOM(R.string.expand_bottom, false, false),
}

internal data class Expansion(val left: Int = 0, val right: Int = 0, val top: Int = 0, val bottom: Int = 0) {
    val hasExtension get() = left > 0 || right > 0 || top > 0 || bottom > 0

    fun output(input: UpscaleSize) = UpscaleSize(input.width + left + right, input.height + top + bottom)

    operator fun get(edge: ExpandEdge): Int = when (edge) {
        ExpandEdge.LEFT -> left
        ExpandEdge.RIGHT -> right
        ExpandEdge.TOP -> top
        ExpandEdge.BOTTOM -> bottom
    }

    fun with(edge: ExpandEdge, amount: Int): Expansion = when (edge) {
        ExpandEdge.LEFT -> copy(left = amount)
        ExpandEdge.RIGHT -> copy(right = amount)
        ExpandEdge.TOP -> copy(top = amount)
        ExpandEdge.BOTTOM -> copy(bottom = amount)
    }

    fun fits(input: UpscaleSize): Boolean {
        val (width, height) = output(input)
        return width <= MAX_EXPANSION_SIDE && height <= MAX_EXPANSION_SIDE &&
            width.toLong() * height <= MAX_EXPANSION_AREA &&
            ExpandEdge.entries.all { this[it] in 0..expansionLimit(input, it) }
    }
}

internal const val MAX_EXPANSION_SIDE = 32_768
internal const val MAX_EXPANSION_AREA = 100_000_000L

internal fun expansionLimit(input: UpscaleSize, edge: ExpandEdge): Int =
    if (edge.horizontal) input.width else input.height

internal fun ratioExpansion(input: UpscaleSize, w: Int, h: Int, side: ExpandEdge?): Expansion {
    val (width, height) = input
    val horizontal = width.toLong() * h < height.toLong() * w
    val extra = if (horizontal) ((height.toLong() * w + h - 1) / h).toInt() - width
        else ((width.toLong() * h + w - 1) / w).toInt() - height
    val leading = when {
        side == null || side.horizontal != horizontal -> extra / 2
        side.leading -> extra
        else -> 0
    }
    return if (horizontal) Expansion(left = leading, right = extra - leading)
        else Expansion(top = leading, bottom = extra - leading)
}

internal fun writeOutpainting(
    file: File, model: File, source: RegionImage, preview: Bitmap, expansion: Expansion,
    mirrored: Boolean, check: () -> Unit,
) {
    val size = expansion.output(UpscaleSize(source.width, source.height))
    val factor = minOf(preview.width.toDouble() / source.width, preview.height.toDouble() / source.height,
        1200.0 / maxOf(size.width, size.height))
    val patchWidth = maxOf(3, (size.width * factor).roundToInt())
    val patchHeight = maxOf(3, (size.height * factor).roundToInt())
    val left = expansion.left
    val top = expansion.top
    val known = Rect(
        if (left > 0) (left.toDouble() * patchWidth / size.width).roundToInt().coerceAtLeast(1) else 0,
        if (top > 0) (top.toDouble() * patchHeight / size.height).roundToInt().coerceAtLeast(1) else 0,
        patchWidth - if (expansion.right > 0) (expansion.right.toDouble() * patchWidth / size.width).roundToInt().coerceAtLeast(1) else 0,
        patchHeight - if (expansion.bottom > 0) (expansion.bottom.toDouble() * patchHeight / size.height).roundToInt().coerceAtLeast(1) else 0,
    )
    if (mirrored) known.set(patchWidth - known.right, known.top, patchWidth - known.left, known.bottom)
    val patch = Bitmap.createBitmap(patchWidth, patchHeight, Bitmap.Config.ARGB_8888)
    try {
        patch.eraseColor(android.graphics.Color.BLACK)
        val filter = Paint(Paint.FILTER_BITMAP_FLAG)
        Canvas(patch).apply {
            if (mirrored) scale(-1f, 1f, known.exactCenterX(), 0f)
            drawBitmap(preview, null, known, filter)
        }
        val colors = IntArray(patchWidth * patchHeight)
        patch.getPixels(colors, 0, patchWidth, 0, 0, patchWidth, patchHeight)
        val mask = BooleanArray(colors.size) { !known.contains(it % patchWidth, it / patchWidth) }
        LamaInpainting.fill(model, colors, mask, patchWidth, check)
        patch.setPixels(colors, 0, patchWidth, 0, 0, patchWidth, patchHeight)
        val frame = Rect(0, 0, size.width, size.height)
        file.outputStream().buffered().use { output ->
            source.withReader { read ->
                writeUpscalePng(output, size.width, size.height) { row ->
                    val bandHeight = minOf(64, size.height)
                    val band = Bitmap.createBitmap(size.width, bandHeight, Bitmap.Config.ARGB_8888)
                    val line = IntArray(size.width)
                    try {
                        val canvas = Canvas(band)
                        for (y in 0 until size.height step bandHeight) {
                            check()
                            val count = minOf(bandHeight, size.height - y)
                            band.eraseColor(android.graphics.Color.TRANSPARENT)
                            canvas.save()
                            canvas.translate(0f, -y.toFloat())
                            if (mirrored) canvas.scale(-1f, 1f, frame.exactCenterX(), 0f)
                            canvas.drawBitmap(patch, null, frame, filter)
                            canvas.restore()
                            val start = maxOf(top, y)
                            val end = minOf(top + source.height, y + count)
                            val original = if (start < end) read(
                                PixelAxis(0, 0, source.width), PixelAxis(start - top, 0, end - start),
                            ).bitmap else null
                            try {
                                for (i in 0 until count) {
                                    band.getPixels(line, 0, size.width, 0, i, size.width, 1)
                                    if (original != null && y + i in start until end) {
                                        original.getPixels(line, left, size.width, 0, y + i - start, source.width, 1)
                                    }
                                    row(line, 0, size.width)
                                }
                            } finally {
                                original?.recycle()
                            }
                        }
                    } finally {
                        band.recycle()
                    }
                }
            }
        }
    } finally {
        patch.recycle()
    }
}

