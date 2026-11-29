package com.ilieinc.harborlauncher.update

import android.content.Context
import androidx.core.content.edit

/** Device-local settings and bookkeeping for Harbor's update checker (not part of backups or sync). */
class UpdatePrefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** Check for updates in the background and notify. */
    var autoCheck: Boolean
        get() = sp.getBoolean(KEY_AUTO_CHECK, true)
        set(value) = sp.edit { putBoolean(KEY_AUTO_CHECK, value) }

    /** Release builds: also offer release candidates and betas. Dev builds always follow the dev build. */
    var includePrereleases: Boolean
        get() = sp.getBoolean(KEY_PRERELEASES, true)
        set(value) = sp.edit { putBoolean(KEY_PRERELEASES, value) }

    /** Download a found update in the background when on Wi-Fi (or another unmetered network). */
    var autoDownload: Boolean
        get() = sp.getBoolean(KEY_AUTO_DOWNLOAD, true)
        set(value) = sp.edit { putBoolean(KEY_AUTO_DOWNLOAD, value) }

    var lastCheckedAtMs: Long
        get() = sp.getLong(KEY_LAST_CHECKED, 0)
        set(value) = sp.edit { putLong(KEY_LAST_CHECKED, value) }

    /** The update a notification was last shown for, so each update is announced once. */
    var notifiedKey: String?
        get() = sp.getString(KEY_NOTIFIED, null)
        set(value) = sp.edit { putString(KEY_NOTIFIED, value) }

    /** The update whose APK sits in the download file, and the build that downloaded it. */
    var downloadedKey: String?
        get() = sp.getString(KEY_DOWNLOADED, null)
        set(value) = sp.edit { putString(KEY_DOWNLOADED, value) }

    var downloadedByBuild: String?
        get() = sp.getString(KEY_DOWNLOADED_BY, null)
        set(value) = sp.edit { putString(KEY_DOWNLOADED_BY, value) }

    var downloadedVersion: String?
        get() = sp.getString(KEY_DOWNLOADED_VERSION, null)
        set(value) = sp.edit { putString(KEY_DOWNLOADED_VERSION, value) }

    /** The launcher release whose Harbor Feed was last announced, so it is offered once per release. */
    var feedNotifiedTag: String?
        get() = sp.getString(KEY_FEED_NOTIFIED, null)
        set(value) = sp.edit { putString(KEY_FEED_NOTIFIED, value) }

    companion object {
        private const val KEY_FEED_NOTIFIED = "feed_notified_tag"
        private const val FILE = "harbor_updates"
        private const val KEY_AUTO_CHECK = "auto_check"
        private const val KEY_PRERELEASES = "include_prereleases"
        private const val KEY_AUTO_DOWNLOAD = "auto_download"
        private const val KEY_LAST_CHECKED = "last_checked_at"
        private const val KEY_NOTIFIED = "notified_key"
        private const val KEY_DOWNLOADED = "downloaded_key"
        private const val KEY_DOWNLOADED_BY = "downloaded_by_build"
        private const val KEY_DOWNLOADED_VERSION = "downloaded_version"
    }
}
