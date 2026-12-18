package com.ilieinc.harborlauncher.backup

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.provider.BaseColumns
import android.util.Log
import com.android.launcher3.LauncherAppState
import com.android.launcher3.LauncherSettings.Favorites
import com.android.launcher3.icons.GraphicsUtils
import com.android.launcher3.icons.IconCache
import com.android.launcher3.icons.cache.CacheLookupFlag.Companion.DEFAULT_LOOKUP_FLAG
import com.android.launcher3.model.data.WorkspaceItemInfo
import com.android.launcher3.pm.PackageInstallInfo
import com.android.launcher3.pm.UserCache
import java.io.File

/**
 * Keeps apps that a synced or restored layout contains, but that are not installed on this device,
 * as placeholder ("promise") icons, the way a new Pixel shows the apps it is still restoring.
 *
 * Launcher3 already has everything for this: an item flagged [WorkspaceItemInfo.FLAG_RESTORED_ICON]
 * is drawn greyed out with the saved title and icon, tapping it offers to open the app's Play Store
 * page (or remove the icon), and once the package is installed `PackageUpdatedTask` turns it into
 * the real app in the same cell. The loader only deletes such an item when the app is neither
 * installed nor being installed by a PackageInstaller session. On a phone set up from a Google
 * backup, Play Store opens those sessions; a synced layout has none, so every missing app used to
 * be dropped. Marking the items [WorkspaceItemInfo.FLAG_RESTORE_STARTED] (what the upstream
 * `KEEP_ALL_ICONS` debug property also does) keeps them.
 *
 * The saved icon comes from the layout's `icon` column, which [embedIcons] fills when a layout is
 * exported, so placeholders show the real app icon instead of the generic Android one.
 */
object MissingAppPlaceholders {
    private const val TAG = "MissingAppPlaceholders"

    /**
     * Run on the restored database right after `RestoreDbTask.performRestore` (which has already
     * set [WorkspaceItemInfo.FLAG_RESTORED_ICON] on every row). Installed apps lose the flags again
     * on the first load; missing ones stay as placeholders.
     */
    fun keepMissingApps(db: SQLiteDatabase) {
        val values = ContentValues().apply {
            put(Favorites.RESTORED, WorkspaceItemInfo.FLAG_RESTORED_ICON or WorkspaceItemInfo.FLAG_RESTORE_STARTED)
        }
        val updated = db.update(
            Favorites.TABLE_NAME,
            values,
            "${Favorites.ITEM_TYPE} = ?",
            arrayOf(Favorites.ITEM_TYPE_APPLICATION.toString()),
        )
        Log.d(TAG, "marked $updated app items to stay as placeholders if not installed")
    }

    /**
     * Called by the loader for a placeholder it is about to show, when no install session exists for
     * its app (the usual case for a synced layout). Without this, Launcher3 treats it as "install
     * finished": the icon is drawn small inside a full progress ring, and with no saved icon it is a
     * transparent 1x1 bitmap, so all you see is an empty ring.
     *
     * - A missing icon falls back to the system's default app icon.
     * - Progress is set to 0% of a pending install, which is how Launcher3 draws an app that is
     *   queued for download: the full-size icon, greyed out, with no ring. Tapping it then goes
     *   straight to the app's Play Store page. A real install session (or the install finishing)
     *   replaces this state as usual.
     */
    @JvmStatic
    fun showAsPendingDownload(info: WorkspaceItemInfo, iconCache: IconCache) {
        if (!info.hasPromiseIconUi() || info.isArchived) return
        if (info.bitmap == null || info.bitmap.isNullOrLowRes) {
            info.bitmap = iconCache.getDefaultIcon(info.user)
        }
        info.setProgressLevel(0, PackageInstallInfo.STATUS_INSTALLING)
        syncedPlaceholders.add(info.id)
    }

    /** Items shown as placeholders for apps from a synced layout, as opposed to real installs. */
    private val syncedPlaceholders: MutableSet<Int> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** Whether [info] is a placeholder for an app from a synced layout that is not on this device. */
    fun isSyncedPlaceholder(info: WorkspaceItemInfo): Boolean = info.hasPromiseIconUi() && info.itemType == Favorites.ITEM_TYPE_APPLICATION && info.id in syncedPlaceholders

    /**
     * Returns a copy of the launcher database [source] in which every app item without a saved icon
     * gets this device's icon for it, so another device can draw a placeholder that looks right.
     * The live database is never written. Returns [source] itself if the copy cannot be made.
     * Must not run on the main thread.
     */
    fun embedIcons(context: Context, source: File): File {
        if (!source.exists()) return source
        // Manual backups and sync can run at the same time. Each owns its working copy.
        val copy = File.createTempFile("harbor-export-launcher-", ".db", context.cacheDir)
        return try {
            source.copyTo(copy, overwrite = true)
            // The live database is checkpointed before export, so the main file is complete.
            SQLiteDatabase.openDatabase(copy.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                db.rawQuery("PRAGMA journal_mode=DELETE", null).use { it.moveToFirst() }
                // Other devices get the layout as it was made, with this device's system apps tagged.
                MatchSystemApps.prepareExport(context, db)
                fillIcons(context, db)
            }
            copy
        } catch (t: Throwable) {
            Log.w(TAG, "could not embed icons, exporting the layout without them", t)
            copy.delete()
            source
        }
    }

    private fun fillIcons(context: Context, db: SQLiteDatabase) {
        val iconCache = LauncherAppState.getInstance(context).iconCache
        val userCache = UserCache.INSTANCE.get(context)
        var filled = 0
        db.query(
            Favorites.TABLE_NAME,
            arrayOf(BaseColumns._ID, Favorites.INTENT, Favorites.PROFILE_ID),
            "${Favorites.ITEM_TYPE} = ? AND ${Favorites.ICON} IS NULL",
            arrayOf(Favorites.ITEM_TYPE_APPLICATION.toString()),
            null,
            null,
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getLong(0)
                val uri = cursor.getString(1) ?: continue
                val intent = runCatching { Intent.parseUri(uri, 0) }.getOrNull() ?: continue
                val user = userCache.getUserForSerialNumber(cursor.getLong(2)) ?: continue
                val info = WorkspaceItemInfo().apply {
                    itemType = Favorites.ITEM_TYPE_APPLICATION
                    this.intent = intent
                    this.user = user
                }
                iconCache.getTitleAndIcon(info, DEFAULT_LOOKUP_FLAG)
                val bitmap = info.bitmap
                if (bitmap.isNullOrLowRes || iconCache.isDefaultIcon(bitmap, user)) continue
                val blob = GraphicsUtils.flattenBitmap(bitmap.icon) ?: continue
                val values = ContentValues().apply { put(Favorites.ICON, blob) }
                db.update(Favorites.TABLE_NAME, values, "${BaseColumns._ID} = ?", arrayOf(id.toString()))
                filled++
            }
        }
        Log.d(TAG, "embedded $filled app icons in the exported layout")
    }
}
