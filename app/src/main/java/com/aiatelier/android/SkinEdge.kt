package com.aiatelier.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import androidx.compose.ui.geometry.Offset
import java.io.File

internal data class SkinEdgeEdit(val strength: Float, val strokes: List<MaskStroke>)

// U²-Net provides the subject silhouette. Color only filters suggestions near that silhouette.
internal fun suggestSkinEdgeStrokes(mask: CropSubject.Mask, geometry: MaskGeometry): List<MaskStroke> {
    val peak = mask.scores.max()
    if (!peak.isFinite() || peak < 0.2f || peak - mask.scores.min() < 0.1f) return emptyList()
    val threshold = maxOf(0.2f, peak * 0.5f)
    val side = mask.side
    val diameter = maxOf(6f, minOf(geometry.width, geometry.height) * 0.012f)
    return buildList {
        for (y in 2 until side - 2 step 2) {
            for (x in 2 until side - 2 step 2) {
                val index = y * side + x
                if (mask.scores[index] < threshold || !possibleSkin(mask.pixels[index])) continue
                val nearBoundary = mask.scores[index - 2] < threshold || mask.scores[index + 2] < threshold ||
                    mask.scores[index - 2 * side] < threshold || mask.scores[index + 2 * side] < threshold
                if (!nearBoundary) continue
                val point = Offset((x + 0.5f) * geometry.width / side, (y + 0.5f) * geometry.height / side)
                add(MaskStroke(diameter, false, listOf(geometry.toSource(point))))
            }
        }
    }
}

private fun possibleSkin(pixel: Int): Boolean {
    val red = pixel shr 16 and 255
    val green = pixel shr 8 and 255
    val blue = pixel and 255
    val cb = 128f - 0.169f * red - 0.331f * green + 0.5f * blue
    val cr = 128f + 0.5f * red - 0.419f * green - 0.081f * blue
    return pixel ushr 24 == 255 && cb in 76f..133f && cr in 131f..177f
}

internal fun applySkinEdgeInBands(
    bitmap: Bitmap, geometry: MaskGeometry, edit: SkinEdgeEdit, model: File, check: () -> Unit,
) {
    val width = bitmap.width
    val height = bitmap.height
    val maxPixels = minOf(2_000_000L, Runtime.getRuntime().maxMemory() / 64)
    if (width.toLong() * height <= maxPixels) {
        applySkinEdge(bitmap, 0, 0, geometry, edit, model, check)
        return
    }
    val context = EsrganTexture.DETAIL_CONTEXT
    val rows = (maxPixels / width).toInt() - 2 * context
    if (rows < context) throw RemovalAreaLimit()
    val originalOverlap = IntArray(width * context)
    val corePixels = IntArray(width * minOf(rows, height))
    for (top in 0 until height step rows) {
        check()
        val bottom = minOf(top + rows, height)
        val paddedTop = maxOf(0, top - context)
        val paddedBottom = minOf(height, bottom + context)
        val band = Bitmap.createBitmap(width, paddedBottom - paddedTop, Bitmap.Config.ARGB_8888)
        try {
            val source = Rect(0, paddedTop, width, paddedBottom)
            Canvas(band).drawBitmap(bitmap, source, Rect(0, 0, width, band.height), null)
            if (top > 0) band.setPixels(originalOverlap, 0, width, 0, 0, width, context)
            if (bottom < height) bitmap.getPixels(originalOverlap, 0, width, 0, bottom - context, width, context)
            applySkinEdge(band, 0, paddedTop, geometry, edit, model, check)
            band.getPixels(corePixels, 0, width, 0, top - paddedTop, width, bottom - top)
            bitmap.setPixels(corePixels, 0, width, 0, top, width, bottom - top)
        } finally {
            band.recycle()
        }
    }
}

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
