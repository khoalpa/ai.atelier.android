package com.aiatelier.android

internal enum class LamaContext(val label: Int) {
    ADAPTIVE(R.string.removal_lama_adaptive),
    HIGH(R.string.removal_quality_high),
    STANDARD(R.string.removal_lama_standard),
}

internal data class CropBounds(val left: Int, val top: Int, val right: Int, val bottom: Int)

internal fun adaptiveLamaCrop(selection: CropBounds, width: Int, height: Int, wide: Boolean = false): CropBounds {
    val selectionWidth = selection.right - selection.left
    val selectionHeight = selection.bottom - selection.top
    val edge = maxOf(selectionWidth, selectionHeight)
    val regular = ((edge + 3) / 4).coerceIn(32, 112)
    val requested = (edge / 2).coerceIn(96, 320)
    val fits = minOf(width, selectionWidth + 2 * requested).toLong() *
        minOf(height, selectionHeight + 2 * requested) <= removalPixelLimit()
    val padding = if (wide && fits) requested else regular
    val cropWidth = minOf(width, selectionWidth + 2 * padding)
    val cropHeight = minOf(height, selectionHeight + 2 * padding)
    // Shift missing context at an image edge to the opposite side.
    val left = (selection.left - padding).coerceIn(0, width - cropWidth)
    val top = (selection.top - padding).coerceIn(0, height - cropHeight)
    return CropBounds(left, top, left + cropWidth, top + cropHeight)
}
