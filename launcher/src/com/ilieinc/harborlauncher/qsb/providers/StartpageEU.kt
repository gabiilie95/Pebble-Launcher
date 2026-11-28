package com.ilieinc.harborlauncher.qsb.providers

import com.android.launcher3.Launcher
import com.android.launcher3.R
import com.ilieinc.harborlauncher.animateToAllApps
import com.ilieinc.harborlauncher.preferences.PreferenceManager
import com.ilieinc.harborlauncher.qsb.ThemingMethod

data object StartpageEU : QsbSearchProvider(
    id = "startpage-eu",
    name = R.string.search_provider_startpage_eu,
    icon = R.drawable.ic_startpage,
    themingMethod = ThemingMethod.TINT,
    packageName = "",
    website = "https://eu.startpage.com/?segment=startpage.lawnchair",
    type = QsbSearchProviderType.LOCAL,
    sponsored = false,
) {
    override suspend fun launch(launcher: Launcher, forceWebsite: Boolean) {
        val prefs = PreferenceManager.getInstance(launcher)
        val useWebSuggestions = prefs.searchResultStartPageSuggestion.get()

        if (useWebSuggestions) {
            launcher.animateToAllApps()
            launcher.appsView.searchUiManager.editText?.showKeyboard()
        } else {
            super.launch(launcher, forceWebsite)
        }
    }
}
