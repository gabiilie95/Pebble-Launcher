package com.ilieinc.harborlauncher.layoutimport.onboarding

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import com.ilieinc.harborlauncher.ui.preferences.PreferenceActivity
import com.ilieinc.harborlauncher.ui.preferences.navigation.LayoutImportWelcome

/**
 * First-run step: offer once to bring the home screen over from the previous launcher. It is shown
 * a moment after the home screen first appears, so the launcher is visible behind it, and never again
 * after that (Settings → Import from screenshots stays available).
 */
object LayoutImportOnboarding {
    private const val PREFS = "harbor_onboarding"
    private const val KEY_OFFERED = "layout_import_offered"
    private const val DELAY_MS = 1_500L

    fun shouldOffer(context: Context): Boolean = !context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_OFFERED, false)

    fun markOffered(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_OFFERED, true).apply()
    }

    /** Called from the launcher's onCreate. */
    fun maybeShow(activity: Activity) {
        if (!shouldOffer(activity)) return
        Handler(Looper.getMainLooper()).postDelayed({
            if (activity.isFinishing || activity.isDestroyed || !shouldOffer(activity)) return@postDelayed
            markOffered(activity)
            activity.startActivity(PreferenceActivity.createIntent(activity, LayoutImportWelcome))
        }, DELAY_MS)
    }
}
