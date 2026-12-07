package com.aiatelier.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt

internal data class PixelRegion(val bitmap: Bitmap, val x: Int, val y: Int)

internal class RegionImage(private val file: File, private val edits: Edits, correctExif: Boolean = true) {
    private val options = BitmapFactory.Options().apply {
        inJustDecodeBounds = true
        BitmapFactory.decodeFile(file.path, this)
        if (outWidth <= 0 || outHeight <= 0) throw IOException("Unsupported image")
    }
    private val exif = if (correctExif) runCatching { ExifInterface(file) }.getOrNull() else null
    private val transform = Matrix().apply {
        if (exif?.isFlipped == true) postScale(-1f, 1f)
        postRotate((exif?.rotationDegrees ?: 0).toFloat() + edits.rotation)
        if (edits.flip) postScale(-1f, 1f)
    }
    private val bounds = RectF(0f, 0f, options.outWidth.toFloat(), options.outHeight.toFloat())
        .also { transform.mapRect(it) }
    private val crop = edits.crop(bounds.width().roundToInt(), bounds.height().roundToInt())
    private val paint = editPaint(edits)
    private val geometry by lazy {
        val sideways = (exif?.rotationDegrees ?: 0) % 180 != 0
        MaskGeometry(if (sideways) options.outHeight else options.outWidth,
            if (sideways) options.outWidth else options.outHeight, edits)
    }
    val width = crop.width
    val height = crop.height

    init {
        transform.postTranslate(-bounds.left - crop.x, -bounds.top - crop.y)
    }

    fun read(x: PixelAxis, y: PixelAxis): PixelRegion = withReader { it(x, y) }

    @Suppress("DEPRECATION")
    fun <T> withReader(block: ((PixelAxis, PixelAxis) -> PixelRegion) -> T): T {
        val decoder = BitmapRegionDecoder.newInstance(file.path, false)
            ?: throw IOException("Unable to open image region")
        try {
            return block { x, y ->
                if (edits.skinEdges.isEmpty()) read(decoder, x, y)
                else readSkinEdges(decoder, x, y)
            }
        } finally {
            decoder.recycle()
        }
    }

    private fun readSkinEdges(decoder: BitmapRegionDecoder, x: PixelAxis, y: PixelAxis): PixelRegion {
        val padding = edits.skinEdges.size
        val left = (x.source - padding).coerceAtLeast(0)
        val top = (y.source - padding).coerceAtLeast(0)
        val right = (x.source + x.length + padding).coerceAtMost(width)
        val bottom = (y.source + y.length + padding).coerceAtMost(height)
        val padded = read(decoder, PixelAxis(left, 0, right - left), PixelAxis(top, 0, bottom - top)).bitmap
        var result: Bitmap? = null
        try {
            for (effect in edits.skinEdges) applySkinEdge(padded, left, top, geometry, effect)
            return PixelRegion(
                Bitmap.createBitmap(padded, x.source - left, y.source - top, x.length, y.length)
                    .also { result = it },
                x.destination, y.destination,
            )
        } finally {
            if (result !== padded) padded.recycle()
        }
    }

    private fun read(decoder: BitmapRegionDecoder, x: PixelAxis, y: PixelAxis): PixelRegion {
        val visible = RectF(x.source.toFloat(), y.source.toFloat(),
            (x.source + x.length).toFloat(), (y.source + y.length).toFloat())
        val inverse = Matrix()
        check(transform.invert(inverse))
        inverse.mapRect(visible)
        val region = Rect(
            visible.left.roundToInt().coerceIn(0, options.outWidth),
            visible.top.roundToInt().coerceIn(0, options.outHeight),
            visible.right.roundToInt().coerceIn(0, options.outWidth),
            visible.bottom.roundToInt().coerceIn(0, options.outHeight),
        )
        val raw = decoder.decodeRegion(region, BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inPreferredColorSpace = android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB)
        }) ?: throw IOException("Unable to decode image region")
        try {
            val output = Bitmap.createBitmap(x.length, y.length, Bitmap.Config.ARGB_8888)
            val local = Matrix(transform).apply {
                preTranslate(region.left.toFloat(), region.top.toFloat())
                postTranslate(-x.source.toFloat(), -y.source.toFloat())
            }
            Canvas(output).drawBitmap(raw, local, paint)
            return PixelRegion(output, x.destination, y.destination)
        } finally {
            raw.recycle()
        }
    }
}

