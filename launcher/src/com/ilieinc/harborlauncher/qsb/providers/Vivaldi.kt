package com.ilieinc.harborlauncher.qsb.providers

import com.android.launcher3.R
import com.ilieinc.harborlauncher.qsb.ThemingMethod

data object Vivaldi : QsbSearchProvider(
    id = "vivaldi",
    name = R.string.search_provider_vivaldi,
    icon = R.drawable.ic_vivaldi,
    themedIcon = R.drawable.ic_vivaldi_tinted,
    themingMethod = ThemingMethod.TINT,
    packageName = "com.vivaldi.browser",
    className = "org.chromium.chrome.browser.searchwidget.SearchWidgetProviderActivity",
    website = "https://vivaldi.com/",
)
