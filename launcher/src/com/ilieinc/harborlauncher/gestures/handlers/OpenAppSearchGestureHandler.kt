package com.ilieinc.harborlauncher.gestures.handlers

import android.content.Context
import com.ilieinc.harborlauncher.HarborLauncher
import com.ilieinc.harborlauncher.animateToAllApps

class OpenAppSearchGestureHandler(context: Context) : GestureHandler(context) {

    override suspend fun onTrigger(launcher: HarborLauncher) {
        val searchUiManager = launcher.appsView.searchUiManager
        searchUiManager.setDirectFocus(true)
        searchUiManager.editText?.showKeyboard()
        launcher.animateToAllApps()
    }
}
