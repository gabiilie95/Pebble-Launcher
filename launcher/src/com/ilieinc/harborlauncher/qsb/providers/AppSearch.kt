package com.ilieinc.harborlauncher.qsb.providers

import com.android.launcher3.Launcher
import com.android.launcher3.R
import com.ilieinc.harborlauncher.animateToAllApps
import com.ilieinc.harborlauncher.qsb.ThemingMethod

data object AppSearch : QsbSearchProvider(
    id = "app_search",
    name = R.string.search_provider_app_search,
    icon = R.drawable.ic_qsb_search,
    themingMethod = ThemingMethod.TINT,
    packageName = "",
    website = "",
    type = QsbSearchProviderType.LOCAL,
) {
    override suspend fun launch(launcher: Launcher, forceWebsite: Boolean) {
        launcher.animateToAllApps()
        val searchUiManager = launcher.appsView.searchUiManager
        searchUiManager.setDirectFocus(true)
        searchUiManager.editText?.showKeyboard()
    }
}
