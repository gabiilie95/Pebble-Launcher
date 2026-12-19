package com.ilieinc.harborlauncher.search.core

/** [Harbor] Keep only distinct launches, newest first. Components are personal-profile launcher activities. */
object SearchHistory {
    const val MAX_APPS = 6
    const val MAX_ROWS = 20

    fun record(previous: List<String>, component: String): List<String> {
        val packageName = component.substringBefore('/')
        if (packageName.isBlank() || component.substringAfter('/', "").isBlank()) return previous
        return (listOf(component) + previous.filterNot { it.substringBefore('/') == packageName }).take(MAX_APPS)
    }

    fun visibleApps(recent: List<String>, eligible: Set<String>, columns: Int): List<String> = recent.asSequence()
        .filter { it in eligible }
        .distinctBy { it.substringBefore('/') }
        .take(columns.coerceIn(0, MAX_APPS))
        .toList()

    /** Newest spelling wins. While typing, prefer prefixes and avoid repeating the literal web search. */
    fun keywords(newestFirst: Sequence<String>, query: String, limit: Int): List<String> {
        val prefix = query.trim()
        return newestFirst.map { it.trim() }
            .filter { it.isNotEmpty() && it.startsWith(prefix, ignoreCase = true) && !it.equals(prefix, ignoreCase = true) }
            .distinctBy { it.lowercase() }
            .take(limit.coerceIn(0, MAX_ROWS))
            .toList()
    }
}
