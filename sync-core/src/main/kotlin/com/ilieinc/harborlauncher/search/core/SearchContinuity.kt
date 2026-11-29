package com.ilieinc.harborlauncher.search.core

import java.util.Locale

/**
 * Rules that keep drawer search results steady while the user types.
 *
 * When a new query continues the previous one (a letter typed or deleted), the launcher keeps showing the
 * previous results of the slower sources (web suggestions, contacts, files, settings) until their new results
 * arrive, instead of clearing those sections and letting them pop back in a moment later.
 */
object SearchContinuity {

    /** True when [next] is [previous] with characters added or removed at the end (ignoring case and outer spaces). */
    fun continues(previous: String?, next: String): Boolean {
        if (previous == null) return false
        val a = normalize(previous)
        val b = normalize(next)
        if (a.isEmpty() || b.isEmpty()) return false
        return a.startsWith(b) || b.startsWith(a)
    }

    private fun normalize(query: String) = query.trim().lowercase(Locale.ROOT)
}
