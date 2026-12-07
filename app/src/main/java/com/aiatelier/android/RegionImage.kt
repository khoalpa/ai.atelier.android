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
import kotlin.math.ceil
import kotlin.math.floor

internal data class PixelRegion(val bitmap: Bitmap, val x: Int, val y: Int)

internal class RegionImage(private val file: File, private val edits: Edits, correctExif: Boolean = true,
    private val skinEdgeModel: File? = null,
) {
    private val options = BitmapFactory.Options().apply {
        inJustDecodeBounds = true
        BitmapFactory.decodeFile(file.path, this)
        if (outWidth <= 0 || outHeight <= 0) throw IOException("Unsupported image")
    }
    private val exif = if (correctExif) runCatching { ExifInterface(file) }.getOrNull() else null
    private val layout = ImageTransform(options.outWidth, options.outHeight, edits,
        exif?.rotationDegrees ?: 0, exif?.isFlipped == true)
    private val transform = layout.matrix
    private val paint = editPaint(edits)
    private val geometry by lazy {
        val sideways = (exif?.rotationDegrees ?: 0) % 180 != 0
        MaskGeometry(if (sideways) options.outHeight else options.outWidth,
            if (sideways) options.outWidth else options.outHeight, edits)
    }
    val width = layout.width
    val height = layout.height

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
        val padding = edits.skinEdges.size * EsrganTexture.DETAIL_CONTEXT
        val left = (x.source - padding).coerceAtLeast(0)
        val top = (y.source - padding).coerceAtLeast(0)
        val right = (x.source + x.length + padding).coerceAtMost(width)
        val bottom = (y.source + y.length + padding).coerceAtMost(height)
        val padded = read(decoder, PixelAxis(left, 0, right - left), PixelAxis(top, 0, bottom - top)).bitmap
        var result: Bitmap? = null
        try {
            val model = skinEdgeModel ?: throw MissingModel()
            for (effect in edits.skinEdges) applySkinEdge(padded, left, top, geometry, effect, model) {}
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
            floor(visible.left - 1).toInt().coerceIn(0, options.outWidth),
            floor(visible.top - 1).toInt().coerceIn(0, options.outHeight),
            ceil(visible.right + 1).toInt().coerceIn(0, options.outWidth),
            ceil(visible.bottom + 1).toInt().coerceIn(0, options.outHeight),
        )
        if (region.isEmpty) {
            return PixelRegion(Bitmap.createBitmap(x.length, y.length, Bitmap.Config.ARGB_8888),
                x.destination, y.destination)
        }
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
            val canvas = Canvas(output)
            layout.contentPath?.let { path ->
                canvas.clipPath(android.graphics.Path(path).apply { offset(-x.source.toFloat(), -y.source.toFloat()) })
            }
            canvas.drawBitmap(raw, local, paint)
            if (edits.localColors.isNotEmpty()) {
                applyLocalColors(output, x.source, y.source, geometry, edits.localColors)
            }
            return PixelRegion(output, x.destination, y.destination)
        } finally {
            raw.recycle()
        }
    }
}

