package com.ilieinc.harborlauncher.search

import android.content.SearchRecentSuggestionsProvider
import com.android.launcher3.BuildConfig

class HarborRecentSuggestionProvider : SearchRecentSuggestionsProvider() {
    companion object {
        const val AUTHORITY = BuildConfig.APPLICATION_ID + ".search.HarborRecentSuggestionProvider"
        const val MODE = DATABASE_MODE_QUERIES
    }

    init {
        setupSuggestions(AUTHORITY, MODE)
    }
}
