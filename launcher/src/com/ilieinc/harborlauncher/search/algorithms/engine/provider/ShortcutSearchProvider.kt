package com.ilieinc.harborlauncher.search.algorithms.engine.provider

import android.content.Context
import android.content.pm.ShortcutInfo
import android.os.SystemClock
import android.os.UserManager
import com.android.launcher3.model.data.AppInfo
import com.android.launcher3.popup.PopupPopulator
import com.android.launcher3.shortcuts.ShortcutRequest
import com.ilieinc.harborlauncher.launcher
import com.ilieinc.harborlauncher.search.algorithms.engine.SearchResult
import com.ilieinc.harborlauncher.util.isDefaultLauncher
import java.util.Locale

object ShortcutSearchProvider {
    // [Harbor] Cross-app shortcut search, like Pixel Launcher's app actions.
    private const val MIN_QUERY_LENGTH = 3
    private const val MAX_MATCHING_SHORTCUTS = 4
    private const val CACHE_MILLIS = 30_000L

    private var cached: List<ShortcutInfo> = emptyList()
    private var cachedAt = 0L

    fun search(context: Context, appResults: List<SearchResult.App>, query: String = ""): List<SearchResult.Shortcut> {
        if (!context.isDefaultLauncher()) return emptyList()
        if (appResults.size == 1) {
            val singleApp = appResults.first().data
            val shortcuts = getShortcuts(singleApp, context)
            return shortcuts.map { SearchResult.Shortcut(data = it) }
        }
        // [Harbor] Otherwise, list shortcuts from any app whose name matches what was typed.
        if (query.trim().length < MIN_QUERY_LENGTH) return emptyList()
        return matchingShortcuts(context, query.trim())
            .take(MAX_MATCHING_SHORTCUTS)
            .map { SearchResult.Shortcut(data = it) }
    }

    private fun getShortcuts(app: AppInfo, context: Context): List<ShortcutInfo> {
        val shortcuts = ShortcutRequest(context.launcher, app.user)
            .withContainer(app.targetComponent)
            .query(ShortcutRequest.PUBLISHED)
        return PopupPopulator.sortAndFilterShortcuts(shortcuts)
    }

    private fun matchingShortcuts(context: Context, query: String): List<ShortcutInfo> {
        val q = query.lowercase(Locale.getDefault())
        val qWords = q.split(Regex("\\s+"))
        return allShortcuts(context)
            .mapNotNull { info ->
                val label = (info.shortLabel ?: info.longLabel)?.toString()?.lowercase(Locale.getDefault())
                    ?: return@mapNotNull null
                val words = label.split(Regex("\\s+"))
                val score = when {
                    label.startsWith(q) -> 2
                    qWords.all { qw -> words.any { it.startsWith(qw) } } -> 1
                    else -> return@mapNotNull null
                }
                info to score
            }
            .sortedByDescending { it.second }
            .map { it.first }
    }

    @Synchronized
    private fun allShortcuts(context: Context): List<ShortcutInfo> {
        val now = SystemClock.elapsedRealtime()
        if (cachedAt != 0L && now - cachedAt < CACHE_MILLIS) return cached
        val users = context.getSystemService(UserManager::class.java)?.userProfiles.orEmpty()
        cached = users.flatMap { user ->
            runCatching { ShortcutRequest(context.launcher, user).query(ShortcutRequest.PUBLISHED) }
                .getOrDefault(emptyList())
                .filter { it.isEnabled }
        }
        cachedAt = now
        return cached
    }
}
