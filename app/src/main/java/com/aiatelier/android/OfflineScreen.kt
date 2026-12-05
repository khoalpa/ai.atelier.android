package com.aiatelier.android

import android.graphics.Bitmap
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
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (result != null) {
            Image(
                (if (original) result.original else result.enhanced).asImageBitmap(),
                stringResource(if (original) R.string.original else R.string.edited),
                Modifier.fillMaxWidth().weight(1f),
                contentScale = ContentScale.Fit,
            )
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
