package com.ilieinc.harborlauncher.ui.preferences.destinations

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.android.launcher3.BuildConfig
import com.android.launcher3.R
import com.ilieinc.harborlauncher.ui.preferences.LocalIsExpandedScreen
import com.ilieinc.harborlauncher.ui.preferences.components.controls.ClickablePreference
import com.ilieinc.harborlauncher.ui.preferences.components.controls.SwitchPreference
import com.ilieinc.harborlauncher.ui.preferences.components.controls.WarningPreference
import com.ilieinc.harborlauncher.ui.preferences.components.layout.PreferenceGroup
import com.ilieinc.harborlauncher.ui.preferences.components.layout.PreferenceLayout
import com.ilieinc.harborlauncher.update.FeedUpdater
import com.ilieinc.harborlauncher.update.HarborUpdater
import com.ilieinc.harborlauncher.update.HarborUpdater.Reason
import com.ilieinc.harborlauncher.update.HarborUpdater.Status
import com.ilieinc.harborlauncher.update.UpdateInstallActivity
import com.ilieinc.harborlauncher.update.UpdateJobService
import com.ilieinc.harborlauncher.update.UpdateNotifications
import com.ilieinc.harborlauncher.update.UpdatePrefs
import kotlinx.coroutines.launch

/** [Harbor] Settings → App updates: status, "check now", and the background update settings. */
@Composable
fun AppUpdatesPreferences(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { UpdatePrefs(context) }
    val status by HarborUpdater.status.collectAsState()
    val feedStatus by FeedUpdater.status.collectAsState()

    var autoCheck by remember { mutableStateOf(prefs.autoCheck) }
    var autoDownload by remember { mutableStateOf(prefs.autoDownload) }
    var prereleases by remember { mutableStateOf(prefs.includePrereleases) }
    // Re-read the notification permission when coming back from system settings.
    var resumeCount by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumeCount++
        onPauseOrDispose { }
    }
    val canNotify = remember(resumeCount) {
        // Never show "ready to install" for an APK that is no longer there.
        HarborUpdater.dropIfMissing(context)
        UpdateNotifications.canPost(context)
    }
    val feedVersion = remember(resumeCount) {
        FeedUpdater.refresh(context)
        FeedUpdater.installedVersion(context)
    }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        resumeCount++
    }

    PreferenceLayout(
        label = stringResource(R.string.app_updates_label),
        backArrowVisible = !LocalIsExpandedScreen.current,
        modifier = modifier,
    ) {
        val installed = HarborUpdater.installed
        val installedLabel = when {
            installed.isDevBuild -> stringResource(
                R.string.app_updates_installed_dev,
                if (installed.runNumber > 0) installed.runNumber.toString() else installed.commit,
            )

            installed.releaseTag.isNotBlank() -> installed.releaseTag

            else -> stringResource(R.string.app_updates_installed_local, installed.commit)
        }
        PreferenceGroup(
            description = stringResource(if (installed.isDevBuild) R.string.app_updates_track_dev else R.string.app_updates_track_release),
        ) {
            ClickablePreference(
                label = stringResource(R.string.app_updates_check_now),
                subtitle = stringResource(R.string.app_updates_installed, installedLabel) + "\n" + statusText(status, prefs.lastCheckedAtMs),
                onClick = {
                    if (status !is Status.Checking && status !is Status.Downloading) {
                        scope.launch { HarborUpdater.check(context) }
                    }
                },
            )
            when (val s = status) {
                is Status.Available -> ClickablePreference(
                    label = stringResource(R.string.app_updates_download),
                    subtitle = s.candidate.asset.name,
                    onClick = {
                        // Download in a job so it survives leaving this screen.
                        UpdateJobService.enqueueDownload(context)
                    },
                )

                is Status.ReadyToInstall -> {
                    ClickablePreference(
                        label = stringResource(R.string.app_updates_install),
                        onClick = {
                            context.startActivity(Intent(context, UpdateInstallActivity::class.java))
                        },
                    )
                    ClickablePreference(
                        label = stringResource(R.string.app_updates_discard),
                        onClick = { HarborUpdater.clearDownload(context) },
                    )
                }

                is Status.SignatureMismatch -> WarningPreference(text = stringResource(R.string.app_updates_signature_mismatch))

                else -> Unit
            }
        }

        if (!installed.isDevBuild && installed.releaseTag.isNotBlank()) {
            PreferenceGroup {
                val needsFeed = FeedUpdater.needsUpdate(context)
                ClickablePreference(
                    label = stringResource(R.string.app_updates_feed_label),
                    subtitle = when {
                        !needsFeed -> stringResource(R.string.app_updates_feed_up_to_date, installed.releaseTag)
                        feedStatus is FeedUpdater.Status.Working -> stringResource(R.string.app_updates_feed_working)
                        feedStatus is FeedUpdater.Status.ReadyToInstall -> stringResource(R.string.app_updates_feed_ready)
                        feedStatus is FeedUpdater.Status.Failed -> stringResource(R.string.app_updates_feed_failed)
                        feedVersion == null -> stringResource(R.string.app_updates_feed_missing)
                        else -> stringResource(R.string.app_updates_feed_outdated, feedVersion)
                    },
                    onClick = {
                        when {
                            !needsFeed -> com.ilieinc.harborlauncher.HarborFeed.openStatus(context)

                            feedStatus is FeedUpdater.Status.ReadyToInstall -> context.startActivity(
                                Intent(context, UpdateInstallActivity::class.java).putExtra(UpdateInstallActivity.EXTRA_FEED, true),
                            )

                            feedStatus !is FeedUpdater.Status.Working -> scope.launch {
                                if (FeedUpdater.prepare(context) is FeedUpdater.Status.ReadyToInstall) {
                                    context.startActivity(
                                        Intent(context, UpdateInstallActivity::class.java).putExtra(UpdateInstallActivity.EXTRA_FEED, true),
                                    )
                                }
                            }
                        }
                    },
                )
            }
        }

        if (autoCheck && !canNotify) {
            PreferenceGroup {
                ClickablePreference(
                    label = stringResource(R.string.app_updates_notifications_off),
                    subtitle = stringResource(R.string.app_updates_notifications_off_description),
                    onClick = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
                        ) {
                            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            context.startActivity(
                                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                            )
                        }
                    },
                )
            }
        }

        PreferenceGroup(heading = stringResource(R.string.app_updates_settings_heading)) {
            SwitchPreference(
                checked = autoCheck,
                onCheckedChange = {
                    autoCheck = it
                    prefs.autoCheck = it
                    UpdateJobService.reschedule(context)
                },
                label = stringResource(R.string.app_updates_auto_check),
                description = stringResource(R.string.app_updates_auto_check_description),
            )
            SwitchPreference(
                checked = autoDownload,
                onCheckedChange = {
                    autoDownload = it
                    prefs.autoDownload = it
                },
                label = stringResource(R.string.app_updates_auto_download),
                description = stringResource(R.string.app_updates_auto_download_description),
                enabled = autoCheck,
            )
            if (!installed.isDevBuild) {
                SwitchPreference(
                    checked = prereleases,
                    onCheckedChange = {
                        prereleases = it
                        prefs.includePrereleases = it
                        prefs.notifiedKey = null
                        scope.launch { HarborUpdater.check(context) }
                    },
                    label = stringResource(R.string.app_updates_prereleases),
                    description = stringResource(R.string.app_updates_prereleases_description),
                )
            }
            ClickablePreference(
                label = stringResource(R.string.app_updates_open_releases),
                subtitle = HarborUpdater.repo,
                onClick = {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, "https://github.com/${BuildConfig.HARBOR_UPDATE_REPO}/releases".toUri())
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                },
            )
        }
    }
}

@Composable
private fun statusText(status: Status, lastCheckedAtMs: Long): String = when (status) {
    Status.Idle -> if (lastCheckedAtMs > 0) {
        stringResource(R.string.app_updates_status_up_to_date, relative(lastCheckedAtMs))
    } else {
        stringResource(R.string.app_updates_status_idle)
    }

    Status.Checking -> stringResource(R.string.app_updates_status_checking)

    is Status.UpToDate -> stringResource(R.string.app_updates_status_up_to_date, relative(status.checkedAtMs))

    is Status.Available -> stringResource(R.string.app_updates_status_available, status.candidate.displayVersion)

    is Status.Downloading -> stringResource(R.string.app_updates_status_downloading, status.candidate.displayVersion, (status.progress * 100).toInt())

    is Status.ReadyToInstall -> stringResource(R.string.app_updates_status_ready, status.version)

    is Status.SignatureMismatch -> stringResource(R.string.app_updates_notif_mismatch_title, status.version)

    is Status.Failed -> stringResource(
        when (status.reason) {
            Reason.NOT_FOUND -> R.string.app_updates_failed_not_found
            Reason.NETWORK -> R.string.app_updates_failed_network
            Reason.CORRUPT -> R.string.app_updates_failed_corrupt
            Reason.OTHER -> R.string.app_updates_failed_other
        },
    )
}

private fun relative(ms: Long): String = DateUtils.getRelativeTimeSpanString(ms, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
