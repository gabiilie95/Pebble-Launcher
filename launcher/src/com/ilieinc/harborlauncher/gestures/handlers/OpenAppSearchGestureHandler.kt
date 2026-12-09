package com.ilieinc.harborlauncher.gestures.handlers

import android.content.Context
import com.ilieinc.harborlauncher.HarborLauncher
import com.ilieinc.harborlauncher.openSearchWithKeyboard

class OpenAppSearchGestureHandler(context: Context) : GestureHandler(context) {

    override suspend fun onTrigger(launcher: HarborLauncher) {
        // [Harbor] Show the keyboard together with the drawer.
        launcher.openSearchWithKeyboard()
    }
}
