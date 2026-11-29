package com.ilieinc.harborlauncher.backup

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.provider.BaseColumns
import android.util.Log
import com.android.launcher3.LauncherSettings.Favorites
import com.android.launcher3.widget.LauncherWidgetHolder
import com.ilieinc.harborlauncher.sync.core.WidgetBindings

/**
 * Keeps widgets that a restored or synced layout shares with this device, instead of asking to set
 * them up again.
 *
 * `RestoreDbTask.performRestore` marks every widget "id not valid". The loader then gives each one a
 * new widget id (showing "Tap to set up" for widgets with a configuration screen) and deletes the old
 * id as a ghost, which also drops the widget's settings. When the id in the layout is still bound on
 * this device to the same provider, for example when a sync pulls back this device's own layout, the
 * widget is still there: clearing the restore flags keeps it as it was.
 */
object KeepBoundWidgets {
    private const val TAG = "KeepBoundWidgets"

    /** Run on the restored database right after `RestoreDbTask.performRestore`. */
    fun keepStillBoundWidgets(context: Context, db: SQLiteDatabase) {
        val hostIds = runCatching {
            AppWidgetHost(context, LauncherWidgetHolder.APPWIDGET_HOST_ID).appWidgetIds.toSet()
        }.getOrElse {
            Log.w(TAG, "could not read this launcher's widget ids", it)
            return
        }
        if (hostIds.isEmpty()) return
        val manager = AppWidgetManager.getInstance(context)
        val keep = mutableListOf<Long>()
        db.query(
            Favorites.TABLE_NAME,
            arrayOf(BaseColumns._ID, Favorites.APPWIDGET_ID, Favorites.APPWIDGET_PROVIDER),
            "${Favorites.ITEM_TYPE} = ?",
            arrayOf(Favorites.ITEM_TYPE_APPWIDGET.toString()),
            null,
            null,
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val widgetId = cursor.getInt(1)
                // Normalised, so a short-form name ("pkg/.Provider") still matches.
                val layoutProvider = cursor.getString(2)?.let { ComponentName.unflattenFromString(it)?.flattenToString() }
                val boundProvider = if (widgetId in hostIds) {
                    runCatching { manager.getAppWidgetInfo(widgetId)?.provider?.flattenToString() }.getOrNull()
                } else {
                    null
                }
                if (WidgetBindings.isStillBound(widgetId, layoutProvider, hostIds, boundProvider)) {
                    keep += cursor.getLong(0)
                }
            }
        }
        val values = ContentValues().apply { put(Favorites.RESTORED, 0) }
        keep.forEach { db.update(Favorites.TABLE_NAME, values, "${BaseColumns._ID} = ?", arrayOf(it.toString())) }
        Log.d(TAG, "kept ${keep.size} widgets that are still bound on this device")
    }
}
