package com.aiatelier.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

internal data class OfflineResult(val original: Bitmap, val enhanced: Bitmap, val file: java.io.File, val width: Int, val height: Int)

@Composable
internal fun OfflineScreen(studio: StudioViewModel, draft: Draft?, onApply: () -> Unit) {
    val result = studio.offlineResult
    var original by remember(result) { mutableStateOf(false) }
    var pixelMode by remember(result) { mutableStateOf(false) }
    var anchor by remember(result) { mutableStateOf(Offset(0.5f, 0.5f)) }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (result != null) {
            val label = stringResource(if (original) R.string.original else R.string.edited)
            val viewport = Modifier.fillMaxWidth().weight(1f)
            if (pixelMode) {
                val decoded by produceState<PixelDecode>(PixelDecode.Loading, result.file) {
                    val bitmap = withContext(Dispatchers.IO) {
                        try {
                            BitmapFactory.decodeFile(result.file.path)
                        } catch (_: OutOfMemoryError) {
                            null
                        }
                    }
                    value = if (bitmap == null) PixelDecode.Failed else PixelDecode.Ready(bitmap)
                }
                val bitmap = if (original) result.original else (decoded as? PixelDecode.Ready)?.bitmap
                if (bitmap != null) {
                    PixelImage(bitmap, label, anchor, { anchor = it }, viewport)
                } else {
                    Box(viewport, contentAlignment = androidx.compose.ui.Alignment.Center) {
                        if (decoded == PixelDecode.Failed) {
                            Text(stringResource(R.string.offline_zoom_unavailable))
                        } else {
                            CircularProgressIndicator()
                        }
                    }
                }
            } else {
                Image(
                    (if (original) result.original else result.enhanced).asImageBitmap(),
                    label, viewport, contentScale = ContentScale.Fit,
                )
            }
            ViewScale(pixelMode) { pixelMode = it }
            Text(stringResource(R.string.offline_dimensions, result.width, result.height))
            FlowActions(original, onToggle = { original = !original }, onApply = onApply)
        } else {
            Text(stringResource(if (draft == null) R.string.offline_choose_image else R.string.offline_description))
            studio.offlineProgress?.let { (done, total) ->
                Text(stringResource(R.string.offline_progress, done, total))
            }
            if (draft != null) Button(enabled = !studio.busy, onClick = { studio.enhanceOffline(draft) }) {
                Text(stringResource(R.string.ai_enhance))
            }
            if (studio.busy) TextButton(onClick = studio::cancelOffline) { Text(stringResource(R.string.cancel)) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlowActions(original: Boolean, onToggle: () -> Unit, onApply: () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = onToggle) {
            Text(stringResource(if (original) R.string.show_edited else R.string.show_original))
        }
        Button(onClick = onApply) { Text(stringResource(R.string.ai_apply_new)) }
    }
}

private sealed interface PixelDecode {
    data object Loading : PixelDecode
    data object Failed : PixelDecode
    data class Ready(val bitmap: Bitmap) : PixelDecode
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ViewScale(pixelMode: Boolean, select: (Boolean) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = !pixelMode, onClick = { select(false) }, label = {
            Text(stringResource(R.string.offline_fit))
        })
        FilterChip(selected = pixelMode, onClick = { select(true) }, label = {
            Text(stringResource(R.string.offline_actual_pixels))
        })
    }
}

@Composable
private fun PixelImage(
    bitmap: Bitmap, label: String, anchor: Offset, move: (Offset) -> Unit, modifier: Modifier,
) {
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    val currentAnchor by rememberUpdatedState(anchor)
    val currentMove by rememberUpdatedState(move)
    Canvas(modifier.semantics { contentDescription = label }.pointerInput(bitmap) {
        detectDragGestures { change, amount ->
            change.consume()
            val x = pixelAxis(bitmap.width, size.width, currentAnchor.x)
            val y = pixelAxis(bitmap.height, size.height, currentAnchor.y)
            currentMove(Offset(
                if (size.width < bitmap.width) ((x.source + x.length / 2f - amount.x) / bitmap.width)
                    .coerceIn(x.length / (2f * bitmap.width), 1f - x.length / (2f * bitmap.width))
                else currentAnchor.x,
                if (size.height < bitmap.height) ((y.source + y.length / 2f - amount.y) / bitmap.height)
                    .coerceIn(y.length / (2f * bitmap.height), 1f - y.length / (2f * bitmap.height))
                else currentAnchor.y,
            ))
        }
    }) {
        val x = pixelAxis(bitmap.width, size.width.toInt(), anchor.x)
        val y = pixelAxis(bitmap.height, size.height.toInt(), anchor.y)
        if (x.length > 0 && y.length > 0) {
            val crop = IntSize(x.length, y.length)
            drawImage(image, IntOffset(x.source, y.source), crop, IntOffset(x.destination, y.destination),
                crop, filterQuality = FilterQuality.None)
        }
    }
}
