package com.ilieinc.harborlauncher.search.algorithms.engine.provider

import android.content.Context
import android.util.Log
import androidx.core.net.toUri
import com.ilieinc.harborlauncher.preferences.PreferenceManager
import com.ilieinc.harborlauncher.preferences2.PreferenceManager2
import com.ilieinc.harborlauncher.preferences2.firstCached
import com.ilieinc.harborlauncher.search.HarborRecentSuggestionProvider
import com.ilieinc.harborlauncher.search.algorithms.data.RecentKeyword
import com.ilieinc.harborlauncher.search.algorithms.engine.SearchProvider
import com.ilieinc.harborlauncher.search.algorithms.engine.SearchResult
import com.ilieinc.harborlauncher.search.core.SearchHistory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext

// [Harbor] Only read the displayed text. Row IDs are not a reliable order for repeat searches.
object HistorySearchProvider : SearchProvider {
    override val id = "history"
    private val uri = "content://${HarborRecentSuggestionProvider.AUTHORITY}/suggestions".toUri()

    override fun search(context: Context, query: String) = flow<List<SearchResult>> {
        if (query.isBlank() || !PreferenceManager.getInstance(context).searchResulRecentSuggestion.get()) {
            emit(emptyList())
        } else {
            val limit = PreferenceManager2.getInstance(context).maxRecentResultCount.firstCached()
            emit(getRecentKeywords(context, minOf(limit, 3), query))
        }
    }

    suspend fun getRecentKeywords(context: Context, maxResults: Int, query: String = ""): List<SearchResult.History> = withContext(Dispatchers.IO) {
        try {
            context.contentResolver.query(uri, arrayOf("display1"), null, null, "date DESC, _id DESC")?.use { cursor ->
                val index = cursor.getColumnIndexOrThrow("display1")
                val values = generateSequence { if (cursor.moveToNext()) cursor.getString(index).orEmpty() else null }
                SearchHistory.keywords(values, query, maxResults).map { SearchResult.History(RecentKeyword(mapOf("display1" to it))) }
            }.orEmpty()
        } catch (e: Exception) {
            Log.e("HistorySearchProvider", "Could not read recent searches", e)
            emptyList()
        }
    }
}
