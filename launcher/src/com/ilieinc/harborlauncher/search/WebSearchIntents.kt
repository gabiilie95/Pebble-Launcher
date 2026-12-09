package com.ilieinc.harborlauncher.search

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.core.net.toUri
import com.ilieinc.harborlauncher.search.algorithms.engine.provider.web.GoogleWebSearchProvider

/**
 * [Harbor] Builds the intent for a web search from drawer search.
 *
 * Like Pixel Launcher, a Google search opens in the Google app. It falls back to the browser when the Google app
 * is not installed, is disabled, or cannot take the search, and when another search engine is chosen.
 */
object WebSearchIntents {

    const val GOOGLE_APP_PACKAGE = "com.google.android.googlequicksearchbox"

    private const val CACHE_MS = 5_000L

    @Volatile
    private var cachedGoogleApp: Pair<Long, Boolean>? = null

    fun create(context: Context, query: String, providerId: String?, searchUrl: String): Intent {
        if (providerId == GoogleWebSearchProvider.id && query.isNotBlank() && isGoogleAppAvailable(context)) {
            return googleAppIntent(query)
        }
        return Intent(Intent.ACTION_VIEW, searchUrl.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /**
     * With only NEW_TASK, a Google app task left open by an earlier search is just brought to the front and keeps
     * showing the old results. CLEAR_TASK starts the search afresh in that task, so every search shows its own query.
     */
    private fun googleAppIntent(query: String): Intent = Intent(Intent.ACTION_WEB_SEARCH)
        .setPackage(GOOGLE_APP_PACKAGE)
        .putExtra(SearchManager.QUERY, query)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)

    /** Whether the Google app can take a web search. Cached briefly, since results are rebuilt on every keystroke. */
    private fun isGoogleAppAvailable(context: Context): Boolean {
        val now = SystemClock.uptimeMillis()
        cachedGoogleApp?.let { (time, available) -> if (now - time < CACHE_MS) return available }
        val available = try {
            googleAppIntent("test").resolveActivity(context.packageManager) != null
        } catch (_: Exception) {
            false
        }
        cachedGoogleApp = now to available
        return available
    }
}
