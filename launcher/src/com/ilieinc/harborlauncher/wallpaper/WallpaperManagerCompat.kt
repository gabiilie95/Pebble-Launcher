package com.ilieinc.harborlauncher.wallpaper

import android.app.WallpaperManager
import android.content.Context
import com.android.launcher3.Utilities
import com.ilieinc.harborlauncher.data.wallpaper.service.WallpaperService
import com.ilieinc.harborlauncher.util.MainThreadInitializedObject
import com.ilieinc.harborlauncher.util.requireSystemService
import com.ilieinc.harborlauncher.wallpaper.WallpaperColorsCompat.Companion.HINT_SUPPORTS_DARK_THEME
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

sealed class WallpaperManagerCompat(val context: Context) {

    private val listeners = mutableListOf<OnColorsChangedListener>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val colorHints: Int get() = wallpaperColors?.colorHints ?: 0
    val wallpaperManager: WallpaperManager = context.requireSystemService()
    val service = WallpaperService(context)

    abstract val wallpaperColors: WallpaperColorsCompat?

    val supportsDarkTheme: Boolean get() = (colorHints and HINT_SUPPORTS_DARK_THEME) != 0

    fun addOnChangeListener(listener: OnColorsChangedListener) {
        listeners.add(listener)
    }

    fun removeOnChangeListener(listener: OnColorsChangedListener) {
        listeners.remove(listener)
    }

    protected fun notifyChange() {
        // Querying/saving wallpapers touches Room, so keep it off the main thread
        // (notifyChange is invoked from the WallpaperManager color callback on the main looper).
        scope.launch {
            if (service.getTopWallpapers().isEmpty()) {
                service.saveWallpaper(wallpaperManager)
            }
        }

        listeners.toTypedArray().forEach {
            it.onColorsChanged()
        }
    }

    interface OnColorsChangedListener {
        fun onColorsChanged()
    }

    companion object {

        @JvmField
        val INSTANCE = MainThreadInitializedObject { context ->
            when {
                Utilities.ATLEAST_S -> WallpaperManagerCompatVS(context)
                Utilities.ATLEAST_O_MR1 -> WallpaperManagerCompatVOMR1(context)
                else -> WallpaperManagerCompatVO(context)
            }
        }
    }
}
