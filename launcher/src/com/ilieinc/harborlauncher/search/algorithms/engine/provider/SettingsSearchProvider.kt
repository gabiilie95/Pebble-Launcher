package com.ilieinc.harborlauncher.search.algorithms.engine.provider

import android.content.Context
import android.provider.Settings
import android.util.Log
import com.ilieinc.harborlauncher.preferences.PreferenceManager
import com.ilieinc.harborlauncher.preferences2.PreferenceManager2
import com.ilieinc.harborlauncher.preferences2.firstCached
import com.ilieinc.harborlauncher.search.algorithms.data.SettingInfo
import com.ilieinc.harborlauncher.search.algorithms.engine.SearchProvider
import com.ilieinc.harborlauncher.search.algorithms.engine.SearchResult
import com.ilieinc.harborlauncher.search.core.SettingsIndex
import java.lang.reflect.Modifier
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext

object SettingsSearchProvider : SearchProvider {

    override val id: String = "settings"

    override fun search(
        context: Context,
        query: String,
    ): Flow<List<SearchResult>> = flow {
        // We get the preference manager instance when needed, using the passed context.
        val prefs = PreferenceManager.getInstance(context)
        val prefs2 = PreferenceManager2.getInstance(context)

        if (query.isBlank() || !prefs.searchResultSettingsEntry.get()) {
            emit(emptyList())
            return@flow
        }

        val maxResults = prefs2.maxSettingsEntryResultCount.firstCached()
        // [Harbor] Readable pages first ("Bluetooth", "Battery", ...), then the raw Settings actions
        // for longer queries, without repeating a page.
        val indexed = findIndexedSettings(context, query, maxResults)
        val raw = if (query.trim().length >= MIN_RAW_QUERY_LENGTH) findSettingsByNameAndAction(query, maxResults) else emptyList()
        val settingsInfoList = (indexed + raw.filter { r -> indexed.none { it.action == r.action } }).take(maxResults)

        val searchResults = settingsInfoList.map { settingInfo ->
            SearchResult.Setting(data = settingInfo)
        }
        emit(searchResults)
    }
}

// [Harbor] Raw "ACTION_..." names are noisy for short queries such as "wi".
private const val MIN_RAW_QUERY_LENGTH = 4

// [Harbor]
private fun findIndexedSettings(context: Context, query: String, max: Int): List<SettingInfo> {
    val labels = settingsIndexLabels.mapValues { (_, res) -> context.getString(res) }
    return SettingsIndex.search(query, labels, max).map { entry ->
        SettingInfo(id = "index_${entry.id}", name = entry.id, action = entry.action, label = labels[entry.id])
    }
}

private suspend fun findSettingsByNameAndAction(query: String, max: Int): List<SettingInfo> = try {
    if (query.isBlank() || max <= 0) {
        emptyList()
    } else {
        withContext(
            Dispatchers.IO + CoroutineExceptionHandler { _, e ->
                Log.e("SettingSearch", "Something went wrong ", e)
            },
        ) {
            Settings::class.java.fields
                .asSequence()
                .filter {
                    it.type == String::class.java &&
                        Modifier.isStatic(it.modifiers) &&
                        it.name.startsWith("ACTION_")
                }
                .map { it.name to it.get(null) as String }
                .filter { (name, action) ->
                    name.contains(query, ignoreCase = true) &&
                        !action.contains("REQUEST", ignoreCase = true) &&
                        !name.contains("REQUEST", ignoreCase = true) &&
                        !action.contains("PERMISSION", ignoreCase = true) &&
                        !name.contains("DETAIL", ignoreCase = true) &&
                        !name.contains("REMOTE", ignoreCase = true)
                }
                .map { (name, action) ->
                    val id = name + action
                    val requiresUri = action.contains("URI")
                    SettingInfo(id, name, action, requiresUri)
                }
                .toList().take(max)
        }
    }
} catch (e: Exception) {
    Log.e("SettingSearch", "Something went wrong ", e)
    emptyList()
}
