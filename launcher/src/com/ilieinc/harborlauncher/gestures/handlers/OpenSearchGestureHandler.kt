package com.ilieinc.harborlauncher.gestures.handlers

import android.content.Context
import com.ilieinc.harborlauncher.HarborLauncher
import com.ilieinc.harborlauncher.preferences2.PreferenceManager2
import com.ilieinc.harborlauncher.qsb.LawnQsbLayout

class OpenSearchGestureHandler(context: Context) : GestureHandler(context) {

    override suspend fun onTrigger(launcher: HarborLauncher) {
        val prefs = PreferenceManager2.getInstance(launcher)
        val searchProvider = LawnQsbLayout.getSearchProvider(launcher, prefs)
        searchProvider.launch(launcher)
    }
}
