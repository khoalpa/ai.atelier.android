package com.aiatelier.android

import kotlin.math.abs
import kotlin.math.roundToInt

/** Transfers only fine luminance detail from compatible, unmasked source patches. */
internal fun restoreLamaTexture(
    pixels: IntArray, mask: BooleanArray, width: Int, donor: DonorBounds?, check: () -> Unit,
): Boolean {
    val height = pixels.size / width
    val radius = 8
    val step = 8
    if (width <= 2 * radius || height <= 2 * radius) return false
    val luminance = IntArray(pixels.size)
    val smooth = IntArray(pixels.size)
    val sums = IntArray(pixels.size)
    val weights = IntArray(pixels.size)
    val stride = width + 1
    val integral = IntArray(stride * (height + 1))
    for (y in 0 until height) {
        check()
        var selected = 0
        for (x in 0 until width) {
            val i = y * width + x
            val color = pixels[i]
            luminance[i] = ((color ushr 16 and 255) * 77 + (color ushr 8 and 255) * 150 +
                (color and 255) * 29) ushr 8
            if (mask[i]) selected++
            integral[(y + 1) * stride + x + 1] = integral[y * stride + x + 1] + selected
        }
    }
    for (y in 0 until height) {
        check()
        for (x in 0 until width) {
            val i = y * width + x
            if (x < 2 || y < 2 || x >= width - 2 || y >= height - 2) smooth[i] = luminance[i]
            else smooth[i] = (4 * luminance[i] + luminance[i - 2] + luminance[i + 2] +
                luminance[i - width * 2] + luminance[i + width * 2]) / 8
        }
    }
    fun count(left: Int, top: Int, right: Int, bottom: Int) =
        integral[bottom * stride + right] - integral[top * stride + right] -
            integral[bottom * stride + left] + integral[top * stride + left]

    val source = donor ?: DonorBounds(0, 0, width, height)
    val sources = ArrayList<Int>()
    // Include the smoothing neighborhood in the intact donor requirement.
    val margin = radius + 2
    for (y in source.top + margin until source.bottom - margin step 4) {
        check()
        for (x in source.left + margin until source.right - margin step 4) {
            if (count(x - margin, y - margin, x + margin + 1, y + margin + 1) == 0) {
                sources.add(y * width + x)
            }
        }
    }
    if (sources.isEmpty()) return false

    val samplingStep = maxOf(1, sources.size / 192)
    for (y in 0 until height step step) {
        check()
        for (x in 0 until width step step) {
            val left = maxOf(0, x - radius + 1)
            val top = maxOf(0, y - radius + 1)
            val right = minOf(width, x + radius)
            val bottom = minOf(height, y + radius)
            if (count(left, top, right, bottom) == 0) continue
            val center = y * width + x
            var best = -1
            var bestError = 14
            var bestRank = Int.MAX_VALUE
            val offset = (x / step + y / step * 17) % samplingStep
            for (candidate in offset until sources.size step samplingStep) {
                val sample = sources[candidate]
                var error = 0
                var detail = 0
                var comparisons = 0
                for (dy in -6..6 step 3) {
                    if (y + dy !in 0 until height) continue
                    for (dx in -6..6 step 3) {
                        if (x + dx !in 0 until width) continue
                        val delta = dy * width + dx
                        val targetIndex = center + delta
                        val sourceIndex = sample + delta
                        val targetTone = smooth[targetIndex]
                        val donorTone = smooth[sourceIndex]
                        error += abs(targetTone - donorTone) +
                            abs((targetTone - smooth[center]) - (donorTone - smooth[sample]))
                        detail += abs(luminance[sourceIndex] - donorTone)
                        comparisons++
                    }
                }
                val averageError = error / comparisons
                if (averageError >= 14 || detail < 2 * comparisons) continue
                val rank = averageError * 64 + (abs(sample % width - x) + abs(sample / width - y)) / 4
                if (rank < bestRank) {
                    bestRank = rank
                    best = sample
                    bestError = averageError
                }
            }
            if (best < 0) continue
            for (ty in top until bottom) {
                for (tx in left until right) {
                    val i = ty * width + tx
                    if (!mask[i]) continue
                    val si = best + i - center
                    val similarity = 16 - abs(smooth[i] - smooth[si])
                    if (similarity <= 0) continue
                    val weight = minOf(radius - abs(tx - x), radius - abs(ty - y))
                    val detail = (luminance[si] - smooth[si]).coerceIn(-16, 16)
                    // Low-confidence and edge mismatches contribute less, even with a single donor.
                    sums[i] += detail * weight * similarity * (14 - bestError)
                    weights[i] += weight * 16 * 14
                }
            }
        }
    }
    var changed = false
    for (i in pixels.indices) {
        if (i % 8192 == 0) check()
        if (!mask[i] || weights[i] == 0) continue
        val x = i % width
        val y = i / width
        val nearBoundary = count(maxOf(0, x - 2), maxOf(0, y - 2), minOf(width, x + 3), minOf(height, y + 3)) < 25
        val amount = (sums[i].toFloat() / weights[i] * if (nearBoundary) 0.35f else 0.75f).roundToInt()
        if (amount == 0) continue
        val pixel = pixels[i]
        val r = pixel ushr 16 and 255
        val g = pixel ushr 8 and 255
        val b = pixel and 255
        val delta = amount.coerceIn(-minOf(r, g, b), 255 - maxOf(r, g, b))
        if (delta == 0) continue
        pixels[i] = (pixel and 0xff000000.toInt()) or ((r + delta) shl 16) or ((g + delta) shl 8) or (b + delta)
        changed = true
    }
    return changed
}
