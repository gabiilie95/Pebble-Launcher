package com.ilieinc.harborlauncher.icons

import android.content.Context
import com.android.launcher3.LauncherPrefs
import com.android.launcher3.concurrent.annotations.Ui
import com.android.launcher3.dagger.ApplicationContext
import com.android.launcher3.dagger.LauncherAppSingleton
import com.android.launcher3.graphics.ThemeManager
import com.android.launcher3.util.DaggerSingletonTracker
import com.android.launcher3.util.LooperExecutor
import com.ilieinc.harborlauncher.preferences.PreferenceManager
import com.ilieinc.harborlauncher.preferences2.PreferenceManager2
import dagger.Module
import dagger.Provides

@Module
class ThemeManagerModule {

    @Provides
    @LauncherAppSingleton
    fun provideThemeManager(
        @ApplicationContext context: Context,
        @Ui uiExecutor: LooperExecutor,
        prefs: LauncherPrefs,
        lifecycle: DaggerSingletonTracker,
        iconControllerFactory: ThemeManager.IconControllerFactory,
        prefs2: PreferenceManager2,
        prefs1: PreferenceManager,
    ): ThemeManager {
        return HarborThemeManager(
            context = context,
            uiExecutor = uiExecutor,
            prefs = prefs,
            lifecycle = lifecycle,
            iconControllerFactory = iconControllerFactory,
            prefs2 = prefs2,
            prefs1 = prefs1,
        )
    }
}
