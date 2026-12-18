package com.ilieinc.harborlauncher.tv.core

/** Package names and plain labels only. Artwork and launch intents always come from this TV. */
object TvCatalog {
    private val controls = Regex("""[\p{Cc}\p{Cf}]""")

    fun read(value: Any?): Map<String, String> = buildMap {
        for ((pkg, raw) in value as? Map<*, *> ?: emptyMap<Any, Any>()) {
            if (size >= TvState.MAX_APPS) break
            if (pkg !is String || !TvState.isPackageName(pkg) || raw !is String) continue
            val label = raw.take(100).replace(controls, "").trim()
            if (label.isNotEmpty()) put(pkg, label)
        }
    }

    /** Prefer the group's established label so TVs with different languages don't keep overwriting it. */
    fun combine(group: Map<String, String>, additions: Map<String, String>): Map<String, String> = buildMap {
        putAll(group)
        for ((pkg, label) in additions) {
            if (size >= TvState.MAX_APPS) break
            if (pkg !in this) put(pkg, label)
        }
    }
}
