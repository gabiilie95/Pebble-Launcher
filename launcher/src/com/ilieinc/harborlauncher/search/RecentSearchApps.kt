package com.ilieinc.harborlauncher.search

import android.content.Context
import android.os.Process
import com.android.launcher3.LauncherSettings.Favorites.ITEM_TYPE_APPLICATION
import com.android.launcher3.model.data.AppInfo
import com.android.launcher3.model.data.ItemInfo
import com.android.launcher3.model.data.WorkspaceItemInfo
import com.ilieinc.harborlauncher.preferences.PreferenceManager
import com.ilieinc.harborlauncher.preferences2.PreferenceManager2
import com.ilieinc.harborlauncher.preferences2.firstCached
import com.ilieinc.harborlauncher.search.algorithms.HarborSearchAlgorithm
import com.ilieinc.harborlauncher.search.core.SearchHistory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** [Harbor] Device-only launch order, separate from backed-up launcher preferences and app predictions. */
object RecentSearchApps {
    const val EXTRA_RECENT_APP = "harbor_recent_app"
    private const val KEY = "components"
    private val worker = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(worker + SupervisorJob())

    private fun store(context: Context) = context.getSharedPreferences("harbor_search_apps", Context.MODE_PRIVATE)

    private fun read(context: Context) = store(context).getString(KEY, null)?.takeIf { it.isNotEmpty() }?.lines().orEmpty()

    private fun enabled(context: Context): Boolean {
        val prefs = PreferenceManager.getInstance(context)
        return prefs.searchResulRecentSuggestion.get() && prefs.searchResultApps.get() && prefs.recentAppsInSearch.get() &&
            PreferenceManager2.getInstance(context).searchAlgorithm.firstCached() == HarborSearchAlgorithm.LOCAL_SEARCH
    }

    fun record(context: Context, item: ItemInfo) {
        if (item.itemType != ITEM_TYPE_APPLICATION || item.user != Process.myUserHandle() || item.isDisabled) return
        if (item is WorkspaceItemInfo && item.isPromise || item is AppInfo && item.isArchived) return
        val component = item.targetComponent ?: return
        if (component.packageName == context.packageName) return
        val key = item.componentKey?.toString() ?: return
        val app = context.applicationContext
        scope.launch {
            if (!enabled(app) || key in PreferenceManager2.getInstance(app).hiddenApps.firstCached()) return@launch
            val previous = read(app)
            val updated = SearchHistory.record(previous, component.flattenToString())
            if (updated != previous) store(app).edit().putString(KEY, updated.joinToString("\n")).apply()
        }
    }

    /** Resolve against the current drawer every time, including after hides, package changes and restores. */
    suspend fun load(context: Context, installed: Array<out AppInfo>, columns: Int): List<AppInfo> = withContext(worker) {
        if (!enabled(context)) return@withContext emptyList()
        val recent = read(context)
        if (recent.isEmpty()) return@withContext emptyList()
        val hidden = PreferenceManager2.getInstance(context).hiddenApps.firstCached()
        val visible = installed.asSequence()
            .filter { it.user == Process.myUserHandle() && !it.isDisabled && !it.isArchived }
            .mapNotNull { app ->
                val id = app.componentName?.flattenToString() ?: return@mapNotNull null
                if (id in recent && app.toComponentKey().toString() !in hidden) id to app else null
            }.toMap()
        SearchHistory.visibleApps(recent, visible.keys, columns).mapNotNull(visible::get)
    }

    fun remove(context: Context, packageName: String, finished: () -> Unit) {
        val app = context.applicationContext
        scope.launch {
            val remaining = SearchHistory.withoutApp(read(app), packageName)
            store(app).edit().putString(KEY, remaining.joinToString("\n")).apply()
            withContext(Dispatchers.Main) { finished() }
        }
    }

    fun clear(context: Context) {
        val app = context.applicationContext
        scope.launch { store(app).edit().remove(KEY).apply() }
    }
}
