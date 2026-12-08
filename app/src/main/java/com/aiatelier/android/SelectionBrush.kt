package com.aiatelier.android

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntSize

internal data class MaskPoint(val x: Float, val y: Float)
internal data class MaskStroke(val diameter: Float, val erase: Boolean, val points: List<MaskPoint>, val fill: Boolean = false)

// Strokes are stored in EXIF-corrected source pixels, before Studio transforms.
internal class MaskGeometry(width: Int, height: Int, private val edits: Edits) {
    private val sourceWidth = width.toFloat()
    private val sourceHeight = height.toFloat()
    private val sideways = edits.rotation % 180 != 0
    private val rotatedWidth = if (sideways) height else width
    private val crop = edits.crop(rotatedWidth, if (sideways) width else height)
    private val frame = StraightenFrame(crop.width, crop.height, edits.straighten, edits.keepCorners)
    val width = frame.width
    val height = frame.height

    fun toEdited(point: MaskPoint): Offset {
        val (x, y) = point
        val rotated = when (edits.rotation) {
            90 -> Offset(sourceHeight - y, x)
            180 -> Offset(sourceWidth - x, sourceHeight - y)
            270 -> Offset(y, sourceWidth - x)
            else -> Offset(x, y)
        }
        val horizontal = if (edits.flip) rotatedWidth - rotated.x else rotated.x
        val adjusted = frame.toOutput(MaskPoint(horizontal - crop.x, rotated.y - crop.y))
        return Offset(adjusted.x, adjusted.y)
    }

    fun toSource(point: Offset): MaskPoint {
        val adjusted = frame.toInput(point.x, point.y)
        val horizontal = adjusted.x + crop.x
        val x = if (edits.flip) rotatedWidth - horizontal else horizontal
        val y = adjusted.y + crop.y
        return when (edits.rotation) {
            90 -> MaskPoint(y, sourceHeight - x)
            180 -> MaskPoint(sourceWidth - x, sourceHeight - y)
            270 -> MaskPoint(sourceWidth - y, x)
            else -> MaskPoint(x, y)
        }
    }
}

internal data class MaskWindow(val clip: Rect, val origin: Offset, val scaleX: Float, val scaleY: Float) {
    fun toImage(point: Offset) = Offset((point.x - origin.x) / scaleX, (point.y - origin.y) / scaleY)
    fun toScreen(point: Offset) = Offset(origin.x + point.x * scaleX, origin.y + point.y * scaleY)
}

internal fun fitMaskWindow(view: IntSize, preview: IntSize, geometry: MaskGeometry): MaskWindow {
    val scale = cappedPhotoFit(
        Size(preview.width.toFloat(), preview.height.toFloat()),
        Size(view.width.toFloat(), view.height.toFloat()),
        IntSize(geometry.width, geometry.height),
    )
    val width = preview.width * scale
    val height = preview.height * scale
    val origin = Offset((view.width - width) / 2f, (view.height - height) / 2f)
    return MaskWindow(Rect(origin.x, origin.y, origin.x + width, origin.y + height), origin,
        width / geometry.width, height / geometry.height)
}

@Composable
internal fun SelectionOverlay(
    geometry: MaskGeometry,
    strokes: List<MaskStroke>,
    visible: Boolean,
    draw: Boolean,
    erase: Boolean,
    diameter: Float,
    window: (IntSize) -> MaskWindow,
    lasso: Boolean = false,
    tap: ((MaskPoint) -> Unit)? = null,
    tint: Color = Color(0xFFFF527A),
    onStroke: (MaskStroke) -> Unit,
) {
    val currentWindow by rememberUpdatedState(window)
    val onTap by rememberUpdatedState(tap)
    val commit by rememberUpdatedState(onStroke)
    val points = remember { mutableStateListOf<MaskPoint>() }
    val input = if (draw) Modifier.pointerInput(geometry, erase, diameter, lasso, tap != null) {
        awaitEachGesture {
            val down = awaitFirstDown()
            val viewport = currentWindow(size)
            if (!viewport.clip.contains(down.position)) return@awaitEachGesture
            fun add(position: Offset) {
                val bounded = Offset(position.x.coerceIn(viewport.clip.left, viewport.clip.right),
                    position.y.coerceIn(viewport.clip.top, viewport.clip.bottom))
                val next = geometry.toSource(viewport.toImage(bounded))
                if (points.lastOrNull() != next) points.add(next)
            }
            down.consume()
            add(down.position)
            try {
                while (true) {
                    val event = awaitPointerEvent()
                    if (event.changes.count { it.pressed } > 1) break
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (change.isConsumed) break
                    add(change.position)
                    change.consume()
                    if (!change.pressed) {
                        if (onTap != null) {
                            if ((change.position - down.position).getDistance() <= viewConfiguration.touchSlop) {
                                onTap?.invoke(points.first())
                            }
                        } else if (!lasso || points.size >= 3) {
                            commit(MaskStroke(diameter, erase, points.toList(), fill = lasso))
                        }
                        break
                    }
                }
            } finally {
                points.clear()
            }
        }
    } else Modifier
    Canvas(Modifier.fillMaxSize().then(input).graphicsLayer {
        compositingStrategy = CompositingStrategy.Offscreen
        alpha = if (visible) 0.55f else 0f
    }) {
        if (!visible) return@Canvas
        val viewport = window(IntSize(size.width.toInt(), size.height.toInt()))
        clipRect(viewport.clip.left, viewport.clip.top, viewport.clip.right, viewport.clip.bottom) {
            fun paint(stroke: MaskStroke) {
                if (stroke.points.isEmpty()) return
                val width = stroke.diameter * minOf(viewport.scaleX, viewport.scaleY)
                val blend = if (stroke.erase) BlendMode.Clear else BlendMode.SrcOver
                val color = tint
                if (stroke.fill && stroke.points.size >= 3) {
                    val path = androidx.compose.ui.graphics.Path()
                    stroke.points.forEachIndexed { index, point ->
                        val p = viewport.toScreen(geometry.toEdited(point))
                        if (index == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
                    }
                    path.close()
                    drawPath(path, color, blendMode = blend)
                    return
                }
                var previous = viewport.toScreen(geometry.toEdited(stroke.points.first()))
                drawCircle(color, width / 2f, previous, blendMode = blend)
                for (point in stroke.points.drop(1)) {
                    val next = viewport.toScreen(geometry.toEdited(point))
                    drawLine(color, previous, next, width, StrokeCap.Round, blendMode = blend)
                    previous = next
                }
            }
            strokes.forEach(::paint)
            if (tap == null && points.isNotEmpty()) paint(MaskStroke(diameter, erase, points, fill = lasso))
        }
    }
}
