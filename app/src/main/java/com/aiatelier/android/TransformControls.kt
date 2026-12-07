package com.aiatelier.android

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
internal fun TransformControls(edits: Edits, showTrim: Boolean, toggleTrim: () -> Unit, change: (Edits) -> Unit) {
    var input by remember { mutableStateOf<String?>(null) }
    val locale = LocalConfiguration.current.locales[0]
    val angleLabel = String.format(locale, "%.1f°", edits.straighten)
    Row {
        AtelierAction(ActionIcon.Rotate, R.string.transform_left) { change(edits.rotate(false)) }
        AtelierAction(ActionIcon.RotateRight, R.string.transform_right) { change(edits.rotate(true)) }
        AtelierAction(ActionIcon.Flip, R.string.transform_horizontal) { change(edits.mirror()) }
        AtelierAction(ActionIcon.FlipVertical, R.string.transform_vertical) { change(edits.flipVertical()) }
        if (edits.straighten != 0f && !edits.keepCorners) {
            AtelierAction(ActionIcon.Eye, R.string.transform_preview_trim, selected = showTrim, onClick = toggleTrim)
        }
    }
    Text(stringResource(R.string.transform_straighten), style = MaterialTheme.typography.labelMedium)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Slider(
            value = edits.straighten,
            onValueChange = { change(edits.copy(straighten = normalizeAngle(it))) },
            valueRange = -45f..45f,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = { input = angleLabel.dropLast(1) }) { Text(angleLabel) }
    }
    if (edits.straighten != 0f) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!edits.keepCorners, { change(edits.copy(keepCorners = false)) },
                label = { Text(stringResource(R.string.transform_trim)) })
            FilterChip(edits.keepCorners, { change(edits.copy(keepCorners = true)) },
                label = { Text(stringResource(R.string.transform_keep)) })
        }
    }
    input?.let { value ->
        val angle = value.trim().replace(',', '.').toFloatOrNull()?.takeIf { it in -45f..45f }
        AlertDialog(
            onDismissRequest = { input = null },
            title = { Text(stringResource(R.string.transform_straighten)) },
            text = {
                OutlinedTextField(value, { input = it }, singleLine = true,
                    label = { Text(stringResource(R.string.transform_angle_range)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text))
            },
            confirmButton = {
                AtelierAction(ActionIcon.Check, R.string.apply_edit, enabled = angle != null) {
                    angle?.let { change(edits.copy(straighten = normalizeAngle(it))) }
                    input = null
                }
            },
            dismissButton = { AtelierAction(ActionIcon.Close, R.string.cancel) { input = null } },
        )
    }
}

private fun normalizeAngle(value: Float) = (value * 10f).roundToInt() / 10f

@Composable
internal fun StraightenGrid(photoWidth: Int, photoHeight: Int, trim: StraightenFrame?) {
    Canvas(Modifier.fillMaxSize()) {
        val scale = minOf(size.width / photoWidth, size.height / photoHeight)
        val width = (trim?.width ?: photoWidth) * scale
        val height = (trim?.height ?: photoHeight) * scale
        val left = (size.width - width) / 2f
        val top = (size.height - height) / 2f
        if (trim != null) {
            val dx = (photoWidth * scale - width) / 2f
            val dy = (photoHeight * scale - height) / 2f
            val shade = Color.Black.copy(alpha = .65f)
            drawRect(shade, Offset(left - dx, top - dy), Size(width + 2 * dx, dy))
            drawRect(shade, Offset(left - dx, top + height), Size(width + 2 * dx, dy))
            drawRect(shade, Offset(left - dx, top), Size(dx, height))
            drawRect(shade, Offset(left + width, top), Size(dx, height))
        }
        for (division in 1..2) {
            val x = left + width * division / 3f
            val y = top + height * division / 3f
            for (color in listOf(Color.Black.copy(alpha = .65f), Color.White.copy(alpha = .8f))) {
                val stroke = if (color.red == 0f) 2.dp.toPx() else 1.dp.toPx()
                drawLine(color, Offset(x, top), Offset(x, top + height), stroke)
                drawLine(color, Offset(left, y), Offset(left + width, y), stroke)
            }
        }
    }
}
