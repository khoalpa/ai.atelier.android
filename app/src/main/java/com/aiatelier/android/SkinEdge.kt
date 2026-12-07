package com.aiatelier.android

import android.graphics.Bitmap
import android.graphics.Rect
import java.io.File

internal data class SkinEdgeEdit(val strength: Float, val strokes: List<MaskStroke>)

internal fun applySkinEdge(
    bitmap: Bitmap, x: Int, y: Int, geometry: MaskGeometry, edit: SkinEdgeEdit,
    model: File, check: () -> Unit,
) {
    if (edit.strength <= 0f || edit.strokes.isEmpty()) return
    val width = bitmap.width
    val height = bitmap.height
    val mask = rasterizeMask(Rect(x, y, x + width, y + height), geometry, edit.strokes, check)
    if (mask.none { it }) return
    val pixels = IntArray(mask.size)
    bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
    for (i in pixels.indices) {
        if (pixels[i] ushr 24 != 255) mask[i] = false
    }
    if (mask.any { it } && EsrganTexture.restore(model, pixels, mask, width, check, edit.strength)) {
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
    }
}
