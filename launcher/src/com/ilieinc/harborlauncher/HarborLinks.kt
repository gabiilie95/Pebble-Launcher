package com.ilieinc.harborlauncher

/**
 * [Harbor] Where Harbor's links point. Upstream Lawnchair's site, Discord, Telegram and so on are not Harbor's
 * channels, so the About screen uses these instead and credits Lawnchair as the upstream project.
 */
object HarborLinks {
    const val REPO = "https://github.com/gabiilie95/Pebble-Launcher"
    const val RELEASES = "$REPO/releases"
    const val ISSUES = "$REPO/issues"

    /** How the Google feed works and where to get Harbor Feed (README section). */
    const val FEED_HELP = "$REPO#-discover-feed"

    /** The privacy policy, also given to Google Play. Keep in step with PRIVACY.md at the repository root. */
    const val PRIVACY_POLICY = "$REPO/blob/main/PRIVACY.md"

    /** How to delete a Harbor account without the app (Play's account deletion requirement). */
    const val DELETE_ACCOUNT = "$REPO/blob/main/PRIVACY.md#deleting-your-account-and-data"

    const val CREATOR_GITHUB = "https://github.com/gabiilie95"

    fun commit(hash: String) = "$REPO/commit/$hash"

    /**
     * External donation page, shown in About on non-Play builds only (the Play build uses Play Billing tips, since
     * Play policy does not allow links to outside payments). Null hides the link.
     */
    val DONATE: String? = "https://ko-fi.com/gabiilie95"

    const val LAWNCHAIR_REPO = "https://github.com/LawnchairLauncher/lawnchair"
    const val LAWNCHAIR_WEBSITE = "https://lawnchair.app"
    const val LAWNCHAIR_LICENSE = "https://www.apache.org/licenses/LICENSE-2.0"
}
