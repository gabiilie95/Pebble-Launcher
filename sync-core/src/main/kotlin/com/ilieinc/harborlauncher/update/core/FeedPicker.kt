package com.ilieinc.harborlauncher.update.core

/**
 * Keeps the Harbor Feed companion app in step with the launcher. Each release carries `HarborFeed-<tag>.apk`,
 * whose versionName is that release's tag; Harbor Feed should come from the same release as the installed launcher.
 */
object FeedPicker {
    const val ASSET_PREFIX = "HarborFeed"

    /** True when Harbor Feed is missing or comes from another release than the launcher (release builds only). */
    fun needsUpdate(installed: InstalledBuild, feedVersionName: String?): Boolean = !installed.isDevBuild && installed.releaseTag.isNotBlank() && feedVersionName != installed.releaseTag

    /** The Harbor Feed APK to install so it matches [installed], or null when it already matches or none is found. */
    fun pick(releases: List<ReleaseInfo>, installed: InstalledBuild, feedVersionName: String?): ReleaseAsset? {
        if (!needsUpdate(installed, feedVersionName)) return null
        val release = releases.firstOrNull { it.tag == installed.releaseTag && !it.draft } ?: return null
        return release.assets.firstOrNull {
            it.name.startsWith(ASSET_PREFIX, ignoreCase = true) && it.name.endsWith(".apk", ignoreCase = true)
        }
    }
}
