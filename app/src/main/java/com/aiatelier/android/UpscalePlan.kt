package com.aiatelier.android

import kotlin.math.roundToInt

internal val upscalePresets = listOf("1", "1.5", "2", "2.5", "3", "4", "6", "8")
internal const val DEFAULT_UPSCALE = "3"

internal data class UpscaleSize(val width: Int, val height: Int) {
    fun scaled(factor: Double) = UpscaleSize(
        (width * factor).roundToInt(), (height * factor).roundToInt(),
    )

    fun validFor(input: UpscaleSize) =
        width.toLong() in input.width.toLong()..input.width * 8L &&
            height.toLong() in input.height.toLong()..input.height * 8L

    fun modelFor(input: UpscaleSize) = if (width <= input.width * 2L && height <= input.height * 2L)
        LocalModel.ESRGAN_X2 else LocalModel.ESRGAN_X4
}

internal data class UpscaleCheck(val plan: UpscalePlan, val suggestedFactor: String?)

internal data class UpscalePlan(val input: UpscaleSize, val output: UpscaleSize, val error: Int?)

internal fun upscaleLimit(input: UpscaleSize, output: UpscaleSize, heapBytes: Long, freeBytes: Long): Int? {
    val inputPixels = input.width.toLong() * input.height
    val outputPixels = output.width.toLong() * output.height
    if (!output.validFor(input) || maxOf(input.width, input.height) > 8192 || inputPixels > 16_777_216L ||
        maxOf(output.width, output.height) > 32768 || outputPixels > 100_000_000L ||
        MultiUpscaler.bandBytes(input, output, heapBytes) > heapBytes / 4) return R.string.offline_size_limit
    if (freeBytes < outputPixels * 4 + 8 * 1024 * 1024) return R.string.offline_storage_limit
    return null
}
