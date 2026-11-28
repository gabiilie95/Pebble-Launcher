package com.ilieinc.harborlauncher.layoutimport.core

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * A small fingerprint of an app icon, for telling which installed app a cropped screenshot icon
 * is. Only the inside of the icon is used, so the icon shape (circle, squircle, ...) and whatever is
 * behind it do not matter. It combines coarse colour (survives scaling and blur) with the
 * brightness pattern (survives a different tint, as with themed icons).
 */
class IconDescriptor private constructor(
    private val luma: FloatArray,
    private val colors: FloatArray,
) {
    /** Similarity in 0..1. */
    fun similarity(other: IconDescriptor): Float {
        val structure = pearson(luma, other.luma).coerceAtLeast(0f)
        var diff = 0f
        for (i in colors.indices) diff += abs(colors[i] - other.colors[i])
        val color = (1f - diff / colors.size / 0.5f).coerceIn(0f, 1f)
        return 0.5f * structure + 0.5f * color
    }

    companion object {
        /** Side of the pixel square [of] expects; the caller scales its crop to this size first. */
        const val SIZE = 24
        private const val COLOR_CELLS = 3

        /** Pixels inside this radius (as a fraction of the side) are the icon's inside. */
        private const val INNER_RADIUS = 0.40f

        /** [argb] holds [SIZE]×[SIZE] pixels in row-major order, as Android's `Bitmap.getPixels`. */
        fun of(argb: IntArray): IconDescriptor {
            require(argb.size == SIZE * SIZE) { "expected ${SIZE * SIZE} pixels, got ${argb.size}" }
            val center = (SIZE - 1) / 2f
            val radius = SIZE * INNER_RADIUS
            val lumaValues = ArrayList<Float>()
            val sums = FloatArray(COLOR_CELLS * COLOR_CELLS * 3)
            val counts = IntArray(COLOR_CELLS * COLOR_CELLS)
            for (y in 0 until SIZE) {
                for (x in 0 until SIZE) {
                    val dx = x - center
                    val dy = y - center
                    if (dx * dx + dy * dy > radius * radius) continue
                    val pixel = argb[y * SIZE + x]
                    // Transparent pixels (from a rendered app icon) read as white, like a light wallpaper.
                    val alpha = (pixel ushr 24 and 0xFF) / 255f
                    val r = blend((pixel shr 16 and 0xFF) / 255f, alpha)
                    val g = blend((pixel shr 8 and 0xFF) / 255f, alpha)
                    val b = blend((pixel and 0xFF) / 255f, alpha)
                    lumaValues += 0.299f * r + 0.587f * g + 0.114f * b
                    val cellX = ((x - (center - radius)) / (2 * radius) * COLOR_CELLS).toInt().coerceIn(0, COLOR_CELLS - 1)
                    val cellY = ((y - (center - radius)) / (2 * radius) * COLOR_CELLS).toInt().coerceIn(0, COLOR_CELLS - 1)
                    val cell = cellY * COLOR_CELLS + cellX
                    sums[cell * 3] += r
                    sums[cell * 3 + 1] += g
                    sums[cell * 3 + 2] += b
                    counts[cell]++
                }
            }
            val colors = FloatArray(sums.size) { i -> counts[i / 3].takeIf { it > 0 }?.let { sums[i] / it } ?: 0f }
            return IconDescriptor(lumaValues.toFloatArray(), colors)
        }

        private fun blend(channel: Float, alpha: Float) = channel * alpha + (1f - alpha)

        private fun pearson(a: FloatArray, b: FloatArray): Float {
            val n = minOf(a.size, b.size)
            if (n == 0) return 0f
            val meanA = a.average().toFloat()
            val meanB = b.average().toFloat()
            var cov = 0f
            var varA = 0f
            var varB = 0f
            for (i in 0 until n) {
                val da = a[i] - meanA
                val db = b[i] - meanB
                cov += da * db
                varA += da * da
                varB += db * db
            }
            // Two flat icons (no pattern to compare) say nothing either way.
            if (varA < 1e-4f || varB < 1e-4f) return if (varA < 1e-4f && varB < 1e-4f) 0.5f else 0f
            return cov / sqrt(varA * varB)
        }
    }
}

/** Picks the app for a screenshot item from its label score and (optionally) its icon score. */
object MatchResolver {
    const val ICON_ONLY_MIN = 0.82f
    const val ACCEPT_MIN = 0.70f

    /** A name read in full ("Google", "Photos"). */
    const val FULL_NAME = 0.9f

    /**
     * An icon scoring below this against the app a full name points to is not that app's icon: a
     * folder named after the app, most often. Different apps' icons score about 0.25 on average and a
     * folder's icon at most about 0.55 against any app; the right app scores above 0.8.
     */
    const val ICON_VETO = 0.55f

    /** A partly read name ("Proton" for Proton VPN) also needs an icon that looks like the app. */
    const val PARTIAL_NAME_ICON = 0.7f

    data class Scored(val key: String, val nameScore: Float?, val iconScore: Float?) {
        val combined: Float
            get() = when {
                nameScore != null && iconScore != null -> 0.65f * nameScore + 0.35f * iconScore
                nameScore != null -> nameScore
                iconScore != null -> if (iconScore >= ICON_ONLY_MIN) iconScore else iconScore * 0.8f
                else -> 0f
            }

        /** Enough evidence to put this app there without asking; otherwise leave the item as "?". */
        val accepted: Boolean
            get() = when {
                iconScore != null && iconScore >= ICON_ONLY_MIN -> true
                nameScore == null || nameScore < NameMatcher.DEFAULT_MIN_SCORE -> false
                iconScore == null -> nameScore >= FULL_NAME
                nameScore >= FULL_NAME -> iconScore >= ICON_VETO
                else -> iconScore >= PARTIAL_NAME_ICON && combined >= ACCEPT_MIN
            }
    }

    /**
     * Ranks the accepted candidates by combined score. A strong icon match can rescue a label OCR
     * misread, the icon breaks ties between similar names ("Messages" vs "Messenger"), and an icon
     * that clearly is not the named app's keeps the name from deciding alone.
     *
     * @param icons icon scores for every app, not only the good ones, so a poor icon can veto a name.
     */
    fun resolve(names: Map<String, Float>, icons: Map<String, Float>): List<Scored> =
        (names.keys + icons.keys)
            .map { Scored(it, names[it], icons[it]) }
            .filter { it.accepted }
            .sortedByDescending { it.combined }
}
