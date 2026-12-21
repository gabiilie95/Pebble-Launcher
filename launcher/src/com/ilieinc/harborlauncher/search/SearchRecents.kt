package com.ilieinc.harborlauncher.search

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.SearchRecentSuggestions
import android.util.Log
import com.android.launcher3.util.Executors.MAIN_EXECUTOR
import com.ilieinc.harborlauncher.search.core.SearchHistory
import com.ilieinc.harborlauncher.preferences.PreferenceManager
import java.util.concurrent.Executors

/**
 * [Harbor] Saves drawer searches to recent searches.
 *
 * A search session runs from the moment the search field gets focus. When the session ends, the typed text is saved,
 * like before. When the user taps a web suggestion or a recent search instead, the full text of that suggestion is
 * saved, and the partly typed text from the same session is not kept, so "weath" never sits in recents next to
 * "weather tomorrow".
 *
 * The search field can lose focus before the tap lands (scrolling the results hides the keyboard), so both orders are
 * handled: a pick before the focus loss skips the typed text, and a pick after it removes the typed text again,
 * unless that text was already a recent search before this session.
 */
object SearchRecents {

    private const val TAG = "SearchRecents"
    private const val COLUMN_QUERY = "query"

    private val executor = Executors.newSingleThreadExecutor { Thread(it, "HarborSearchRecents") }

    // Focus and click events run on main. Each queued write retains its own session, even if
    // the drawer has since reopened. Only the serial executor accesses insertedText.
    private class Session {
        var picked = false
        var insertedText: String? = null
    }

    private var session = Session()

    fun onSessionStart() {
        session = Session()
    }

    fun onSessionEnd(context: Context, typed: String) {
        val current = session
        val query = typed.trim()
        if (current.picked || query.isEmpty() || !isEnabled(context)) return
        val app = context.applicationContext
        executor.execute {
            val existed = exists(app, query)
            save(app, query)
            if (!existed) current.insertedText = query
        }
    }

    fun onSuggestionPicked(context: Context, suggestion: String) {
        val query = suggestion.trim()
        if (query.isNotEmpty()) pick(context, query)
    }

    /** An app is already in the app row. Its partial name is not a web search. */
    fun onAppPicked(context: Context) = pick(context, null)

    private fun pick(context: Context, suggestion: String?) {
        val current = session
        current.picked = true
        if (!isEnabled(context)) return
        val app = context.applicationContext
        executor.execute {
            if (suggestion != null) save(app, suggestion)
            current.insertedText?.takeIf { it != suggestion }?.let { delete(app, it) }
            current.insertedText = null
        }
    }

    /** Serialize with session writes. Delete every spelling behind the selected row in one operation. */
    fun remove(context: Context, query: String, finished: (Boolean) -> Unit) {
        val resolver = context.applicationContext.contentResolver
        executor.execute {
            val key = SearchHistory.keywordKey(query)
            val success = try {
                val ids = mutableListOf<String>()
                val cursor = resolver.query(suggestionsUri, arrayOf("_id", "display1"), null, null, null)
                cursor?.use {
                    val id = it.getColumnIndexOrThrow("_id")
                    val text = it.getColumnIndexOrThrow("display1")
                    while (it.moveToNext()) {
                        if (SearchHistory.keywordKey(it.getString(text).orEmpty()) == key) ids.add(it.getString(id))
                    }
                }
                if (ids.isNotEmpty()) {
                    val params = ids.joinToString(",") { "?" }
                    resolver.delete(suggestionsUri, "_id IN ($params)", ids.toTypedArray())
                }
                cursor != null
            } catch (e: Exception) {
                Log.w(TAG, "Could not remove recent search", e)
                false
            }
            MAIN_EXECUTOR.execute { finished(success) }
        }
    }

    fun clear(context: Context) {
        val app = context.applicationContext
        executor.execute { HistoryStore(app).clearHistory() }
    }

    private fun isEnabled(context: Context) = PreferenceManager.getInstance(context).searchResulRecentSuggestion.get()

    // saveRecentQuery starts its own thread. Write on our existing queue so a later pick or
    // clear cannot race with a pending insert. Use the same provider, schema and retention cap.
    private class HistoryStore(context: Context) : SearchRecentSuggestions(context, HarborRecentSuggestionProvider.AUTHORITY, HarborRecentSuggestionProvider.MODE) {
        fun trim(context: Context) = truncateHistory(context.contentResolver, 250)
    }

    private fun save(context: Context, query: String) {
        try {
            val values = ContentValues().apply {
                put(COLUMN_QUERY, query)
                put("display1", query)
                put("date", System.currentTimeMillis())
            }
            context.contentResolver.insert(suggestionsUri, values)
            HistoryStore(context).trim(context)
        } catch (e: Exception) {
            Log.w(TAG, "Could not save recent search", e)
        }
    }

    private val suggestionsUri: Uri = Uri.parse("content://${HarborRecentSuggestionProvider.AUTHORITY}/suggestions")

    private fun exists(context: Context, query: String): Boolean = try {
        context.contentResolver.query(suggestionsUri, arrayOf(COLUMN_QUERY), "$COLUMN_QUERY = ?", arrayOf(query), null)
            ?.use { it.count > 0 } ?: false
    } catch (e: Exception) {
        Log.w(TAG, "Could not read recent searches", e)
        true // Unknown: keep the entry rather than risk deleting an older recent search.
    }

    private fun delete(context: Context, query: String) {
        try {
            context.contentResolver.delete(suggestionsUri, "$COLUMN_QUERY = ?", arrayOf(query))
        } catch (e: Exception) {
            Log.w(TAG, "Could not remove the typed search from recents", e)
        }
    }
}
