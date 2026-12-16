package com.ilieinc.harborlauncher.update

import android.content.Context
import java.io.File

/**
 * Where downloaded update APKs live: `files/updates` (the "harbor_updates" files-path in provider_paths.xml).
 *
 * They used to sit in the cache directory, but Android deletes cache files whenever it needs space, and an update
 * APK is about 100 MB, so a download made in the background on Wi-Fi could vanish before the user tapped Install.
 * Files here stay until Harbor removes them. They are not backed up (backupscheme.xml only includes the layout).
 */
internal object UpdateFiles {
    private const val DIR = "updates"

    fun file(context: Context, name: String): File = File(File(context.filesDir, DIR), name)

    /** Moves a download made by an older build out of the cache directory, and drops leftovers there. */
    fun migrateFromCache(context: Context, name: String) {
        val old = File(File(context.cacheDir, DIR), name)
        val oldPart = File(old.parentFile, "$name.part")
        if (old.exists()) {
            val target = file(context, name)
            if (!target.exists()) {
                target.parentFile?.mkdirs()
                if (!old.renameTo(target)) old.delete()
            } else {
                old.delete()
            }
        }
        oldPart.delete()
    }
}
