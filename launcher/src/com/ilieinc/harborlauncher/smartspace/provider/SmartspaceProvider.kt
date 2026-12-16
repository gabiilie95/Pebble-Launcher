package com.ilieinc.harborlauncher.smartspace.provider

import android.app.Activity
import android.content.Context
import com.android.launcher3.R
import com.android.launcher3.dagger.ApplicationContext
import com.android.launcher3.dagger.LauncherAppComponent
import com.android.launcher3.dagger.LauncherAppSingleton
import com.android.launcher3.util.DaggerSingletonObject
import com.android.launcher3.util.SafeCloseable
import com.ilieinc.harborlauncher.smartspace.model.SmartspaceAction
import com.ilieinc.harborlauncher.smartspace.model.SmartspaceTarget
import com.ilieinc.harborlauncher.ui.preferences.PreferenceActivity
import com.ilieinc.harborlauncher.ui.preferences.navigation.Smartspace
import com.ilieinc.harborlauncher.util.dropWhileBusy
import javax.inject.Inject
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn

@LauncherAppSingleton
class SmartspaceProvider @Inject constructor(
    @ApplicationContext private val context: Context,
) : SafeCloseable {

    val dataSources = listOf(
        SmartspaceWidgetReader(context),
        BatteryStatusProvider(context),
        TorchProvider(context),
        NowPlayingProvider(context),
        // [Harbor] Pixel-style sources
        WeatherProvider(context),
        CalendarEventsProvider(context),
        TimerProvider(context),
        OnboardingProvider(context),
    )

    private val state = dataSources
        .map { it.targets }
        .reduce { acc, flow -> flow.combine(acc) { a, b -> a + b } }
        .map { it.copy(targets = mergeWeatherTargets(it.targets)) } // [Harbor] one date card
        .shareIn(
            MainScope(),
            SharingStarted.WhileSubscribed(),
            replay = 1,
        )
    val targets = state
        .map {
            if (it.requiresSetup.isNotEmpty()) {
                listOf(setupTarget) + it.targets
            } else {
                it.targets
            }
        }
    val previewTargets = state
        .map { it.targets }

    private val setupTarget = SmartspaceTarget(
        id = "smartspaceSetup",
        headerAction = SmartspaceAction(
            id = "smartspaceSetupAction",
            title = context.getString(R.string.smartspace_requires_setup),
            intent = PreferenceActivity.createIntent(context, Smartspace),
        ),
        score = 999f,
        featureType = SmartspaceTarget.FeatureType.FEATURE_TIPS,
    )

    suspend fun startSetup(activity: Activity) {
        state
            .map { it.requiresSetup }
            .dropWhileBusy()
            .collect { sources ->
                sources.forEach {
                    // [Harbor] Check again right before asking. Several sources share one setup
                    // (Now Playing and Timers both need notification access), and the list was
                    // captured before the user went to Settings, so a source that is already set up
                    // would otherwise show its "notification access" dialog one more time.
                    if (!it.requiresSetup()) {
                        it.restart()
                        return@forEach
                    }
                    it.startSetup(activity)
                    it.onSetupDone()
                }
            }
    }

    /**
     * [Harbor] Restarts the sources that asked for setup but no longer need it, for example after
     * notification access was turned on from Settings. A source only checks its setup when it
     * starts, so without this the "Tap to set up" card stays until the launcher restarts.
     */
    suspend fun refreshSetup() {
        val sources = state.replayCache.firstOrNull()?.requiresSetup ?: return
        sources.forEach {
            if (!it.requiresSetup()) it.restart()
        }
    }

    override fun close() {
        TODO("Not yet implemented")
    }

    companion object {
        @JvmField val INSTANCE = DaggerSingletonObject(LauncherAppComponent::getSmartspaceProvider)
    }
}
