package com.ilieinc.harborlauncher.font

import android.graphics.Typeface

/**
 * [Harbor] Looks up the platform's named font families (the ones Pixel Launcher and AOSP layouts
 * use), falling back to the device's default UI font when a family is not installed.
 */
object SystemFontFamilies {

    private val cache = mutableMapOf<String, Typeface?>()

    /**
     * Returns the system typeface for the first installed family in [names], or null when none of
     * them is installed on this device.
     */
    @Synchronized
    fun firstInstalled(vararg names: String): Typeface? {
        for (name in names) {
            val typeface = cache.getOrPut(name) {
                // Typeface.create() returns Typeface.DEFAULT for families the system doesn't have.
                Typeface.create(name, Typeface.NORMAL).takeIf { it != Typeface.DEFAULT }
            }
            if (typeface != null) return typeface
        }
        return null
    }

    /** The system typeface for [names], or the device's default UI font. */
    @JvmStatic
    fun orDefault(vararg names: String): Typeface = firstInstalled(*names) ?: Typeface.DEFAULT
}
