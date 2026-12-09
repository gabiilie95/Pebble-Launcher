package com.ilieinc.harborlauncher

import com.android.launcher3.Launcher
import com.android.launcher3.LauncherState
import com.ilieinc.harborlauncher.allapps.SearchKeyboard

/**
 * [Harbor] Opens the app drawer search with the keyboard already showing, like Pixel Launcher does when you tap the
 * home screen search bar.
 *
 * The keyboard slides up together with the drawer (a controlled IME animation in [SearchBarStateHandler]). Once the
 * drawer has finished opening, the keyboard is requested again in case the IME ignored the controlled animation, for
 * example on Android 10 or with keyboards that don't support it.
 */
suspend fun Launcher.openSearchWithKeyboard() {
    val searchUiManager = appsView.searchUiManager
    searchUiManager.setDirectFocus(true)

    if (isInState(LauncherState.ALL_APPS)) {
        searchUiManager.editText?.let { SearchKeyboard.show(it) }
        return
    }

    (this as? HarborLauncher)?.searchBarStateHandler?.requestKeyboardOnNextOpen()
    animateToAllApps()

    if (isInState(LauncherState.ALL_APPS)) {
        val editText = searchUiManager.editText ?: return
        // Post so this runs after the state change has settled and the search field is laid out and focusable.
        editText.post { SearchKeyboard.show(editText) }
    }
}
