package com.ilieinc.harborlauncher.onboarding

import android.app.Activity
import android.content.Context
import android.content.Intent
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
    private const val KEY_RESUME_STEP = "resume_step"
    private const val KEY_RESUME_UNTIL = "resume_until"

    /** How long after asking for the home role the launcher still reopens setup when it comes up. */
    private const val RESUME_WINDOW_MS = 5 * 60_000L

    fun shouldShow(context: Context): Boolean {
        val prefs = prefs(context)
        return !prefs.getBoolean(KEY_DONE, false) && LayoutImportOnboarding.shouldOffer(context)
    }

    fun markDone(context: Context) {
        prefs(context).edit().putBoolean(KEY_DONE, true).apply()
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
            activity.startActivity(setupIntent(activity))
        }, DELAY_MS)
    }

    /**
     * Setup runs in its own task, so it is not cleared when the home task is reset (becoming the default home
     * app brings the home screen forward, and the launcher is singleTask with clearTaskOnLaunch).
     */
    private fun setupIntent(context: Context): Intent =
        PreferenceActivity.createIntent(context, HarborSetupRoute).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /**
     * Called just before setup asks to become the default home app. When the system then sends the person to
     * the home screen instead of back to setup (or setup was closed on the way), the launcher reopens setup at
     * [step] the next time it comes up, see [maybeResume].
     */
    fun expectReturn(context: Context, step: String) {
        prefs(context).edit()
            .putString(KEY_RESUME_STEP, step)
            .putLong(KEY_RESUME_UNTIL, System.currentTimeMillis() + RESUME_WINDOW_MS)
            .apply()
    }

    /** Setup is back on screen (or was left on purpose): the launcher must not reopen it. */
    fun clearReturn(context: Context) {
        prefs(context).edit().remove(KEY_RESUME_STEP).remove(KEY_RESUME_UNTIL).apply()
    }

    /** The step to open setup at, once, when the launcher reopened it after the home app step. */
    fun takeResumeStep(context: Context): String? {
        val step = pendingResumeStep(context)
        clearReturn(context)
        return step
    }

    private fun pendingResumeStep(context: Context): String? {
        val prefs = prefs(context)
        val step = prefs.getString(KEY_RESUME_STEP, null) ?: return null
        return step.takeIf { System.currentTimeMillis() < prefs.getLong(KEY_RESUME_UNTIL, 0L) }
    }

    /** Called from the launcher's onResume: brings setup back after the home app step sent the person home. */
    fun maybeResume(activity: Activity) {
        if (pendingResumeStep(activity) == null) {
            clearReturn(activity)
            return
        }
        // CLEAR_TASK replaces a setup left behind in its task; the new one opens at the saved step.
        activity.startActivity(setupIntent(activity).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK))
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
