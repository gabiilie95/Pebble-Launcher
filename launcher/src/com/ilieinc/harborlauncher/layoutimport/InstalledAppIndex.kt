package com.ilieinc.harborlauncher.layoutimport

import android.content.Context
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.util.Log
import com.android.launcher3.AppFilter
import com.android.launcher3.pm.UserCache
import com.ilieinc.harborlauncher.layoutimport.core.AppCandidate
import com.ilieinc.harborlauncher.layoutimport.core.IconDescriptor
import com.ilieinc.harborlauncher.util.App

/** One launchable app, with what the importer needs to match and place it. */
class IndexedApp(
    val key: String,
    val label: String,
    val info: LauncherActivityInfo,
    /** The icon as this launcher draws it (icon pack and shape applied). */
    val icon: Bitmap,
    val descriptor: IconDescriptor,
) {
    val candidate = AppCandidate(key, label)
}

/** Every launchable app on the device, in every profile, built once per import session. */
class InstalledAppIndex private constructor(val apps: List<IndexedApp>) {
    private val byKey = apps.associateBy { it.key }
    val candidates = apps.map { it.candidate }

    operator fun get(key: String): IndexedApp? = byKey[key]

    companion object {
        private const val TAG = "InstalledAppIndex"

        fun keyOf(info: LauncherActivityInfo, serial: Long) = "${info.componentName.flattenToString()}#$serial"

        /** Loads icons through the icon cache, so call it on the model thread (`MODEL_EXECUTOR`). */
        fun load(context: Context): InstalledAppIndex {
            val launcherApps = context.getSystemService(LauncherApps::class.java)
            val userCache = UserCache.INSTANCE.get(context)
            val filter = AppFilter(context)
            val apps = userCache.userProfiles.flatMap { user ->
                val serial = userCache.getSerialNumberForUser(user)
                val activities = try {
                    launcherApps.getActivityList(null, user)
                } catch (e: SecurityException) {
                    Log.w(TAG, "cannot list apps for $user", e)
                    emptyList()
                }
                activities
                    .filter { filter.shouldShowApp(it.componentName) }
                    .mapNotNull { info ->
                        try {
                            val app = App(context, info)
                            // Icon cache bitmaps may be hardware bitmaps, whose pixels cannot be read.
                            val icon = app.icon.copy(Bitmap.Config.ARGB_8888, false)
                            IndexedApp(keyOf(info, serial), app.label, info, icon, IconDescriptor.of(icon.descriptorPixels()))
                        } catch (t: Throwable) {
                            Log.w(TAG, "skipping ${info.componentName}", t)
                            null
                        }
                    }
            }
            return InstalledAppIndex(apps)
        }
    }
}

/** This bitmap scaled to the size [IconDescriptor] expects, as ARGB pixels. */
internal fun Bitmap.descriptorPixels(): IntArray {
    val size = IconDescriptor.SIZE
    val scaled = Bitmap.createScaledBitmap(this, size, size, true)
    val pixels = IntArray(size * size)
    scaled.getPixels(pixels, 0, size, 0, 0, size, size)
    if (scaled !== this) scaled.recycle()
    return pixels
}
