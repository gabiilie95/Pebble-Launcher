package com.ilieinc.harborlauncher

import android.content.Context
import android.content.pm.PackageManager

/**
 * The Harbor Feed companion app (`:harbor-feed`), which lets release builds of Harbor show the Google feed.
 * [com.ilieinc.harborlauncher.FeedBridge] binds to it like any other feed bridge.
 */
object HarborFeed {
    const val PACKAGE_NAME = "com.ilieinc.harborlauncher.feed"

    /** True when Harbor Feed is installed and signed with the same key as this launcher. */
    fun isSignedLikeUs(context: Context): Boolean = try {
        context.packageManager.checkSignatures(context.packageName, PACKAGE_NAME) == PackageManager.SIGNATURE_MATCH
    } catch (_: Exception) {
        false
    }
}
