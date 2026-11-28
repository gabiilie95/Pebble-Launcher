package com.ilieinc.harborlauncher.layoutimport.core

import java.text.Normalizer
import kotlin.math.max
import kotlin.math.min

/** An installed app as the matcher sees it. [key] is opaque to the matcher (a component name). */
data class AppCandidate(val key: String, val label: String)

data class NameMatch(val app: AppCandidate, val score: Float)

/**
 * Matches OCR'd home screen labels against installed app labels. It copes with what launchers and
 * OCR do to labels: truncation with an ellipsis, dropped punctuation and accents, odd spacing, and
 * the usual character confusions (0/O, 1/l/I, rn/m).
 */
object NameMatcher {
    const val DEFAULT_MIN_SCORE = 0.72f

    private val ellipsis = Regex("""(…|\.{2,})\s*$""")
    private val combining = Regex("""\p{Mn}+""")

    data class Normalized(val compact: String, val folded: String, val truncated: Boolean)

    fun normalize(raw: String): Normalized {
        val truncated = ellipsis.containsMatchIn(raw.trim())
        val withoutEllipsis = raw.trim().replace(ellipsis, "")
        val ascii = Normalizer.normalize(withoutEllipsis, Normalizer.Form.NFD).replace(combining, "")
        val compact = ascii.lowercase().filter { it.isLetterOrDigit() }
        return Normalized(compact, fold(compact), truncated)
    }

    /** Collapses characters OCR mixes up, applied to both sides so it never creates a mismatch. */
    internal fun fold(s: String): String = s
        .replace("rn", "m")
        .replace("vv", "w")
        .map {
            when (it) {
                '0' -> 'o'
                '1', 'i', '|', '!' -> 'l'
                '5' -> 's'
                '8' -> 'b'
                else -> it
            }
        }
        .joinToString("")

    /** Similarity in 0..1 between a screenshot label and an app label. */
    fun score(label: String, appLabel: String): Float {
        val a = normalize(label)
        val b = normalize(appLabel)
        if (a.compact.isEmpty() || b.compact.isEmpty()) return 0f
        if (a.compact == b.compact) return 1f
        if (a.folded == b.folded) return 0.98f
        var best = similarity(a.folded, b.folded)
        // "Google Pho…" is a prefix of "Google Photos": compare against a same-length prefix.
        if (a.truncated && a.folded.length >= 3 && b.folded.length > a.folded.length) {
            best = max(best, 0.95f * similarity(a.folded, b.folded.take(a.folded.length)))
        }
        // Some launchers shorten labels without an ellipsis, or OCR drops it.
        if (a.folded.length >= 4 && b.folded.startsWith(a.folded)) {
            val coverage = a.folded.length.toFloat() / b.folded.length
            best = max(best, 0.8f + 0.15f * coverage)
        }
        return best
    }

    /** All apps scoring at least [minScore], best first. Ties keep the input order. */
    fun rank(label: String, apps: List<AppCandidate>, minScore: Float = DEFAULT_MIN_SCORE): List<NameMatch> =
        apps.asSequence()
            .map { NameMatch(it, score(label, it.label)) }
            .filter { it.score >= minScore }
            .sortedByDescending { it.score }
            .toList()

    fun best(label: String, apps: List<AppCandidate>, minScore: Float = DEFAULT_MIN_SCORE): NameMatch? =
        rank(label, apps, minScore).firstOrNull()

    internal fun similarity(a: String, b: String): Float {
        val longest = max(a.length, b.length)
        if (longest == 0) return 1f
        return 1f - levenshtein(a, b).toFloat() / longest
    }

    internal fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var previous = IntArray(b.length + 1) { it }
        var current = IntArray(b.length + 1)
        for (i in 1..a.length) {
            current[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = min(min(current[j - 1] + 1, previous[j] + 1), previous[j - 1] + cost)
            }
            val swap = previous
            previous = current
            current = swap
        }
        return previous[b.length]
    }
}
