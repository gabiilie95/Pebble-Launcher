package com.ilieinc.harborlauncher.update

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Background update work, on JobScheduler so it needs no extra library:
 * - [JOB_CHECK], periodic: checks GitHub, then either downloads right away (unmetered network and "download
 *   automatically" on) and posts "ready to install", or posts "update available".
 * - [JOB_DOWNLOAD], one-off: downloads after the user tapped "Download".
 * - [JOB_FEED], one-off: downloads Harbor Feed from this launcher's release when it is missing or from another one.
 */
class UpdateJobService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = mutableMapOf<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        val context = applicationContext
        val job = scope.launch {
            try {
                when (params.jobId) {
                    JOB_CHECK, JOB_CHECK_NOW -> runCheck(context, params)
                    JOB_DOWNLOAD -> runDownload(context)
                    JOB_FEED -> runFeed(context)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Update job ${params.jobId} failed", e)
            } finally {
                synchronized(running) { running.remove(params.jobId) }
                jobFinished(params, false)
            }
        }
        synchronized(running) { running[params.jobId] = job }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        synchronized(running) { running.remove(params.jobId) }?.cancel()
        // Retry an interrupted download; the periodic check simply runs again later.
        return params.jobId == JOB_DOWNLOAD || params.jobId == JOB_FEED
    }

    override fun onDestroy() {
        scope.coroutineContext[Job]?.cancel()
        super.onDestroy()
    }

    private suspend fun runCheck(context: Context, params: JobParameters) {
        val prefs = UpdatePrefs(context)
        if (!prefs.autoCheck) return
        val candidate = HarborUpdater.check(context) ?: return
        val status = HarborUpdater.status.value
        if (status is HarborUpdater.Status.ReadyToInstall) {
            if (prefs.notifiedKey != candidate.key) {
                prefs.notifiedKey = candidate.key
                UpdateNotifications.showReady(context, status.version)
            }
            return
        }
        if (prefs.autoDownload && isUnmetered(context, params)) {
            if (prefs.notifiedKey == candidate.key + "#failed") return
            download(context, candidate)
        } else if (prefs.notifiedKey != candidate.key) {
            prefs.notifiedKey = candidate.key
            UpdateNotifications.showAvailable(context, candidate)
        }
    }

    /** Downloads Harbor Feed from this launcher's own release and announces it once per release. */
    private suspend fun runFeed(context: Context) {
        val prefs = UpdatePrefs(context)
        val status = FeedUpdater.prepare(context)
        if (status is FeedUpdater.Status.ReadyToInstall && prefs.feedNotifiedTag != status.version) {
            prefs.feedNotifiedTag = status.version
            UpdateNotifications.showFeedReady(context, status.version)
        }
    }

    private suspend fun runDownload(context: Context) {
        val candidate = when (val s = HarborUpdater.status.value) {
            is HarborUpdater.Status.Available -> s.candidate
            else -> HarborUpdater.check(context)
        } ?: return UpdateNotifications.cancel(context)
        download(context, candidate)
    }

    private suspend fun download(context: Context, candidate: com.ilieinc.harborlauncher.update.core.UpdateCandidate) {
        val prefs = UpdatePrefs(context)
        UpdateNotifications.showProgress(context, candidate.displayVersion, 0f)
        var lastPosted = 0L
        val result = HarborUpdater.download(context, candidate) { p ->
            val now = System.currentTimeMillis()
            if (now - lastPosted > 1000) {
                lastPosted = now
                UpdateNotifications.showProgress(context, candidate.displayVersion, p)
            }
        }
        when (result) {
            is HarborUpdater.Status.ReadyToInstall -> {
                prefs.notifiedKey = candidate.key
                UpdateNotifications.showReady(context, result.version)
            }

            is HarborUpdater.Status.SignatureMismatch -> {
                // Don't download the same unusable APK again on every check.
                prefs.notifiedKey = candidate.key + "#failed"
                UpdateNotifications.showSignatureMismatch(context, result.version)
            }

            else -> {
                prefs.notifiedKey = candidate.key
                UpdateNotifications.showAvailable(context, candidate)
            }
        }
    }

    private fun isUnmetered(context: Context, params: JobParameters): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val network = params.network ?: cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    companion object {
        private const val TAG = "UpdateJobService"
        const val JOB_CHECK = 0x4842_0101
        const val JOB_DOWNLOAD = 0x4842_0102
        const val JOB_CHECK_NOW = 0x4842_0103
        const val JOB_FEED = 0x4842_0104

        /** How often the background check runs; a start-up check runs too when the last one is older than this. */
        private val CHECK_INTERVAL_MS = TimeUnit.HOURS.toMillis(6)

        private fun component(context: Context) = ComponentName(context, UpdateJobService::class.java)

        /** Called at app start: restores state and (re)schedules or cancels the periodic check. */
        fun schedule(context: Context) {
            HarborUpdater.restore(context)
            FeedUpdater.refresh(context)
            val js = context.getSystemService(JobScheduler::class.java) ?: return
            if (!UpdatePrefs(context).autoCheck) {
                js.cancel(JOB_CHECK)
                js.cancel(JOB_CHECK_NOW)
                return
            }
            // Harbor Feed should come from the same release as the launcher: fetch it after each launcher update.
            val tag = HarborUpdater.installed.releaseTag
            if (FeedUpdater.needsUpdate(context) && UpdatePrefs(context).feedNotifiedTag != tag) {
                enqueueFeed(context)
            }
            // A periodic job's first run can wait a whole interval (and restarts after every update), so a new
            // release would go unnoticed for hours. Check soon after start when the last check is stale.
            val sinceLast = System.currentTimeMillis() - UpdatePrefs(context).lastCheckedAtMs
            if ((sinceLast !in 0..CHECK_INTERVAL_MS) && js.getPendingJob(JOB_CHECK_NOW) == null) {
                js.schedule(
                    JobInfo.Builder(JOB_CHECK_NOW, component(context))
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                        .setMinimumLatency(TimeUnit.SECONDS.toMillis(30))
                        .build(),
                )
            }
            if (js.getPendingJob(JOB_CHECK) != null) return
            js.schedule(
                JobInfo.Builder(JOB_CHECK, component(context))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPeriodic(CHECK_INTERVAL_MS, TimeUnit.HOURS.toMillis(1))
                    .setPersisted(true)
                    .build(),
            )
        }

        fun reschedule(context: Context) {
            context.getSystemService(JobScheduler::class.java)?.run {
                cancel(JOB_CHECK)
                cancel(JOB_CHECK_NOW)
            }
            schedule(context)
        }

        /** Downloads the Harbor Feed APK matching this launcher (one-off). */
        fun enqueueFeed(context: Context) {
            val js = context.getSystemService(JobScheduler::class.java) ?: return
            if (js.getPendingJob(JOB_FEED) != null) return
            js.schedule(
                JobInfo.Builder(JOB_FEED, component(context))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setMinimumLatency(TimeUnit.SECONDS.toMillis(15))
                    .setBackoffCriteria(TimeUnit.MINUTES.toMillis(1), JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                    .build(),
            )
        }

        fun enqueueDownload(context: Context) {
            val js = context.getSystemService(JobScheduler::class.java) ?: return
            js.schedule(
                JobInfo.Builder(JOB_DOWNLOAD, component(context))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setBackoffCriteria(TimeUnit.MINUTES.toMillis(1), JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                    .build(),
            )
        }
    }
}
