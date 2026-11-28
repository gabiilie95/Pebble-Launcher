package com.ilieinc.harborlauncher.qsb.providers

import com.android.launcher3.R
import com.ilieinc.harborlauncher.qsb.ThemingMethod

data object Startpage : QsbSearchProvider(
    id = "startpage",
    name = R.string.search_provider_startpage,
    icon = R.drawable.ic_startpage,
    themingMethod = ThemingMethod.TINT,
    packageName = "com.startpage.app",
    className = "org.chromium.chrome.browser.searchwidget.SearchActivity",
    website = "https://startpage.com/?segment=startpage.lawnchair",
    sponsored = false,
)
