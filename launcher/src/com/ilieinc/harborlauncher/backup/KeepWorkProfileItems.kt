package com.ilieinc.harborlauncher.backup

import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.os.Process
import android.provider.BaseColumns
import android.util.Log
import com.android.launcher3.LauncherSettings.Favorites
import com.android.launcher3.pm.UserCache
import com.ilieinc.harborlauncher.sync.core.WorkProfileItems

/**
 * Keeps work profile items when a synced or restored layout is applied (see [WorkProfileItems]).
 *
 * `RestoreDbTask.performRestore` deletes every row whose profile Android's backup cannot map, which
 * is every work profile row in a layout from another device. [beforeRestore] moves those rows to the
 * layout's main profile and remembers them; [afterRestore] puts them in this device's work profile,
 * if it has one, and saves the markers in the layout so they travel on to the next device.
 */
object KeepWorkProfileItems {
    private const val TAG = "KeepWorkProfileItems"

    /** Kept inside the layout database, so it is synced with the layout. */
    private const val TABLE = "harbor_work_items"
    private const val COL_ITEM_ID = "itemId"
    private const val COL_PACKAGE = "package"

    /** Run on the restored database right before `RestoreDbTask.performRestore`. */
    fun beforeRestore(db: SQLiteDatabase): List<WorkProfileItems.Marker> = runCatching {
        val defaultProfileId = defaultProfileId(db) ?: return emptyList()
        val rows = readRows(db)
        val markers = WorkProfileItems.collect(rows, defaultProfileId, readMarkers(db))
        val values = ContentValues().apply { put(Favorites.PROFILE_ID, defaultProfileId) }
        WorkProfileItems.rowsToMove(rows, defaultProfileId).forEach { id ->
            db.update(Favorites.TABLE_NAME, values, "${BaseColumns._ID} = ?", arrayOf(id.toString()))
        }
        Log.d(TAG, "kept ${markers.size} work profile items from the layout")
        markers
    }.getOrElse {
        Log.w(TAG, "could not read work profile items", it)
        emptyList()
    }

    /** Run on the restored database right after `RestoreDbTask.performRestore`, before widgets are matched. */
    fun afterRestore(context: Context, db: SQLiteDatabase, markers: List<WorkProfileItems.Marker>) {
        runCatching {
            val present = WorkProfileItems.stillPresent(markers, readRows(db))
            val workSerial = workProfileSerial(context)
            if (workSerial != null) {
                val values = ContentValues().apply { put(Favorites.PROFILE_ID, workSerial) }
                present.forEach { marker ->
                    db.update(Favorites.TABLE_NAME, values, "${BaseColumns._ID} = ?", arrayOf(marker.itemId.toString()))
                }
            }
            writeMarkers(db, present)
            Log.d(TAG, "${present.size} work profile items, ${if (workSerial != null) "in this device's work profile" else "shown as personal apps (no work profile here)"}")
        }.onFailure { Log.w(TAG, "could not restore work profile items", it) }
    }

    private fun workProfileSerial(context: Context): Long? {
        val userCache = UserCache.INSTANCE.get(context)
        val work = userCache.userProfiles.firstOrNull { it != Process.myUserHandle() && userCache.getUserInfo(it).isWork }
            ?: return null
        return userCache.getSerialNumberForUser(work).takeIf { it >= 0 }
    }

    /** The main profile of the layout: the default value of the favorites table's profile column. */
    private fun defaultProfileId(db: SQLiteDatabase): Long? = db.rawQuery("PRAGMA table_info (${Favorites.TABLE_NAME})", null).use { c ->
        val name = c.getColumnIndex("name")
        val default = c.getColumnIndex("dflt_value")
        while (c.moveToNext()) {
            if (c.getString(name) == Favorites.PROFILE_ID) return c.getString(default)?.toLongOrNull()
        }
        null
    }

    private fun readRows(db: SQLiteDatabase): List<WorkProfileItems.Row> = db.query(
        Favorites.TABLE_NAME,
        arrayOf(BaseColumns._ID, Favorites.PROFILE_ID, Favorites.ITEM_TYPE, Favorites.INTENT, Favorites.APPWIDGET_PROVIDER),
        null,
        null,
        null,
        null,
        null,
    ).use { c ->
        val rows = mutableListOf<WorkProfileItems.Row>()
        while (c.moveToNext()) {
            val pkg = if (c.getInt(2) == Favorites.ITEM_TYPE_APPWIDGET) {
                c.getString(4)?.let { ComponentName.unflattenFromString(it)?.packageName }
            } else {
                c.getString(3)?.let { uri ->
                    runCatching { Intent.parseUri(uri, 0) }.getOrNull()?.let { it.component?.packageName ?: it.`package` }
                }
            }
            rows += WorkProfileItems.Row(c.getLong(0), pkg, c.getLong(1))
        }
        rows
    }

    private fun readMarkers(db: SQLiteDatabase): List<WorkProfileItems.Marker> = runCatching {
        db.query(TABLE, arrayOf(COL_ITEM_ID, COL_PACKAGE), null, null, null, null, null).use { c ->
            val out = mutableListOf<WorkProfileItems.Marker>()
            while (c.moveToNext()) {
                val pkg = c.getString(1)
                if (pkg != null) out += WorkProfileItems.Marker(c.getLong(0), pkg)
            }
            out
        }
    }.getOrDefault(emptyList()) // Layouts from before this change have no table.

    private fun writeMarkers(db: SQLiteDatabase, markers: List<WorkProfileItems.Marker>) {
        db.execSQL("CREATE TABLE IF NOT EXISTS $TABLE ($COL_ITEM_ID INTEGER PRIMARY KEY, $COL_PACKAGE TEXT NOT NULL)")
        db.delete(TABLE, null, null)
        markers.forEach { marker ->
            db.insert(
                TABLE,
                null,
                ContentValues().apply {
                    put(COL_ITEM_ID, marker.itemId)
                    put(COL_PACKAGE, marker.pkg)
                },
            )
        }
    }
}
