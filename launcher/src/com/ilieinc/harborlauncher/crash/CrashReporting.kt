package com.ilieinc.harborlauncher.crash

import android.content.Context
import android.util.Log
import com.android.launcher3.BuildConfig
import com.google.firebase.crashlytics.FirebaseCrashlytics
import com.ilieinc.harborlauncher.sync.FirebaseConfig

/**
 * Crash reports through Firebase Crashlytics, with no personal data.
 *
 * What a report holds: the stack trace, the device model, Android version, free memory and disk, the Harbor
 * version, and Crashlytics' random installation ID. Harbor never calls `setUserId`, never logs breadcrumbs and
 * sets only the build keys below, so no account, email, sync group or home screen content goes with a crash.
 * There is no Analytics SDK, and the manifest turns Analytics and the advertising ID off as well.
 *
 * Collection is off in the manifest and switched on here from the user's setting (Settings → About → Send
 * crash reports), so turning it off stops reports from the next crash on and deletes any not yet sent.
 * Builds without Firebase configured do nothing.
 */
object CrashReporting {

    private const val TAG = "CrashReporting"
    private const val PREFS = "harbor_crash_reporting"
    private const val KEY_ENABLED = "enabled"

    /** True when this build can send crash reports at all. */
    val isAvailable: Boolean get() = FirebaseConfig.isConfigured

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
        apply(context)
    }

    /** Called once from [com.ilieinc.harborlauncher.HarborApp.onCreate]. */
    fun init(context: Context) {
        apply(context)
    }

    private fun apply(context: Context) {
        runCatching {
            if (!FirebaseConfig.ensureInitialized(context)) return
            val crashlytics = FirebaseCrashlytics.getInstance()
            val enabled = isEnabled(context)
            crashlytics.setCrashlyticsCollectionEnabled(enabled)
            if (enabled) {
                // Build facts only. Never add anything about the user, their accounts or their layout here.
                crashlytics.setCustomKey("channel", BuildConfig.FLAVOR_channel)
                crashlytics.setCustomKey("build_type", BuildConfig.BUILD_TYPE)
                crashlytics.setCustomKey("commit", BuildConfig.COMMIT_HASH)
            } else {
                crashlytics.deleteUnsentReports()
            }
        }.onFailure { Log.w(TAG, "Could not set up crash reporting", it) }
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
