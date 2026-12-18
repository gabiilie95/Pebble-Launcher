package com.ilieinc.harborlauncher.tv

import android.app.Application
import com.ilieinc.harborlauncher.tv.apps.InstalledApps
import com.ilieinc.harborlauncher.tv.apps.WatchNextSource
import com.ilieinc.harborlauncher.tv.media.MediaServers
import com.ilieinc.harborlauncher.tv.sync.TvSyncManager

class TvApplication : Application() {
    lateinit var apps: InstalledApps
        private set
    lateinit var sync: TvSyncManager
        private set
    lateinit var watchNext: WatchNextSource
        private set
    lateinit var media: MediaServers
        private set

    override fun onCreate() {
        super.onCreate()
        apps = InstalledApps(this).also { it.start() }
        media = MediaServers(this)
        sync = TvSyncManager(this, apps, media).also { it.start() }
        watchNext = WatchNextSource(this)
    }
}
