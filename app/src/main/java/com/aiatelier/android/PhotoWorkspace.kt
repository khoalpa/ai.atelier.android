package com.aiatelier.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.annotation.StringRes
import kotlin.math.roundToInt

internal data class PhotoZoomTarget(
    val size: IntSize,
    val anchor: Offset,
    val moveAnchor: (Offset) -> Unit,
)

@Composable
internal fun LabeledPhotoAction(@StringRes label: Int, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = enabled) {
        Text(stringResource(label), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun EditorToolButton(
    icon: ActionIcon, @StringRes label: Int, width: Dp, enabled: Boolean, onClick: () -> Unit,
) {
    TextButton(onClick = onClick, enabled = enabled, modifier = Modifier.width(width).heightIn(min = 64.dp),
        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon.vector, contentDescription = null, Modifier.size(22.dp))
            Text(stringResource(label), style = MaterialTheme.typography.labelSmall,
                textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun EditorFileTitle(name: String, onClick: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .clickable(onClickLabel = stringResource(R.string.editor_file_info), onClick = onClick),
        contentAlignment = Alignment.CenterStart) {
        val measurer = rememberTextMeasurer()
        val style = MaterialTheme.typography.titleMedium
        val width = with(LocalDensity.current) { maxWidth.roundToPx() }
        val title = remember(name, width, style, measurer) {
            if (measurer.measure(name, style, maxLines = 1).size.width <= width) name
            else {
                val points = name.codePointCount(0, name.length)
                val dot = name.lastIndexOf('.')
                val extension = if (dot > 0 && name.length - dot in 2..8) name.substring(dot) else ""
                var shortened = "…$extension"
                val tail = maxOf(2, extension.codePointCount(0, extension.length))
                for (kept in (points - 1) downTo tail + 1) {
                    val suffix = maxOf(kept / 2, tail)
                    val left = name.offsetByCodePoints(0, kept - suffix)
                    val right = name.offsetByCodePoints(name.length, -suffix)
                    val candidate = name.substring(0, left) + "…" + name.substring(right)
                    if (measurer.measure(candidate, style, maxLines = 1).size.width <= width) {
                        shortened = candidate
                        break
                    }
                }
                shortened
            }
        }
        Text(title, Modifier.semantics { contentDescription = name }, style = style,
            maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun EditorFileInfo(studio: StudioViewModel, draft: Draft, close: () -> Unit) {
    val source by produceState<RegionImage?>(null, draft.id) {
        value = imageOrNull { studio.regionImage(draft, Edits()) }
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.editor_file_info)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(draftTitle(draft))
                source?.let { image ->
                    val output = MaskGeometry(image.width, image.height, draft.history.current)
                    Text(if (image.width == output.width && image.height == output.height) {
                        stringResource(R.string.pixel_dimensions, image.width, image.height)
                    } else {
                        stringResource(R.string.studio_dimensions, image.width, image.height, output.width, output.height)
                    })
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text(stringResource(android.R.string.ok)) } },
    )
}

@Composable
internal fun PhotoWorkspace(
    fullscreen: Boolean,
    setFullscreen: (Boolean) -> Unit,
    scale: PhotoScale,
    selectScale: (PhotoScale) -> Unit,
    image: @Composable (Modifier) -> Unit,
    showScale: Boolean = true,
    toolTitle: Int? = null,
    scrollKey: Any? = null,
    compare: @Composable RowScope.() -> Unit = {},
    footer: @Composable RowScope.() -> Unit = {},
    overview: (@Composable () -> Unit)? = null,
    zoomTarget: PhotoZoomTarget? = null,
    onPinchScale: (PhotoScale) -> Unit = selectScale,
    controls: @Composable ColumnScope.() -> Unit,
) {
    var toolsVisible by rememberSaveable { mutableStateOf(true) }
    var zoomPercent by remember { mutableStateOf<Int?>(null) }
    val currentTarget by rememberUpdatedState(zoomTarget)
    val currentScale by rememberUpdatedState(scale)
    val currentSelectScale by rememberUpdatedState(onPinchScale)
    BackHandler(fullscreen) { setFullscreen(false) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val panelHeight = (maxHeight * if (fullscreen) 0.34f else 0.42f)
            .coerceIn(120.dp, 290.dp).coerceAtMost(maxHeight * 0.65f)
        val overviewHeight = 160.dp
        val reservedHeight = if (overview != null) overviewHeight else panelHeight
        val scroll = key(scrollKey) { rememberScrollState() }
        val imageInsets = if (fullscreen) Modifier else Modifier.padding(horizontal = 12.dp)
            .padding(bottom = reservedHeight)
        val zoomGesture = if (zoomTarget == null) Modifier else Modifier.pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                var pinching = false
                var anchor = Offset.Zero
                var factor = 0f
                var minimum = 0f
                try {
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val pressed = event.changes.count { it.pressed }
                        val target = currentTarget
                        if (pressed >= 2 && target != null && size.width > 0 && size.height > 0) {
                            val fit = minOf(size.width.toFloat() / target.size.width,
                                size.height.toFloat() / target.size.height, PhotoScale.MAX_FACTOR)
                            if (!pinching) {
                                factor = currentScale.factor.takeIf { it > 0f } ?: fit
                                minimum = minOf(fit, factor)
                                anchor = target.anchor
                                pinching = true
                            }
                            val shared = event.changes.count { it.pressed && it.previousPressed }
                            if (shared >= 2) {
                                val previousFocus = event.calculateCentroid(useCurrent = false)
                                val focus = event.calculateCentroid()
                                val next = (factor * event.calculateZoom())
                                    .coerceIn(minimum, PhotoScale.MAX_FACTOR)
                                anchor = Offset(
                                    zoomAnchorOnAxis(target.size.width, size.width, anchor.x, factor, next,
                                        previousFocus.x, focus.x),
                                    zoomAnchorOnAxis(target.size.height, size.height, anchor.y, factor, next,
                                        previousFocus.y, focus.y),
                                )
                                factor = next
                                target.moveAnchor(anchor)
                                val nextScale = if (next == fit) PhotoScale.FIT else PhotoScale(next)
                                currentSelectScale(nextScale)
                            }
                            zoomPercent = (factor * 100f).roundToInt()
                        }
                        // Cancel any pending brush stroke and keep the remaining finger from starting one.
                        if (pinching) event.changes.forEach { it.consume() }
                    } while (event.changes.any { it.pressed })
                } finally {
                    zoomPercent = null
                }
            }
        }
        Box(Modifier.fillMaxSize().then(imageInsets).clipToBounds().background(ViewportColor).then(zoomGesture)) {
            image(Modifier.fillMaxSize())
            zoomPercent?.let { percent ->
                Surface(Modifier.align(Alignment.TopCenter).padding(12.dp), shape = MaterialTheme.shapes.small) {
                    Text(stringResource(R.string.photo_zoom_percent, percent), Modifier.padding(8.dp),
                        style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        if (!fullscreen || toolsVisible) {
            val panelInsets = if (fullscreen) Modifier.navigationBarsPadding() else Modifier

            Surface(Modifier.align(Alignment.BottomCenter).then(panelInsets), color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.fillMaxWidth().height(reservedHeight)) {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                        .widthIn(min = this@BoxWithConstraints.maxWidth), horizontalArrangement = Arrangement.Center) {
                        if (showScale) ViewScale(scale, selectScale)
                        compare()
                        if (!fullscreen) {
                            AtelierAction(ActionIcon.Fullscreen, R.string.photo_fullscreen) {
                                toolsVisible = true
                                setFullscreen(true)
                            }
                        }
                    }
                    if (overview != null) {
                        overview()
                    } else {
                        if (toolTitle != null) {
                            Text(stringResource(toolTitle), Modifier.padding(horizontal = 12.dp).semantics { heading() },
                                style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(scroll)
                            .padding(horizontal = 12.dp)) {
                            controls()
                        }
                        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                            horizontalArrangement = Arrangement.End, content = footer)
                    }
                }
            }
        }
        if (fullscreen) {
            Surface(Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(8.dp),
                shape = MaterialTheme.shapes.large) {
                Row {
                    AtelierAction(ActionIcon.Toolbar,
                        if (toolsVisible) R.string.photo_hide_tools else R.string.photo_show_tools,
                        selected = toolsVisible) { toolsVisible = !toolsVisible }
                    AtelierAction(ActionIcon.ExitFullscreen, R.string.photo_exit_fullscreen) {
                        setFullscreen(false)
                    }
                }
            }
        }
    }
}
