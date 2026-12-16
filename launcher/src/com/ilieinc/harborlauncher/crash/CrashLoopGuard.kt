package com.ilieinc.harborlauncher.crash

import android.content.Context
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import androidx.core.content.edit
import com.android.launcher3.BuildConfig
import com.android.launcher3.R
import com.google.firebase.crashlytics.FirebaseCrashlytics
import com.ilieinc.harborlauncher.sync.CloudBackup
import com.ilieinc.harborlauncher.sync.FirebaseConfig
import com.ilieinc.harborlauncher.sync.SyncPrefs
import com.ilieinc.harborlauncher.sync.WallpaperSyncManager
import com.ilieinc.harborlauncher.sync.core.CrashLoopRules
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.runBlocking

/**
 * Gets Harbor out of a crash loop on its own.
 *
 * Every crash is written down (its time, and its stack trace for the person to copy). When Harbor has crashed
 * several times right after starting ([CrashLoopRules]), the next start runs in safe mode before anything else
 * of Harbor's starts: layout and wallpaper sync are paused, and when a layout from the cloud was applied just
 * before the crashes began, this device's layout from before it is put back. Settings › Cloud sync then says
 * what happened, offers the crash details to copy, and sync can be turned back on from there.
 *
 * This works without notifications, which a fresh install may not be allowed to show, and next to
 * Crashlytics ([CrashReporting]), which still gets every crash.
 */
object CrashLoopGuard {

    private const val TAG = "CrashLoopGuard"
    private const val PREFS = "harbor_crash_loop"
    private const val KEY_CRASHES = "crashes"
    private const val KEY_LAST_REPORT = "last_report"
    private const val KEY_SAFE_MODE_AT = "safe_mode_at"
    private const val KEY_SAFE_MODE_REPORT = "safe_mode_report"
    private const val KEY_RESTORED_LAYOUT = "restored_layout"
    private const val MAX_REPORT_CHARS = 16_000

    /** What safe mode did, for the notice in Settings › Cloud sync. */
    data class SafeMode(val atMs: Long, val restoredLayout: Boolean, val report: String?)

    /**
     * Records every uncaught crash, then hands it on. Install it from Application.attachBaseContext, before
     * anything else of the app runs; [context] is that base context (the application context is not ready yet).
     * Crashes the Firestore guard restarts from quietly never get here: they go to Crashlytics as non-fatals.
     */
    fun install(context: Context) {
        val app = context
        val next = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val report = record(app, thread, throwable)
                // Shown from its own process, which outlives this one (see CrashReportActivity).
                app.startActivity(CrashReportActivity.intent(app, report))
            }
            next?.uncaughtException(thread, throwable)
        }
    }

    /**
     * For an error Harbor caught instead of crashing (see CloudSyncManager's scope): logged, sent to Crashlytics as
     * a non-fatal, and kept as the last report so it can still be copied.
     */
    fun reportHandled(context: Context, tag: String, throwable: Throwable) {
        Log.e(tag, "unexpected error, kept Harbor running", throwable)
        runCatching { if (FirebaseConfig.isConfigured) FirebaseCrashlytics.getInstance().recordException(throwable) }
        runCatching {
            prefs(context).edit { putString(KEY_LAST_REPORT, describe(Thread.currentThread(), throwable, System.currentTimeMillis(), -1)) }
        }
    }

    /** The text of a crash report: build, device, time, thread and stack trace. */
    private fun describe(thread: Thread, throwable: Throwable, now: Long, uptime: Long): String = buildString {
        append("Harbor ").append(BuildConfig.VERSION_NAME).append(" (").append(BuildConfig.VERSION_CODE).append(", ")
        append(BuildConfig.FLAVOR_channel).append(' ').append(BuildConfig.BUILD_TYPE).append(", ")
        append(BuildConfig.COMMIT_HASH).append(")\n")
        append("Android ").append(android.os.Build.VERSION.RELEASE).append(", ").append(android.os.Build.MODEL).append('\n')
        append(DateFormat.getDateTimeInstance().format(Date(now)))
        if (uptime >= 0) append(", ").append(uptime / 1000).append(" s after start")
        append('\n')
        append("Thread: ").append(thread.name).append("\n\n")
        append(throwable.stackTraceToString())
    }.take(MAX_REPORT_CHARS)

    private fun record(context: Context, thread: Thread, throwable: Throwable): String {
        val now = System.currentTimeMillis()
        val uptime = SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()
        val prefs = prefs(context)
        val history = CrashLoopRules.recordCrash(CrashLoopRules.decode(prefs.getString(KEY_CRASHES, null)), now, uptime)
        val report = describe(thread, throwable, now, uptime)
        // commit, not apply: the process is about to die.
        prefs.edit(commit = true) {
            putString(KEY_CRASHES, CrashLoopRules.encode(history))
            putString(KEY_LAST_REPORT, report)
        }
        return report
    }

    /**
     * Call from Application.onCreate before cloud sync, wallpaper sync or the launcher start. Enters safe mode
     * when the recorded crashes are a loop. Returns true when it did.
     */
    fun recoverIfLooping(context: Context): Boolean {
        val app = context.applicationContext
        val prefs = prefs(app)
        val history = CrashLoopRules.decode(prefs.getString(KEY_CRASHES, null))
        if (!CrashLoopRules.isLoop(history)) return false
        Log.w(TAG, "Harbor crashed ${history.size} times right after starting; starting in safe mode")
        // The crashes themselves reach Crashlytics on their own; this marks that they were a loop, so the crash
        // check can put loops first. Only the count goes with it.
        runCatching {
            if (FirebaseConfig.isConfigured) {
                FirebaseCrashlytics.getInstance().recordException(CrashLoopException(history.size))
            }
        }
        // Written first, so that a crash during the recovery below does not start it all over again.
        prefs.edit(commit = true) {
            remove(KEY_CRASHES)
            putLong(KEY_SAFE_MODE_AT, System.currentTimeMillis())
            putString(KEY_SAFE_MODE_REPORT, prefs.getString(KEY_LAST_REPORT, null))
            putBoolean(KEY_RESTORED_LAYOUT, false)
        }

        val syncPrefs = SyncPrefs(app)
        runCatching {
            syncPrefs.enabled = false
            WallpaperSyncManager.pauseBeforeStart(app)
        }.onFailure { Log.w(TAG, "could not pause sync", it) }

        var restored = false
        if (CrashLoopRules.shouldRestorePreviousLayout(history, syncPrefs.layoutAppliedAtMs, CloudBackup.hasBeforeApply(app))) {
            restored = runCatching {
                val previous = CloudBackup.readBeforeApply(app)
                previous != null && runBlocking { CloudBackup.apply(app, previous) }
            }.onFailure { Log.w(TAG, "could not put the previous layout back", it) }.getOrDefault(false)
            if (restored) {
                // Not synced with the group any more: when sync is turned back on, Harbor asks which layout to keep.
                syncPrefs.save(syncPrefs.load().copy(baseRevision = 0, fingerprint = null, settlePending = false))
                syncPrefs.layoutAppliedAtMs = 0
                prefs.edit(commit = true) { putBoolean(KEY_RESTORED_LAYOUT, true) }
            }
        }

        runCatching {
            val text = if (restored) R.string.crash_loop_toast_restored else R.string.crash_loop_toast
            Toast.makeText(app, text, Toast.LENGTH_LONG).show()
        }
        return true
    }

    /** Safe mode's notice, until the person dismisses it. */
    fun safeMode(context: Context): SafeMode? {
        val prefs = prefs(context)
        val at = prefs.getLong(KEY_SAFE_MODE_AT, 0)
        if (at == 0L) return null
        return SafeMode(at, prefs.getBoolean(KEY_RESTORED_LAYOUT, false), prefs.getString(KEY_SAFE_MODE_REPORT, null))
    }

    fun dismissSafeMode(context: Context) {
        prefs(context).edit {
            remove(KEY_SAFE_MODE_AT)
            remove(KEY_SAFE_MODE_REPORT)
            remove(KEY_RESTORED_LAYOUT)
        }
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/** Recorded as a non-fatal when Harbor enters safe mode; see [CrashLoopGuard.recoverIfLooping]. */
class CrashLoopException(crashes: Int) :
    RuntimeException("Harbor crashed $crashes times right after starting and entered safe mode")
