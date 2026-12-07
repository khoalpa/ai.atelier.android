package com.aiatelier.android

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.math.roundToInt

internal data class PixelAxis(val source: Int, val destination: Int, val length: Int) {
    fun center(image: Int): Float = (source + length / 2f) / image
}

internal fun pixelAxis(image: Int, viewport: Int, anchor: Float): PixelAxis {
    val length = minOf(image, viewport)
    val source = (anchor * image - length / 2f).roundToInt().coerceIn(0, image - length)
    return PixelAxis(source, (viewport - length) / 2, length)
}

internal fun pixelMaskWindow(x: PixelAxis, y: PixelAxis) = MaskWindow(
    Rect(x.destination.toFloat(), y.destination.toFloat(),
        (x.destination + x.length).toFloat(), (y.destination + y.length).toFloat()),
    Offset((x.destination - x.source).toFloat(), (y.destination - y.source).toFloat()),
    1f, 1f,
)
