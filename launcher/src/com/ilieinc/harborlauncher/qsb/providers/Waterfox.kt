package com.ilieinc.harborlauncher.qsb.providers

import android.content.Intent
import com.android.launcher3.R
import com.ilieinc.harborlauncher.qsb.ThemingMethod

data object Waterfox : QsbSearchProvider(
    id = "Waterfox",
    name = R.string.search_provider_waterfox,
    icon = R.drawable.ic_waterfox,
    themedIcon = R.drawable.ic_waterfox_tinted,
    themingMethod = ThemingMethod.TINT,
    packageName = "net.waterfox.android.release",
    action = "org.mozilla.fenix.OPEN_TAB",
    className = "org.mozilla.fenix.IntentReceiverActivity",
    website = "https://github.com/BrowserWorks/Waterfox",
    type = QsbSearchProviderType.APP,
    supportVoiceIntent = false,
)
