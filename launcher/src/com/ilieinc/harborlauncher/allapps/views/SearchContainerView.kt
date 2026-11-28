package com.ilieinc.harborlauncher.allapps.views

import android.content.Context
import android.util.AttributeSet
import com.android.launcher3.allapps.LauncherAllAppsContainerView
import com.ilieinc.harborlauncher.search.HarborSearchUiDelegate

class SearchContainerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : LauncherAllAppsContainerView(context, attrs, defStyleAttr) {

    override fun createSearchUiDelegate() = HarborSearchUiDelegate(this)
}
