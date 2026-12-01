package com.ilieinc.harborlauncher.sync

import android.content.Context
import com.android.launcher3.LauncherAppState
import com.android.launcher3.LauncherFiles
import com.android.launcher3.LauncherSettings.Favorites
import com.ilieinc.harborlauncher.backup.MatchSystemApps
import com.ilieinc.harborlauncher.sync.core.Fingerprint
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A hash of everything a backup carries, taken from stable, canonical views so that unrelated
 * writes (timestamps, "restored" flags, per-device widget ids, preference file ordering) do not
 * look like user edits.
 */
object LocalFingerprint {
    private val FAVORITES_COLUMNS = arrayOf(
        Favorites.CONTAINER,
        Favorites.SCREEN,
        Favorites.CELLX,
        Favorites.CELLY,
        Favorites.SPANX,
        Favorites.SPANY,
        Favorites.ITEM_TYPE,
        Favorites.PROFILE_ID,
        Favorites.APPWIDGET_PROVIDER,
        Favorites.RANK,
        Favorites.TITLE,
        Favorites.INTENT,
        Favorites.OPTIONS,
    )
    private const val FAVORITES_ORDER = "container, screen, cellY, cellX, rank, _id"

    suspend fun compute(context: Context): String = withContext(Dispatchers.IO) {
        CloudBackup.checkpoint(context)
        Fingerprint.of(
            listOf(
                "favorites" to favorites(context).toByteArray(),
                "prefs" to launcherPrefs(context).toByteArray(),
                "datastore" to bytesOf(File(context.filesDir, "datastore/preferences.preferences_pb")),
                "overrides" to bytesOf(context.getDatabasePath("preferences")),
            ),
        )
    }

    private fun bytesOf(file: File): ByteArray = if (file.exists()) file.readBytes() else ByteArray(0)

    private fun favorites(context: Context): String {
        val controller = LauncherAppState.getInstance(context).model.modelDbController
        val out = StringBuilder()
        try {
            controller.query(FAVORITES_COLUMNS, null, null, FAVORITES_ORDER).use { cursor ->
                while (cursor.moveToNext()) {
                    for (i in FAVORITES_COLUMNS.indices) {
                        // An app swapped on this device only (see MatchSystemApps) is not a layout edit.
                        val value = if (FAVORITES_COLUMNS[i] == Favorites.INTENT) {
                            MatchSystemApps.originalIntentUri(cursor.getString(i))
                        } else {
                            cursor.getString(i)
                        }
                        out.append(if (cursor.isNull(i)) "\u0000" else value).append('\u0001')
                    }
                    out.append('\n')
                }
            }
        } catch (_: Exception) {
            // Database not available yet; an empty view means "unknown", which compares unequal later.
        }
        return out.toString()
    }

    private fun launcherPrefs(context: Context): String {
        val all = context.getSharedPreferences(LauncherFiles.SHARED_PREFERENCES_KEY, Context.MODE_PRIVATE).all
        return all.entries.sortedBy { it.key }.joinToString("\n") { (key, value) ->
            val shown = if (value is Set<*>) value.map { it.toString() }.sorted().toString() else value.toString()
            "$key=$shown"
        }
    }
}
