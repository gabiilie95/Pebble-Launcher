package com.ilieinc.harborlauncher.sync

import android.app.ActivityManager
import android.content.Context
import android.util.Log
import com.google.firebase.crashlytics.FirebaseCrashlytics
import com.ilieinc.harborlauncher.sync.core.LocalDataRules
import com.ilieinc.harborlauncher.util.restartLauncher
import kotlin.system.exitProcess

/**
 * Keeps a Cloud Firestore failure from showing a crash dialog.
 *
 * When Firestore hits an internal error (for example its cache file went away under it) it rethrows on
 * the main thread, and nothing in the app can catch that. The process cannot carry on, so this restarts
 * Harbor quietly instead: Firestore reopens its cache on the next start. A crash that repeats within
 * [MIN_INTERVAL_MS] goes to the normal handler, so it still produces a bug report instead of looping.
 */
object FirestoreCrashGuard {

    private const val TAG = "FirestoreCrashGuard"
    private const val PREFS = "harbor_firestore_guard"
    private const val KEY_LAST_RECOVERY = "last_recovery_ms"
    private const val MIN_INTERVAL_MS = 60_000L

    fun install(context: Context) {
        val app = context.applicationContext
        val next = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            if (runCatching { shouldRecover(app, throwable) }.getOrDefault(false)) {
                Log.e(TAG, "Cloud Firestore failed, restarting Harbor", throwable)
                // Quiet for the person, not for the developer: Crashlytics sends it as a non-fatal on the next start.
                runCatching { if (FirebaseConfig.isConfigured) FirebaseCrashlytics.getInstance().recordException(throwable) }
                runCatching { if (isForeground()) restartLauncher(app) }
                exitProcess(0)
            }
            next?.uncaughtException(thread, throwable)
        }
    }

    private fun shouldRecover(context: Context, throwable: Throwable): Boolean {
        if (!LocalDataRules.isFirestoreInternalError(causeMessages(throwable))) return false
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (!LocalDataRules.shouldRecoverQuietly(now, prefs.getLong(KEY_LAST_RECOVERY, 0L), MIN_INTERVAL_MS)) return false
        // commit, not apply: the process exits right after this.
        prefs.edit().putLong(KEY_LAST_RECOVERY, now).commit()
        return true
    }

    private fun causeMessages(throwable: Throwable): List<String?> = generateSequence(throwable) { it.cause.takeIf { cause -> cause !== it } }.take(10).map { it.message }.toList()

    private fun isForeground(): Boolean {
        val state = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(state)
        return state.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }
}
