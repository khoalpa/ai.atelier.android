package com.aiatelier.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import kotlin.math.ceil
import kotlin.math.floor

internal class EmptySelection : Exception()
internal class RemovalAreaLimit : Exception()
internal data class DonorBounds(val left: Int, val top: Int, val right: Int, val bottom: Int)

internal data class DonorArea(val left: Float, val top: Float, val right: Float, val bottom: Float) :
    java.io.Serializable {
    fun pixels(width: Int, height: Int) = Rect(
        floor(left * width).toInt(), floor(top * height).toInt(),
        ceil(right * width).toInt(), ceil(bottom * height).toInt(),
    )

    fun toJson() = org.json.JSONArray(listOf(left, top, right, bottom))

    companion object {
        fun fromJson(row: org.json.JSONArray?) = row?.let {
            runCatching {
                val area = DonorArea(it.getDouble(0).toFloat(), it.getDouble(1).toFloat(),
                    it.getDouble(2).toFloat(), it.getDouble(3).toFloat())
                area.takeIf { value ->
                    value.left in 0f..1f && value.top in 0f..1f &&
                        value.right in 0f..1f && value.bottom in 0f..1f &&
                        value.left < value.right && value.top < value.bottom
                }
            }.getOrNull()
        }
    }
}

internal enum class RemovalMethod(val label: Int) {
    PATCHES(R.string.removal_method_patches),
    COLOR_FILL(R.string.removal_method_color),
    LAMA(R.string.removal_method_lama),
    LAMA_ADAPTIVE(R.string.removal_method_lama_adaptive),
    LAMA_TEXTURE(R.string.removal_method_lama_texture),
    LAMA_ADAPTIVE_TEXTURE(R.string.removal_method_lama_adaptive_texture),
    LAMA_ESRGAN(R.string.removal_method_lama_esrgan),
    LAMA_ADAPTIVE_ESRGAN(R.string.removal_method_lama_adaptive_esrgan),
    LAMA_PATTERN(R.string.removal_method_lama_pattern),
    ESRGAN_DETAIL(R.string.texture_detail),
    UNRECORDED(R.string.removal_method_unknown);

    companion object {
        fun fromStored(value: String) = entries.firstOrNull { it.name == value }
    }
}

internal class RemovalPatch(
    val bounds: Rect, val pixels: IntArray, val mask: BooleanArray, val method: RemovalMethod, val textureMs: Long?,
)

internal class PreparedRemoval(
    val bounds: Rect, val pixels: IntArray, val mask: BooleanArray,
    val donor: DonorBounds?, val donorClipped: Boolean,
) {
    fun pattern(check: () -> Unit): BackgroundPattern {
        val sample = donor ?: throw InvalidPattern(PatternIssue.TOO_SMALL)
        if (donorClipped) throw InvalidPattern(PatternIssue.OUTSIDE_CROP)
        return analyzeBackgroundPattern(pixels, mask, bounds.width(), sample, check)
    }
}

internal fun prepareRemoval(
    geometry: MaskGeometry, strokes: List<MaskStroke>,
    read: (PixelAxis, PixelAxis) -> PixelRegion, donor: DonorArea?,
    context: LamaContext, check: () -> Unit,
): PreparedRemoval {
    val adaptive = context != LamaContext.STANDARD
    val bounds = Rect()
    for (stroke in strokes) {
        if (stroke.erase) continue
        // Include enough unpainted background to find donors beyond the mask boundary.
        val radius = (if (stroke.fill) 0f else stroke.diameter / 2f) + if (adaptive) 1 else 112
        for (point in stroke.points) {
            val p = geometry.toEdited(point)
            bounds.union(floor(p.x - radius).toInt(), floor(p.y - radius).toInt(),
                ceil(p.x + radius).toInt(), ceil(p.y + radius).toInt())
        }
        check()
    }
    if (!bounds.intersect(0, 0, geometry.width, geometry.height)) throw EmptySelection()
    val donorRect = donor?.pixels(geometry.width, geometry.height)
    val initialMask = rasterizeMask(bounds, geometry, strokes, check)
    val mask = if (adaptive) {
        val initialWidth = bounds.width()
        var left = initialWidth
        var top = bounds.height()
        var right = 0
        var bottom = 0
        for (index in initialMask.indices) {
            if (index % 8192 == 0) check()
            if (!initialMask[index]) continue
            val x = index % initialWidth
            val y = index / initialWidth
            left = minOf(left, x)
            top = minOf(top, y)
            right = maxOf(right, x + 1)
            bottom = maxOf(bottom, y + 1)
        }
        if (right == 0) throw EmptySelection()
        val crop = adaptiveLamaCrop(
            CropBounds(left + bounds.left, top + bounds.top, right + bounds.left, bottom + bounds.top),
            geometry.width, geometry.height, wide = context == LamaContext.HIGH,
        ).let { crop -> Rect(crop.left, crop.top, crop.right, crop.bottom) }
        val count = maskPixelCount(crop.width(), crop.height())
        val croppedMask = BooleanArray(count)
        val cropWidth = crop.right - crop.left
        for (y in top until bottom) {
            check()
            val source = y * initialWidth + left
            val target = (y + bounds.top - crop.top) * cropWidth + left + bounds.left - crop.left
            initialMask.copyInto(croppedMask, target, source, source + right - left)
        }
        bounds.set(crop.left, crop.top, crop.right, crop.bottom)
        croppedMask
    } else initialMask
    if (mask.none { it }) throw EmptySelection()
    val width = bounds.width()
    val height = bounds.height()
    val pixels = IntArray(mask.size)
    val input = read(PixelAxis(bounds.left, 0, width), PixelAxis(bounds.top, 0, height)).bitmap
    try {
        input.getPixels(pixels, 0, width, 0, 0, width, height)
    } finally {
        input.recycle()
    }
    val allowed = donorRect?.let {
        DonorBounds((it.left - bounds.left).coerceIn(0, width), (it.top - bounds.top).coerceIn(0, height),
            (it.right - bounds.left).coerceIn(0, width), (it.bottom - bounds.top).coerceIn(0, height))
    }
    val clipped = donorRect != null && !bounds.contains(donorRect)
    return PreparedRemoval(bounds, pixels, mask, allowed, clipped)
}

internal fun removalPatch(
    geometry: MaskGeometry, strokes: List<MaskStroke>,
    read: (PixelAxis, PixelAxis) -> PixelRegion, donor: DonorArea?, model: java.io.File,
    context: LamaContext, texture: Boolean, textureModel: java.io.File?, connectPattern: Boolean,
    detailStrength: Float? = null, check: () -> Unit,
): RemovalPatch {
    val prepared = prepareRemoval(geometry, strokes, read, donor, context, check)
    val bounds = prepared.bounds
    val width = bounds.width()
    val pixels = prepared.pixels
    val mask = prepared.mask
    val allowed = prepared.donor
    val adaptive = context != LamaContext.STANDARD
    if (detailStrength != null) {
        EsrganTexture.restore(model, pixels, mask, width, check, detailStrength = detailStrength)
        return RemovalPatch(bounds, pixels, mask, RemovalMethod.ESRGAN_DETAIL, null)
    }
    val sampledTexture = texture && connectPattern
    val pattern = when {
        sampledTexture -> texturePattern(prepared, checkNotNull(donor).pixels(geometry.width, geometry.height), read, check)
        connectPattern -> prepared.pattern(check)
        else -> null
    }
    val original = if (sampledTexture) pixels.copyOf() else null
    var textureMs: Long? = null
    val method = run {
        if (mask.all { it }) throw RemovalAreaLimit()
        LamaInpainting.fill(model, pixels, mask, width, check)
        val applied = if (texture || connectPattern) {
            val start = android.os.SystemClock.elapsedRealtime()
            val restored = when {
                pattern != null -> continueBackgroundPattern(pixels, mask, width, pattern, check)
                textureModel != null -> EsrganTexture.restore(textureModel, pixels, mask, width, check)
                else -> restoreLamaTexture(pixels, mask, width, allowed, check)
            }
            if (!restored && sampledTexture) throw InvalidPattern(PatternIssue.NO_MATCH)
            restored.also {
                textureMs = android.os.SystemClock.elapsedRealtime() - start
            }
        } else false
        when {
            applied && connectPattern -> RemovalMethod.LAMA_PATTERN
            applied && textureModel != null && adaptive -> RemovalMethod.LAMA_ADAPTIVE_ESRGAN
            applied && textureModel != null -> RemovalMethod.LAMA_ESRGAN
            applied && adaptive -> RemovalMethod.LAMA_ADAPTIVE_TEXTURE
            applied -> RemovalMethod.LAMA_TEXTURE
            adaptive -> RemovalMethod.LAMA_ADAPTIVE
            else -> RemovalMethod.LAMA
        }
    }
    if (original != null) featherTexturePatch(pixels, original, mask, width, check)
    return RemovalPatch(bounds, pixels, mask, method, textureMs)
}

internal fun rasterizeMask(
    bounds: Rect, geometry: MaskGeometry, strokes: List<MaskStroke>, check: () -> Unit,
): BooleanArray {
    val width = bounds.width()
    val height = bounds.height()
    val pixels = IntArray(maskPixelCount(width, height))
    val raster = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    try {
        val canvas = Canvas(raster)
        canvas.translate(-bounds.left.toFloat(), -bounds.top.toFloat())
        val paint = Paint().apply { strokeCap = Paint.Cap.ROUND }
        val clear = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        for (stroke in strokes) {
            val first = stroke.points.firstOrNull() ?: continue
            paint.xfermode = if (stroke.erase) clear else null
            paint.strokeWidth = stroke.diameter
            var previous = geometry.toEdited(first)
            if (stroke.fill) {
                val path = android.graphics.Path().apply {
                    moveTo(previous.x, previous.y)
                    for (point in stroke.points.drop(1)) {
                        val next = geometry.toEdited(point)
                        lineTo(next.x, next.y)
                    }
                    close()
                }
                canvas.drawPath(path, paint)
                check()
                continue
            }
            canvas.drawCircle(previous.x, previous.y, stroke.diameter / 2f, paint)
            for (point in stroke.points.drop(1)) {
                val next = geometry.toEdited(point)
                canvas.drawLine(previous.x, previous.y, next.x, next.y, paint)
                previous = next
            }
            check()
        }
        raster.getPixels(pixels, 0, width, 0, 0, width, height)
        return BooleanArray(pixels.size) { pixels[it] ushr 24 != 0 }
    } finally {
        raster.recycle()
    }
}

internal fun removalPixelLimit() = minOf(2_000_000L, Runtime.getRuntime().maxMemory() / 64)

private fun maskPixelCount(width: Int, height: Int): Int {
    val count = width.toLong() * height
    if (count > removalPixelLimit()) throw RemovalAreaLimit()
    return count.toInt()
}
