package com.ilieinc.harborlauncher.gestures.handlers

import android.content.Context
import com.ilieinc.harborlauncher.HarborLauncher
import com.ilieinc.harborlauncher.animateToAllApps

class OpenAppDrawerGestureHandler(context: Context) : GestureHandler(context) {

    override suspend fun onTrigger(launcher: HarborLauncher) {
        launcher.animateToAllApps()
    }
}
