package com.aiatelier.android

import android.graphics.Rect
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.ui.res.stringResource
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

internal enum class TextureMode(val label: Int, val model: LocalModel) {
    DETAIL(R.string.texture_detail, LocalModel.ESRGAN),
    SAMPLE(R.string.texture_sample, LocalModel.LAMA),
}

internal fun texturePattern(
    prepared: PreparedRemoval, sample: Rect,
    read: (PixelAxis, PixelAxis) -> PixelRegion, check: () -> Unit,
): BackgroundPattern {
    val width = sample.width()
    val height = sample.height()
    if (width < 12 || height < 12) throw InvalidPattern(PatternIssue.TOO_SMALL)
    if (width.toLong() * height > removalPixelLimit()) throw RemovalAreaLimit()
    val overlap = Rect(prepared.bounds)
    if (overlap.intersect(sample)) {
        for (y in overlap.top until overlap.bottom) {
            check()
            val row = (y - prepared.bounds.top) * prepared.bounds.width()
            for (x in overlap.left until overlap.right) {
                if (prepared.mask[row + x - prepared.bounds.left]) throw InvalidPattern(PatternIssue.OVERLAP)
            }
        }
    }
    val pixels = IntArray(width * height)
    val bitmap = read(PixelAxis(sample.left, 0, width), PixelAxis(sample.top, 0, height)).bitmap
    try {
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
    } finally {
        bitmap.recycle()
    }
    val pattern = analyzeBackgroundPattern(pixels, BooleanArray(pixels.size), width,
        DonorBounds(0, 0, width, height), check)
    val left = sample.left - prepared.bounds.left
    val top = sample.top - prepared.bounds.top
    return pattern.copy(donor = DonorBounds(left, top, left + width, top + height))
}

internal fun featherTexturePatch(
    pixels: IntArray, original: IntArray, mask: BooleanArray, width: Int, check: () -> Unit,
) {
    val height = pixels.size / width
    for (y in 0 until height) {
        check()
        for (x in 0 until width) {
            val index = y * width + x
            if (!mask[index]) continue
            var alpha = 1f
            for (distance in 1..4) {
                val bounds = x - distance >= 0 && x + distance < width &&
                    y - distance >= 0 && y + distance < height
                if (bounds && mask[index - distance] && mask[index + distance] &&
                    mask[index - distance * width] && mask[index + distance * width]) continue
                alpha = distance / 5f
                break
            }
            if (alpha == 1f) continue
            val from = original[index]
            val to = pixels[index]
            fun channel(shift: Int): Int {
                val before = from ushr shift and 255
                val after = to ushr shift and 255
                return (before + (after - before) * alpha).roundToInt() shl shift
            }
            pixels[index] = (from and 0xff000000.toInt()) or channel(16) or channel(8) or channel(0)
        }
    }
}

@Composable
internal fun TextureControls(
    studio: StudioViewModel, mode: TextureMode, selectMode: (TextureMode) -> Unit,
    strength: Float, setStrength: (Float) -> Unit,
    choosingSample: Boolean, hasSample: Boolean, toggleSample: () -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (option in TextureMode.entries) {
            FilterChip(selected = mode == option, onClick = { selectMode(option) },
                label = { Text(stringResource(option.label)) })
        }
    }
    if (mode == TextureMode.DETAIL) {
        Control(R.string.texture_strength, strength, 0.1f..1f, setStrength)
    } else {
        AtelierAction(ActionIcon.Pattern, R.string.texture_choose_sample, selected = choosingSample,
            onClick = toggleSample)
        Text(stringResource(when {
            choosingSample -> R.string.texture_draw_sample
            hasSample -> R.string.texture_sample_selected
            else -> R.string.texture_sample_hint
        }), style = MaterialTheme.typography.bodySmall)
    }
    if (!studio.modelStatus(mode.model).ready) ModelControls(studio, mode.model)
}
