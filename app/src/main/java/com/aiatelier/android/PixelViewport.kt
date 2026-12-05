package com.aiatelier.android

import kotlin.math.roundToInt

internal data class PixelAxis(val source: Int, val destination: Int, val length: Int) {
    fun center(image: Int): Float = (source + length / 2f) / image
}

internal fun pixelAxis(image: Int, viewport: Int, anchor: Float): PixelAxis {
    val length = minOf(image, viewport)
    val source = (anchor * image - length / 2f).roundToInt().coerceIn(0, image - length)
    return PixelAxis(source, (viewport - length) / 2, length)
}
