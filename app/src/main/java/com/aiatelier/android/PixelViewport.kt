package com.aiatelier.android

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.math.roundToInt

internal enum class PhotoScale(val factor: Int) {
    FIT(1), ACTUAL(1), DOUBLE(2),
}

internal data class PixelAxis(val source: Int, val destination: Int, val length: Int) {
    fun padded(image: Int, padding: Int): PixelAxis {
        val start = (source - padding).coerceAtLeast(0)
        val end = (source + length + padding).coerceAtMost(image)
        return PixelAxis(start, start, end - start)
    }

    fun center(image: Int): Float = (source + length / 2f) / image
}

internal fun pixelAxis(image: Int, viewport: Int, anchor: Float, zoom: Int = 1): PixelAxis {
    val length = minOf(image, viewport / zoom)
    val source = (anchor * image - length / 2f).roundToInt().coerceIn(0, image - length)
    return PixelAxis(source, (viewport - length * zoom) / 2, length)
}

internal fun pixelMaskWindow(x: PixelAxis, y: PixelAxis, zoom: Int) = MaskWindow(
    Rect(x.destination.toFloat(), y.destination.toFloat(),
        (x.destination + x.length * zoom).toFloat(), (y.destination + y.length * zoom).toFloat()),
    Offset((x.destination - x.source * zoom).toFloat(), (y.destination - y.source * zoom).toFloat()),
    zoom.toFloat(), zoom.toFloat(),
)
