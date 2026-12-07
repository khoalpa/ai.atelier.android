package com.aiatelier.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import kotlin.math.ceil
import kotlin.math.floor

internal fun applyLocalColors(
    image: Bitmap, originX: Int, originY: Int, geometry: MaskGeometry,
    effects: List<LocalColorEdit>, scaleX: Float = 1f, scaleY: Float = 1f,
    check: () -> Unit = {},
) {
    for (effect in effects) {
        val strokes = effect.strokes.map { stroke ->
            stroke.copy(diameter = stroke.diameter * minOf(scaleX, scaleY),
                points = stroke.points.map { MaskPoint(it.x * scaleX, it.y * scaleY) })
        }
        val coverage = Rect()
        for (stroke in strokes) {
            if (stroke.erase) continue
            val radius = stroke.diameter / 2f
            for (point in stroke.points) {
                val center = geometry.toEdited(point)
                coverage.union(floor(center.x - radius).toInt(), floor(center.y - radius).toInt(),
                    ceil(center.x + radius).toInt(), ceil(center.y + radius).toInt())
            }
        }
        if (!coverage.intersect(originX, originY, originX + image.width, originY + image.height)) continue
        val paint = editPaint(Edits(brightness = effect.brightness, contrast = effect.contrast, saturation = effect.saturation))
        val tileSize = 256
        for (top in coverage.top until coverage.bottom step tileSize) {
            for (left in coverage.left until coverage.right step tileSize) {
                val bounds = Rect(left, top, minOf(left + tileSize, coverage.right), minOf(top + tileSize, coverage.bottom))
                val mask = rasterizeMask(bounds, geometry, strokes, check)
                if (mask.none { it }) continue
                val width = bounds.width()
                val height = bounds.height()
                val x = left - originX
                val y = top - originY
                val adjusted = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                try {
                    Canvas(adjusted).drawBitmap(image, -x.toFloat(), -y.toFloat(), paint)
                    val originalPixels = IntArray(mask.size)
                    val adjustedPixels = IntArray(mask.size)
                    image.getPixels(originalPixels, 0, width, x, y, width, height)
                    adjusted.getPixels(adjustedPixels, 0, width, 0, 0, width, height)
                    for (index in mask.indices) {
                        if (mask[index]) originalPixels[index] = adjustedPixels[index]
                    }
                    image.setPixels(originalPixels, 0, width, x, y, width, height)
                } finally {
                    adjusted.recycle()
                }
                check()
            }
        }
    }
}
