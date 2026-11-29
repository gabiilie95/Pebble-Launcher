package com.ilieinc.harborlauncher.onboarding

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import com.ilieinc.harborlauncher.layoutimport.onboarding.LayoutImportOnboarding
import com.ilieinc.harborlauncher.ui.preferences.PreferenceActivity
import com.ilieinc.harborlauncher.ui.preferences.navigation.HarborSetupRoute

/**
 * Harbor's first-run setup (welcome, sign in, choose a group, restore or import). It opens full
 * screen once, a moment after the home screen first appears, and never again; Settings › Cloud sync
 * › Run setup again opens it on demand.
 *
 * Installs that already went through the older one-step "import your home screen" offer count as
 * set up, so an update does not suddenly show it.
 */
object HarborSetup {
    private const val PREFS = "harbor_onboarding"
    private const val KEY_DONE = "setup_done"
    private const val DELAY_MS = 1_200L

    fun shouldShow(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return !prefs.getBoolean(KEY_DONE, false) && LayoutImportOnboarding.shouldOffer(context)
    }

    fun markDone(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_DONE, true).apply()
        // The setup includes the import offer, so the old one-step offer must not follow it.
        LayoutImportOnboarding.markOffered(context)
    }

    /** Called from the launcher's onCreate. */
    fun maybeShow(activity: Activity) {
        if (!shouldShow(activity)) return
        Handler(Looper.getMainLooper()).postDelayed({
            if (activity.isFinishing || activity.isDestroyed || !shouldShow(activity)) return@postDelayed
            // Marked before it opens: if a restore restarts the launcher midway, setup is not shown again.
            markDone(activity)
            activity.startActivity(PreferenceActivity.createIntent(activity, HarborSetupRoute))
        }, DELAY_MS)
    }
}
