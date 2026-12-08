package com.aiatelier.android

import kotlin.math.abs
import kotlin.math.roundToInt

internal enum class PatternIssue(val label: Int) {
    NO_MATCH(R.string.texture_sample_no_match),
    TOO_SMALL(R.string.removal_pattern_small),
    OVERLAP(R.string.removal_pattern_overlap),
    TRANSPARENT(R.string.removal_pattern_transparent),
    NO_REPEAT(R.string.removal_pattern_no_repeat),
    OUTSIDE_CROP(R.string.removal_pattern_outside_crop),
}

internal class InvalidPattern(val issue: PatternIssue) : Exception()

internal data class BackgroundPattern(
    val donor: DonorBounds, val mean: Double, val periodX: Int, val periodY: Int, val tile: FloatArray,
)

/**
 * Continues a repeating, axis-aligned pattern at its original phase. The mean and
 * broad transitions from the inpainted background guide where it is safe to fill.
 */
internal fun analyzeBackgroundPattern(
    pixels: IntArray, mask: BooleanArray, width: Int, donor: DonorBounds, check: () -> Unit,
): BackgroundPattern {
    val sampleWidth = donor.right - donor.left
    val sampleHeight = donor.bottom - donor.top
    if (sampleWidth < 12 || sampleHeight < 12) throw InvalidPattern(PatternIssue.TOO_SMALL)

    val sample = IntArray(sampleWidth * sampleHeight)
    var sum = 0L
    var squares = 0L
    for (y in 0 until sampleHeight) {
        check()
        for (x in 0 until sampleWidth) {
            val position = (donor.top + y) * width + donor.left + x
            // The pattern needs a contiguous, intact sample.
            if (mask[position]) throw InvalidPattern(PatternIssue.OVERLAP)
            if (pixels[position] ushr 24 < 240) throw InvalidPattern(PatternIssue.TRANSPARENT)
            val value = intensity(pixels[position])
            sample[y * sampleWidth + x] = value
            sum += value
            squares += value * value
        }
    }
    val mean = sum.toDouble() / sample.size
    val variance = squares.toDouble() / sample.size - mean * mean
    if (variance < 9.0) throw InvalidPattern(PatternIssue.NO_REPEAT)

    fun period(horizontal: Boolean): Int? {
        val limit = minOf(48, (if (horizontal) sampleWidth else sampleHeight) / 3)
        val scores = DoubleArray(limit + 1) { Double.POSITIVE_INFINITY }
        // Sample bounded sets of rows and columns, while testing all plausible shifts.
        val yStep = maxOf(1, sampleHeight / 64)
        val xStep = maxOf(1, sampleWidth / 64)
        for (shift in 3..limit) {
            check()
            val dx = if (horizontal) shift else 0
            val dy = if (horizontal) 0 else shift
            var error = 0L
            var count = 0
            for (y in 0 until sampleHeight - dy step yStep) {
                for (x in 0 until sampleWidth - dx step xStep) {
                    val delta = sample[y * sampleWidth + x] - sample[(y + dy) * sampleWidth + x + dx]
                    error += delta * delta
                    count++
                }
            }
            scores[shift] = error.toDouble() / count
        }
        val best = scores.minOrNull() ?: return null
        if (best > variance * 0.32) return null
        // Prefer a fundamental period over a multiple. Reject smooth trends with
        // no worse neighboring shifts, including patterns that vary on one axis only.
        return (3 until limit).firstOrNull { shift ->
            scores[shift] <= best + variance * 0.06 &&
                scores[shift] + variance * 0.04 < scores[shift + 1] &&
                (shift == 3 || scores[shift] + variance * 0.04 < scores[shift - 1])
        }
    }
    val periodX = period(horizontal = true) ?: throw InvalidPattern(PatternIssue.NO_REPEAT)
    val periodY = period(horizontal = false) ?: throw InvalidPattern(PatternIssue.NO_REPEAT)
    val tile = FloatArray(periodX * periodY)
    val weights = IntArray(tile.size)
    for (y in 0 until sampleHeight) {
        check()
        for (x in 0 until sampleWidth) {
            val phase = (y % periodY) * periodX + x % periodX
            tile[phase] += sample[y * sampleWidth + x]
            weights[phase]++
        }
    }
    for (i in tile.indices) tile[i] = (tile[i] / weights[i] - mean).toFloat()
    return BackgroundPattern(donor, mean, periodX, periodY, tile)
}

internal fun continueBackgroundPattern(
    pixels: IntArray, mask: BooleanArray, width: Int, pattern: BackgroundPattern, check: () -> Unit,
): Boolean {
    val (donor, mean, periodX, periodY, tile) = pattern
    val height = pixels.size / width
    val changes = ByteArray(pixels.size)
    var changed = false
    for (y in 1 until height - 1) {
        check()
        for (x in 1 until width - 1) {
            val i = y * width + x
            if (!mask[i]) continue
            val color = pixels[i]
            val center = intensity(color)
            val west = intensity(pixels[i - 1])
            val east = intensity(pixels[i + 1])
            val north = intensity(pixels[i - width])
            val south = intensity(pixels[i + width])
            val localTone = (center * 4 + west + east + north + south) / 8f
            val edge = maxOf(abs(west - east), abs(north - south))
            val similarity = (1.0 - abs(localTone - mean) / 36).coerceIn(0.0, 1.0)
            val edgeWeight = (1f - edge / 32f).coerceIn(0f, 1f)
            val inner = mask[i - 1] && mask[i + 1] && mask[i - width] && mask[i + width]
            val phase = Math.floorMod(y - donor.top, periodY) * periodX + Math.floorMod(x - donor.left, periodX)
            val detail = (tile[phase] * similarity * edgeWeight * if (inner) 0.9 else 0.35)
                .roundToInt().coerceIn(-24, 24)
            val r = color ushr 16 and 255
            val g = color ushr 8 and 255
            val b = color and 255
            val delta = detail.coerceIn(-minOf(r, g, b), 255 - maxOf(r, g, b))
            changes[i] = delta.toByte()
            if (delta != 0) changed = true
        }
    }
    if (changed) for (i in pixels.indices) {
        if (i % 8192 == 0) check()
        pixels[i] += changes[i] * 0x010101
    }
    return changed
}

private fun intensity(pixel: Int) =
    ((pixel ushr 16 and 255) * 77 + (pixel ushr 8 and 255) * 150 + (pixel and 255) * 29) / 256
