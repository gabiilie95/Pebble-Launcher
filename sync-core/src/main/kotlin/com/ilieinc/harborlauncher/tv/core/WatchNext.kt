package com.ilieinc.harborlauncher.tv.core

/**
 * One entry of the TV's Watch Next list (`TvContract.WatchNextPrograms`), the list apps such as Wholphin publish
 * their "continue watching" items to. Google TV only shows entries of apps Google certified; Harbor shows them all.
 */
data class WatchNextEntry(
    val id: Long,
    val packageName: String,
    val title: String,
    val episodeTitle: String? = null,
    val season: String? = null,
    val episode: String? = null,
    val posterUri: String? = null,
    /** TvContract aspect ratio constant of the poster (0 = 16:9, 1 = 3:2, 2 = 4:3, 3 = 1:1, 4 = 2:3, 5 = 1:1.441). */
    val posterAspect: Int = 0,
    val intentUri: String? = null,
    val lastEngagementMs: Long = 0,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    /** TvContract.WatchNextPrograms.WATCH_NEXT_TYPE_*: 0 continue, 1 next, 2 new, 3 watchlist. */
    val type: Int = TYPE_CONTINUE,
    val browsable: Boolean = true,
) {
    /** How far into the item playback is, 0 to 1; null when unknown. */
    val progress: Float?
        get() = if (durationMs > 0 && positionMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else null

    /** "S2 E5 · Title of the episode", or whatever part of it the app published. */
    val subtitle: String?
        get() {
            val number = listOfNotNull(season?.takeIf { it.isNotBlank() }?.let { "S$it" }, episode?.takeIf { it.isNotBlank() }?.let { "E$it" })
                .joinToString(" ")
                .ifEmpty { null }
            return listOfNotNull(number, episodeTitle?.takeIf { it.isNotBlank() }).joinToString(" · ").ifEmpty { null }
        }

    companion object {
        const val TYPE_CONTINUE = 0
        const val TYPE_NEXT = 1
        const val TYPE_NEW = 2
        const val TYPE_WATCHLIST = 3
    }
}

object WatchNextRules {
    const val MAX_ITEMS = 20

    /** Items this close to the end count as finished; apps do not always remove them. */
    const val FINISHED_AT = 0.97f

    /**
     * What the Continue watching row shows: browsable entries of installed apps that are not hidden, without
     * finished items and watchlist entries, newest first, at most one entry per show of an app, at most [MAX_ITEMS].
     */
    fun arrange(entries: List<WatchNextEntry>, installed: Set<String>, hidden: Set<String>): List<WatchNextEntry> = entries
        .asSequence()
        .filter { it.browsable && it.packageName in installed && it.packageName !in hidden }
        .filter { it.type != WatchNextEntry.TYPE_WATCHLIST }
        .filter { (it.progress ?: 0f) < FINISHED_AT }
        .filter { it.title.isNotBlank() }
        .sortedByDescending { it.lastEngagementMs }
        .distinctBy { it.packageName to it.title.trim().lowercase() }
        .take(MAX_ITEMS)
        .toList()
}
