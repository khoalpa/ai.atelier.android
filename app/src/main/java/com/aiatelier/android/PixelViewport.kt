package com.aiatelier.android

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.ScaleFactor
import androidx.compose.ui.unit.IntSize
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

@JvmInline
internal value class PhotoScale(val factor: Float) {
    companion object {
        val FIT = PhotoScale(0f)
        val ACTUAL = PhotoScale(1f)
        val DOUBLE = PhotoScale(2f)
        const val MAX_FACTOR = 4f
    }
}

internal fun cappedPhotoFit(preview: Size, viewport: Size, image: IntSize): Float =
    minOf(viewport.width / preview.width, viewport.height / preview.height,
        image.width * PhotoScale.MAX_FACTOR / preview.width, image.height * PhotoScale.MAX_FACTOR / preview.height)

internal fun photoFit(image: IntSize): ContentScale = object : ContentScale {
    override fun computeScaleFactor(srcSize: Size, dstSize: Size): ScaleFactor {
        val fit = cappedPhotoFit(srcSize, dstSize, image)
        return ScaleFactor(fit, fit)
    }
}

internal data class PixelAxis(val source: Int, val destination: Int, val length: Int) {
    fun padded(image: Int, padding: Int): PixelAxis {
        val start = (source - padding).coerceAtLeast(0)
        val end = (source + length + padding).coerceAtMost(image)
        return PixelAxis(start, start, end - start)
    }

    fun center(image: Int): Float = (source + length / 2f) / image
}

private fun imageOrigin(image: Int, viewport: Int, anchor: Float, zoom: Float): Float {
    val extent = image * zoom
    val centered = (viewport - extent) / 2f
    return if (extent <= viewport) centered
    else (viewport / 2f - anchor * extent).coerceIn(viewport - extent, 0f)
}

internal fun pixelAxis(image: Int, viewport: Int, anchor: Float, zoom: Float = 1f): PixelAxis {
    if (viewport <= 0) return PixelAxis(0, 0, 0)
    val origin = imageOrigin(image, viewport, anchor, zoom)
    val source = floor(-origin / zoom).toInt().coerceIn(0, image)
    val end = ceil((viewport - origin) / zoom).toInt().coerceIn(source, image)
    return PixelAxis(source, (origin + source * zoom).roundToInt(), end - source)
}

internal fun zoomAnchorOnAxis(
    image: Int, viewport: Int, anchor: Float, oldZoom: Float, newZoom: Float,
    previousFocus: Float, focus: Float,
): Float {
    val oldOrigin = imageOrigin(image, viewport, anchor, oldZoom)
    val pixel = ((previousFocus - oldOrigin) / oldZoom).coerceIn(0f, image.toFloat())
    val extent = image * newZoom
    if (extent <= viewport) return anchor
    val inset = viewport / (2f * extent)
    return ((pixel + (viewport / 2f - focus) / newZoom) / image).coerceIn(inset, 1f - inset)
}

internal fun pixelMaskWindow(x: PixelAxis, y: PixelAxis, zoom: Float) = MaskWindow(
    Rect(x.destination.toFloat(), y.destination.toFloat(),
        (x.destination + x.length * zoom).toFloat(), (y.destination + y.length * zoom).toFloat()),
    Offset(x.destination - x.source * zoom, y.destination - y.source * zoom),
    zoom, zoom,
)
