package app.lawnchair.harbor

import android.content.Context
import android.content.pm.PackageManager

/**
 * The Harbor Feed companion app (`:harbor-feed`), which lets release builds of Harbor show the Google feed.
 * [app.lawnchair.FeedBridge] binds to it like any other feed bridge.
 */
object HarborFeed {
    const val PACKAGE_NAME = "io.github.gabiilie95.harbor.feed"

    /** True when Harbor Feed is installed and signed with the same key as this launcher. */
    fun isSignedLikeUs(context: Context): Boolean = try {
        context.packageManager.checkSignatures(context.packageName, PACKAGE_NAME) == PackageManager.SIGNATURE_MATCH
    } catch (_: Exception) {
        false
    }
}
