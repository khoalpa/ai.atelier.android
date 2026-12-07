package com.aiatelier.android

import android.graphics.Matrix
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.roundToInt

internal class ImageTransform(
    sourceWidth: Int, sourceHeight: Int, edits: Edits,
    exifRotation: Int = 0, exifFlip: Boolean = false,
) {
    val matrix = Matrix().apply {
        if (exifFlip) postScale(-1f, 1f)
        postRotate((exifRotation + edits.rotation).toFloat())
        if (edits.flip) postScale(-1f, 1f)
    }
    private val bounds = RectF(0f, 0f, sourceWidth.toFloat(), sourceHeight.toFloat())
        .also { matrix.mapRect(it) }
    private val crop = edits.crop(bounds.width().roundToInt(), bounds.height().roundToInt())
    val width: Int
    val height: Int
    val contentPath: Path?

    init {
        matrix.postTranslate(-bounds.left - crop.x, -bounds.top - crop.y)
        if (edits.straighten == 0f) {
            width = crop.width
            height = crop.height
            contentPath = null
        } else {
            val frame = StraightenFrame(crop.width, crop.height, edits.straighten, edits.keepCorners)
            width = frame.width
            height = frame.height
            val straighten = Matrix().apply {
                postTranslate(-crop.width / 2f, -crop.height / 2f)
                postRotate(edits.straighten)
                postTranslate(width / 2f, height / 2f)
            }
            matrix.postConcat(straighten)
            contentPath = Path().apply {
                addRect(0f, 0f, crop.width.toFloat(), crop.height.toFloat(), Path.Direction.CW)
                transform(straighten)
            }
        }
    }
}
