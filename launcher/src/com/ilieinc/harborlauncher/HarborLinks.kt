package com.ilieinc.harborlauncher

/**
 * [Harbor] Where Harbor's links point. Upstream Lawnchair's site, Discord, Telegram and so on are not Harbor's
 * channels, so the About screen uses these instead and credits Lawnchair as the upstream project.
 */
object HarborLinks {
    const val REPO = "https://github.com/gabiilie95/Pebble-Launcher"
    const val RELEASES = "$REPO/releases"
    const val ISSUES = "$REPO/issues"

    const val CREATOR_GITHUB = "https://github.com/gabiilie95"

    fun commit(hash: String) = "$REPO/commit/$hash"

    const val LAWNCHAIR_REPO = "https://github.com/LawnchairLauncher/lawnchair"
    const val LAWNCHAIR_WEBSITE = "https://lawnchair.app"
    const val LAWNCHAIR_LICENSE = "https://www.apache.org/licenses/LICENSE-2.0"
}
