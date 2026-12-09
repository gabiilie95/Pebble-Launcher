package com.ilieinc.harborlauncher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import androidx.annotation.StringRes
import com.android.launcher3.R
import com.google.android.libraries.launcherclient.LauncherClientService
import com.ilieinc.harborlauncher.ui.util.isPlayStoreFlavor

/**
 * The Harbor Feed companion app (`:harbor-feed`), which lets release builds of Harbor show the Google feed.
 * [com.ilieinc.harborlauncher.FeedBridge] binds to it like any other feed bridge.
 */
object HarborFeed {
    const val PACKAGE_NAME = "com.ilieinc.harborlauncher.feed"
    private const val GOOGLE_APP = "com.google.android.googlequicksearchbox"
    private const val STATUS_ACTIVITY = "$PACKAGE_NAME.StatusActivity"

    /** The last overlay state the Google app reported (true: the feed is attached); null until it reports one. */
    @Volatile
    var overlayAttached: Boolean? = null

    /** True when Harbor Feed is installed and signed with the same key as this launcher. */
    fun isSignedLikeUs(context: Context): Boolean = try {
        context.packageManager.checkSignatures(context.packageName, PACKAGE_NAME) == PackageManager.SIGNATURE_MATCH
    } catch (_: Exception) {
        false
    }

    private fun isInstalled(context: Context, pkg: String) = try {
        context.packageManager.getPackageInfo(pkg, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    /** A one-line, user-facing description of where the feed connection stands. */
    @StringRes
    fun status(context: Context): Int {
        val debuggable = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        val connected = LauncherClientService.sInstance?.mOverlay != null
        return when {
            !isInstalled(context, GOOGLE_APP) -> R.string.harbor_feed_status_no_google

            // [Harbor] Play build: swipe right opens the Google app; Harbor Feed (same key) can be added from GitHub.
            !debuggable && !isInstalled(context, PACKAGE_NAME) && isPlayStoreFlavor() ->
                R.string.harbor_feed_status_play_google_app

            !debuggable && !isInstalled(context, PACKAGE_NAME) -> R.string.harbor_feed_status_not_installed

            !debuggable && !isSignedLikeUs(context) -> R.string.harbor_feed_status_wrong_key

            overlayAttached == true -> R.string.harbor_feed_status_ready

            connected -> R.string.harbor_feed_status_connected_not_ready

            else -> R.string.harbor_feed_status_not_connected
        }
    }

    /** True when Harbor Feed is installed (whatever its key). */
    fun isInstalled(context: Context) = isInstalled(context, PACKAGE_NAME)

    /** Opens Harbor Feed's status screen, or returns false when Harbor Feed (or that screen) is not installed. */
    fun openStatus(context: Context): Boolean = try {
        context.startActivity(
            Intent().setComponent(ComponentName(PACKAGE_NAME, STATUS_ACTIVITY)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        true
    } catch (_: Exception) {
        false
    }
}
