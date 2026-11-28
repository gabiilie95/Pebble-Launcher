package com.ilieinc.harborlauncher.layoutimport.core

/** An axis-aligned box in screenshot pixels. */
data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f

    companion object {
        fun centered(cx: Float, cy: Float, size: Float) =
            Box(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f)
    }
}

/** One line of text found by OCR, as the recognizer reports it. */
data class TextLine(
    val text: String,
    val box: Box,
    /**
     * How bright the text is drawn (0..255, the brightest pixels in its box), or null when not
     * measured. A launcher dims the home screen behind an opened folder, which tells its labels
     * apart from the folder's.
     */
    val brightness: Float? = null,
)

/** A cell on a launcher grid. */
data class Cell(val col: Int, val row: Int)

internal fun List<Float>.medianOrNull(): Float? {
    if (isEmpty()) return null
    val sorted = sorted()
    val mid = sorted.size / 2
    return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2f
}

/**
 * Estimates the spacing of a regular lattice from gaps between points on it. Gaps can skip empty
 * cells, so a gap may be any whole multiple of the pitch: take the smallest plausible gap as the
 * base, then refine it by averaging every gap divided by its multiple.
 */
internal fun estimatePitch(gaps: List<Float>, minGap: Float): Float? {
    val usable = gaps.filter { it >= minGap }
    val base = usable.minOrNull() ?: return null
    val refined = usable.map { gap ->
        val multiple = Math.round(gap / base).coerceAtLeast(1)
        gap / multiple
    }
    return refined.average().toFloat()
}
