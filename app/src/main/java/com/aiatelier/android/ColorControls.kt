package com.aiatelier.android

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

private enum class ColorGroup(@param:StringRes val title: Int) {
    Light(R.string.color_light), Color(R.string.color_chroma),
}

@Composable
internal fun ColorControls(edits: Edits, onChange: (Edits) -> Unit) {
    var group by remember { mutableStateOf(ColorGroup.Light) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ColorGroup.entries.forEach { option ->
            FilterChip(selected = option == group, onClick = { group = option },
                label = { Text(stringResource(option.title)) })
        }
    }
    when (group) {
        ColorGroup.Light -> {
            ColorSlider(R.string.brightness, edits.brightness, -0.5f..0.5f) {
                onChange(edits.copy(brightness = it))
            }
            ColorSlider(R.string.contrast, edits.contrast, -0.9f..1f) {
                onChange(edits.copy(contrast = it))
            }
        }
        ColorGroup.Color -> ColorSlider(R.string.saturation, edits.saturation, -1f..1f) {
            onChange(edits.copy(saturation = it))
        }
    }
}

@Composable
private fun ColorSlider(@StringRes label: Int, value: Float, range: ClosedFloatingPointRange<Float>,
                        onChange: (Float) -> Unit) {
    val title = stringResource(label)
    val amount = (value * 100).roundToInt()
    val displayAmount = if (amount > 0) "+$amount" else amount.toString()
    val reset = stringResource(R.string.color_reset_value, title)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = { onChange(0f) }, enabled = value != 0f,
            modifier = Modifier.semantics { contentDescription = reset }) {
            Text(displayAmount)
        }
    }
    Box(Modifier.fillMaxWidth()) {
        Slider(value, onChange, valueRange = range,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = title })
        val zero = -range.start / (range.endInclusive - range.start)
        Box(Modifier.matchParentSize().padding(horizontal = 10.dp)) {
            Box(Modifier.align(BiasAlignment(2 * zero - 1, 0.65f)).size(2.dp, 6.dp)
                .background(MaterialTheme.colorScheme.onSurfaceVariant))
        }
    }
}

@Composable
internal fun ColorCompare(before: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    val label = stringResource(if (before) R.string.compare_after else R.string.compare_before)
    val currentChange by rememberUpdatedState(onChange)
    val hold = if (enabled) Modifier.pointerInput(Unit) {
        detectTapGestures(onPress = {
            currentChange(true)
            try {
                tryAwaitRelease()
            } finally {
                currentChange(false)
            }
        })
    }.semantics {
        role = Role.Button
        contentDescription = label
        onClick { currentChange(!before); true }
    } else Modifier
    Box(Modifier.size(48.dp).then(hold), contentAlignment = Alignment.Center) {
        val colors = MaterialTheme.colorScheme
        Box(Modifier.size(40.dp).background(
            if (before) colors.primaryContainer else androidx.compose.ui.graphics.Color.Transparent,
            CircleShape,
        ), contentAlignment = Alignment.Center) {
            Icon(ActionIcon.Compare.vector, null, tint = if (enabled) colors.onSurfaceVariant
                else colors.onSurface.copy(alpha = 0.38f))
        }
    }
}
