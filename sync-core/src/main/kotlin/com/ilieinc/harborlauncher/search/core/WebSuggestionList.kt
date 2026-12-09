package com.ilieinc.harborlauncher.search.core

import java.util.Locale

/**
 * The rows of the "From the web" section in drawer search.
 *
 * The typed query always comes first, so the section is there for every query, even before the suggestions
 * arrive, when the network is slow or offline, or when the suggestion service returns nothing. The
 * suggestions follow, without repeating the query or each other, up to [build]'s max rows in total.
 */
object WebSuggestionList {

    fun build(query: String, suggestions: List<String>, max: Int): List<String> {
        val typed = query.trim()
        if (typed.isEmpty() || max <= 0) return emptyList()
        val seen = hashSetOf(key(typed))
        val rows = mutableListOf(typed)
        for (suggestion in suggestions) {
            if (rows.size >= max) break
            val text = suggestion.trim()
            if (text.isNotEmpty() && seen.add(key(text))) rows += text
        }
        return rows
    }

    private fun key(text: String) = text.lowercase(Locale.ROOT)
}
