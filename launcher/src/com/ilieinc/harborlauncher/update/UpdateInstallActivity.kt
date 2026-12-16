package com.ilieinc.harborlauncher.update

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.core.net.toUri
import com.android.launcher3.R

/**
 * Invisible step between "tap to install" and the system installer: asks once for permission to install apps
 * from Harbor when it is missing, then opens the installer for the downloaded APK (Harbor's, or Harbor Feed's with
 * [EXTRA_FEED]).
 */
class UpdateInstallActivity : Activity() {
    private var askedForPermission = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        askedForPermission = savedInstanceState?.getBoolean(KEY_ASKED) ?: false
    }

    override fun onResume() {
        super.onResume()
        if (HarborUpdater.canInstallPackages(this)) {
            launchInstaller()
        } else if (!askedForPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            askedForPermission = true
            Toast.makeText(this, R.string.app_updates_allow_installs_toast, Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:$packageName".toUri()))
        } else {
            // Came back without granting it.
            finish()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_ASKED, askedForPermission)
    }

    private fun launchInstaller() {
        val feed = intent.getBooleanExtra(EXTRA_FEED, false)
        val intent = if (feed) FeedUpdater.installIntent(this) else HarborUpdater.installIntent(this)
        if (intent == null) {
            // The APK went missing: drop the stale "ready" state and fetch it again instead of leaving the user stuck.
            if (feed) {
                FeedUpdater.refresh(this)
                UpdateJobService.enqueueFeed(this)
            } else {
                HarborUpdater.dropIfMissing(this)
                UpdateJobService.enqueueDownload(this)
            }
            Toast.makeText(this, R.string.app_updates_download_missing, Toast.LENGTH_LONG).show()
        } else {
            try {
                startActivity(intent)
            } catch (e: ActivityNotFoundException) {
                Toast.makeText(this, R.string.app_updates_install_failed, Toast.LENGTH_LONG).show()
            }
        }
        finish()
    }

    companion object {
        private const val KEY_ASKED = "asked"

        /** Install the downloaded Harbor Feed APK instead of a Harbor update. */
        const val EXTRA_FEED = "harbor_feed"
    }
}
