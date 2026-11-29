package com.ilieinc.harborlauncher.layoutimport.core

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * A coarse picture of a widget, for comparing a widget cut from a screenshot with an installed
 * widget's preview: colour on a small grid, plus the brightness pattern. Both are stretched to a
 * square first, so a preview drawn at another size still lines up.
 */
class LookDescriptor private constructor(private val luma: FloatArray, private val colors: FloatArray, private val weights: FloatArray) {
    /** Similarity in 0..1. */
    fun similarity(other: LookDescriptor): Float {
        val structure = pearson(luma, other.luma).coerceAtLeast(0f)
        var diff = 0f
        var weight = 0f
        for (cell in weights.indices) {
            // Cells that are transparent in a preview say nothing about colour.
            val w = minOf(weights[cell], other.weights[cell])
            if (w <= 0f) continue
            for (c in 0 until 3) diff += abs(colors[cell * 3 + c] - other.colors[cell * 3 + c]) * w
            weight += 3 * w
        }
        val color = if (weight > 0f) (1f - diff / weight / 0.4f).coerceIn(0f, 1f) else 0f
        return 0.5f * structure + 0.5f * color
    }

    companion object {
        /** Side of the pixel square [of] expects; the caller scales its image to this size first. */
        const val SIZE = 16
        private const val COLOR_CELLS = 4

        /** [argb] holds [SIZE]×[SIZE] pixels in row-major order; transparent pixels are ignored. */
        fun of(argb: IntArray): LookDescriptor {
            require(argb.size == SIZE * SIZE) { "expected ${SIZE * SIZE} pixels, got ${argb.size}" }
            val luma = FloatArray(SIZE * SIZE)
            val sums = FloatArray(COLOR_CELLS * COLOR_CELLS * 3)
            val alphas = FloatArray(COLOR_CELLS * COLOR_CELLS)
            val per = SIZE / COLOR_CELLS
            for (y in 0 until SIZE) for (x in 0 until SIZE) {
                val p = argb[y * SIZE + x]
                val a = (p ushr 24 and 0xFF) / 255f
                val r = (p shr 16 and 0xFF) / 255f
                val g = (p shr 8 and 0xFF) / 255f
                val b = (p and 0xFF) / 255f
                // Transparent parts of a preview read as mid grey, not as black.
                luma[y * SIZE + x] = (0.299f * r + 0.587f * g + 0.114f * b) * a + 0.5f * (1f - a)
                val cell = (y / per) * COLOR_CELLS + x / per
                sums[cell * 3] += r * a
                sums[cell * 3 + 1] += g * a
                sums[cell * 3 + 2] += b * a
                alphas[cell] += a
            }
            val colors = FloatArray(sums.size) { i -> alphas[i / 3].takeIf { it > 0f }?.let { sums[i] / it } ?: 0f }
            val weights = FloatArray(alphas.size) { alphas[it] / (per * per) }
            return LookDescriptor(luma, colors, weights)
        }

        private fun pearson(a: FloatArray, b: FloatArray): Float {
            val meanA = a.average().toFloat()
            val meanB = b.average().toFloat()
            var cov = 0f
            var varA = 0f
            var varB = 0f
            for (i in a.indices) {
                val da = a[i] - meanA
                val db = b[i] - meanB
                cov += da * db
                varA += da * da
                varB += db * db
            }
            val d = sqrt(varA * varB)
            return if (d > 1e-6f) cov / d else 0f
        }
    }
}

/** An installed widget the importer can place. */
data class WidgetCandidate(
    val key: String,
    /** The widget's own name ("Digital clock"). */
    val label: String,
    /** The app it belongs to ("Clock"). */
    val appLabel: String,
    val minSpan: Span,
    val maxSpan: Span,
    /** Its preview, when the app ships one. */
    val look: LookDescriptor?,
)

/**
 * Guesses which installed widget a widget on a screenshot is. Three things count: whether it can
 * be that size at all, how much it looks like the widget's preview, and whether its text names the
 * widget or its app. A live widget rarely looks exactly like its preview, so only a clear winner is
 * taken; otherwise the user picks, from this ranking.
 */
object WidgetMatcher {
    /** Text naming the widget or app this well is enough with a size that fits. */
    const val NAME_ENOUGH = 0.9f

    /** A preview this close, clearly ahead of the next one, is enough with a size that fits. */
    const val LOOK_ENOUGH = 0.82f
    const val LOOK_MARGIN = 0.06f

    data class Scored(val candidate: WidgetCandidate, val name: Float, val look: Float, val sizeFits: Boolean) {
        val score: Float get() = (maxOf(name, look * 0.9f) + 0.1f * minOf(name, look)) * if (sizeFits) 1f else 0.6f
    }

    fun rank(span: Span, text: List<String>, look: LookDescriptor?, candidates: List<WidgetCandidate>): List<Scored> = candidates.map { c ->
        val name = text.maxOfOrNull { line -> maxOf(NameMatcher.score(line, c.appLabel), NameMatcher.score(line, c.label)) } ?: 0f
        val lookScore = if (look != null && c.look != null) look.similarity(c.look) else 0f
        Scored(c, name, lookScore, fits(span, c))
    }.sortedByDescending { it.score }

    /** The widget to place without asking, or null when the user should pick. */
    fun accepted(ranked: List<Scored>): Scored? {
        val best = ranked.firstOrNull() ?: return null
        if (!best.sizeFits) return null
        if (best.name >= NAME_ENOUGH && ranked.drop(1).none { it.sizeFits && it.name >= NAME_ENOUGH && it.candidate.appLabel != best.candidate.appLabel }) {
            // The app is named; among its widgets the preview decides.
            return ranked.filter { it.sizeFits && it.name >= NAME_ENOUGH }.maxBy { it.look }
        }
        val byLook = ranked.filter { it.sizeFits }.sortedByDescending { it.look }
        val top = byLook.firstOrNull() ?: return null
        val second = byLook.getOrNull(1)?.look ?: 0f
        return top.takeIf { it.look >= LOOK_ENOUGH && it.look - second >= LOOK_MARGIN }
    }

    /** A widget can take sizes between its smallest and largest, with a cell of slack each way for grids that differ. */
    fun fits(span: Span, c: WidgetCandidate): Boolean =
        span.x in (c.minSpan.x - 1)..(c.maxSpan.x + 1) && span.y in (c.minSpan.y - 1)..(c.maxSpan.y + 1)
}
