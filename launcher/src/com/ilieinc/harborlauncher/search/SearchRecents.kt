package com.ilieinc.harborlauncher.search

import android.content.Context
import android.net.Uri
import android.provider.SearchRecentSuggestions
import android.util.Log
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

    @Volatile private var pickedThisSession: String? = null

    @Volatile private var typedSavedThisSession: String? = null

    /** Called when the search field gets focus: a new search session starts. */
    fun onSessionStart() {
        pickedThisSession = null
        typedSavedThisSession = null
    }

    /** Called when the search field loses focus, with the text that was typed. */
    fun onSessionEnd(context: Context, typed: String) {
        if (pickedThisSession != null) return
        val query = typed.trim()
        if (query.isEmpty() || !isEnabled(context)) return
        val appContext = context.applicationContext
        executor.execute {
            val existed = exists(appContext, query)
            recents(appContext).saveRecentQuery(query, null)
            typedSavedThisSession = if (existed) null else query
        }
    }

    /** Called when the user taps a web suggestion or a recent search. */
    fun onSuggestionPicked(context: Context, suggestion: String) {
        val query = suggestion.trim()
        if (query.isEmpty() || !isEnabled(context)) return
        pickedThisSession = query
        val appContext = context.applicationContext
        executor.execute {
            recents(appContext).saveRecentQuery(query, null)
            val typed = typedSavedThisSession
            typedSavedThisSession = null
            if (typed != null && typed != query) delete(appContext, typed)
        }
    }

    private fun isEnabled(context: Context) = PreferenceManager.getInstance(context).searchResulRecentSuggestion.get()

    private fun recents(context: Context) = SearchRecentSuggestions(context, HarborRecentSuggestionProvider.AUTHORITY, HarborRecentSuggestionProvider.MODE)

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
