package com.aiatelier.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import java.io.File
import kotlin.math.roundToInt

internal enum class ExpandEdge(val label: Int, val horizontal: Boolean, val leading: Boolean) {
    LEFT(R.string.expand_left, true, true),
    RIGHT(R.string.expand_right, true, false),
    TOP(R.string.expand_top, false, true),
    BOTTOM(R.string.expand_bottom, false, false),
}

internal data class Expansion(val edge: ExpandEdge, val pixels: Int) {
    fun output(width: Int, height: Int) = UpscaleSize(
        width + if (edge.horizontal) pixels else 0,
        height + if (edge.horizontal) 0 else pixels,
    )

    fun left() = if (edge == ExpandEdge.LEFT) pixels else 0
    fun top() = if (edge == ExpandEdge.TOP) pixels else 0
}

internal fun writeOutpainting(
    file: File, model: File, source: RegionImage, preview: Bitmap, expansion: Expansion, check: () -> Unit,
) {
    val (edge, pixels) = expansion
    val axis = if (edge.horizontal) source.width else source.height
    require(pixels in 1..axis / 4)
    val size = expansion.output(source.width, source.height)
    val along = if (edge.horizontal) preview.width else preview.height
    val extra = (pixels.toDouble() * along / axis).roundToInt().coerceAtLeast(1)
    val context = minOf(along, maxOf(extra * 2, along / 4))
    val width = if (edge.horizontal) context + extra else preview.width
    val height = if (edge.horizontal) preview.height else context + extra
    val known = Rect(0, 0, preview.width, preview.height)
    val target = Rect(0, 0, width, height)
    val generated = Rect(0, 0, width, height)
    if (edge.horizontal) {
        if (edge.leading) {
            known.right = context
            target.left = extra
            generated.right = extra
        } else {
            known.left = preview.width - context
            target.right = context
            generated.left = context
        }
    } else if (edge.leading) {
        known.bottom = context
        target.top = extra
        generated.bottom = extra
    } else {
        known.top = preview.height - context
        target.bottom = context
        generated.top = context
    }
    val patch = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    try {
        patch.eraseColor(android.graphics.Color.BLACK)
        Canvas(patch).drawBitmap(preview, known, target, null)
        val colors = IntArray(width * height)
        patch.getPixels(colors, 0, width, 0, 0, width, height)
        val mask = BooleanArray(colors.size) { !target.contains(it % width, it / width) }
        LamaInpainting.fill(model, colors, mask, width, check)
        patch.setPixels(colors, 0, width, 0, 0, width, height)
        val left = expansion.left()
        val top = expansion.top()
        val strip = when (edge) {
            ExpandEdge.LEFT -> RectF(0f, 0f, pixels.toFloat(), size.height.toFloat())
            ExpandEdge.RIGHT -> RectF(source.width.toFloat(), 0f, size.width.toFloat(), size.height.toFloat())
            ExpandEdge.TOP -> RectF(0f, 0f, size.width.toFloat(), pixels.toFloat())
            ExpandEdge.BOTTOM -> RectF(0f, source.height.toFloat(), size.width.toFloat(), size.height.toFloat())
        }
        val filter = Paint(Paint.FILTER_BITMAP_FLAG)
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
                            canvas.drawBitmap(patch, generated, strip, filter)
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

