package com.ilieinc.harborlauncher.backup

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.provider.BaseColumns
import android.util.Log
import com.android.launcher3.LauncherAppState
import com.android.launcher3.LauncherSettings.Favorites
import com.android.launcher3.widget.LauncherWidgetHolder
import com.ilieinc.harborlauncher.sync.core.WidgetReuse
import java.io.File

/**
 * Keeps this device's widgets, and their settings, when a synced or restored layout is applied.
 *
 * `RestoreDbTask.performRestore` marks every widget "id not valid". The loader then gives each one a
 * new widget id, shows "Tap to set up" for widgets with a configuration screen, and deletes the old
 * ids as ghosts, which also drops the widgets' settings. Widget ids only mean something on the device
 * that created them, so a layout pulled from another device in the group never matches by id.
 *
 * Instead, [snapshot] records the widgets set up on this device before the layout files are replaced,
 * and [reuse] gives each widget in the new layout one of them with the same provider (same id first,
 * then same place, then nearest place; see [WidgetReuse]). A reused widget is not marked restored,
 * so it loads as it was. Layout widgets with no match still go through the normal set-up flow.
 */
object KeepBoundWidgets {
    private const val TAG = "KeepBoundWidgets"

    private val COLUMNS = arrayOf(
        BaseColumns._ID,
        Favorites.APPWIDGET_ID,
        Favorites.APPWIDGET_PROVIDER,
        Favorites.PROFILE_ID,
        Favorites.CONTAINER,
        Favorites.SCREEN,
        Favorites.CELLX,
        Favorites.CELLY,
    )

    /** The widgets on the current home screen that are still bound to their provider. Call before the layout files are replaced. */
    fun snapshot(context: Context): List<WidgetReuse.Widget> = runCatching {
        val file = context.getDatabasePath(LauncherAppState.getIDP(context).dbFile)
        if (!file.exists()) return emptyList()
        val hostIds = AppWidgetHost(context, LauncherWidgetHolder.APPWIDGET_HOST_ID).appWidgetIds.toSet()
        if (hostIds.isEmpty()) return emptyList()
        val manager = AppWidgetManager.getInstance(context)
        readWidgets(file).filter { widget ->
            widget.widgetId in hostIds &&
                runCatching { manager.getAppWidgetInfo(widget.widgetId)?.provider?.flattenToString() }.getOrNull() == widget.provider
        }
    }.getOrElse {
        Log.w(TAG, "could not read this device's widgets", it)
        emptyList()
    }

    /** Run on the restored database right after `RestoreDbTask.performRestore`. */
    fun reuse(db: SQLiteDatabase, local: List<WidgetReuse.Widget>) {
        if (local.isEmpty()) return
        val layout = db.query(Favorites.TABLE_NAME, COLUMNS, WIDGETS, WIDGET_ARGS, null, null, null).use { readRows(it) }
        val matches = WidgetReuse.match(layout, local)
        matches.forEach { (rowId, widgetId) ->
            val values = ContentValues().apply {
                put(Favorites.APPWIDGET_ID, widgetId)
                put(Favorites.RESTORED, 0)
            }
            db.update(Favorites.TABLE_NAME, values, "${BaseColumns._ID} = ?", arrayOf(rowId.toString()))
        }
        Log.d(TAG, "kept ${matches.size} of ${layout.size} widgets from this device's ${local.size}")
    }

    private val WIDGETS = "${Favorites.ITEM_TYPE} = ?"
    private val WIDGET_ARGS = arrayOf(Favorites.ITEM_TYPE_APPWIDGET.toString())

    private fun readWidgets(file: File): List<WidgetReuse.Widget> = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
        db.query(Favorites.TABLE_NAME, COLUMNS, WIDGETS, WIDGET_ARGS, null, null, null).use { readRows(it) }
    }

    private fun readRows(cursor: android.database.Cursor): List<WidgetReuse.Widget> {
        val rows = mutableListOf<WidgetReuse.Widget>()
        while (cursor.moveToNext()) {
            // Normalised, so a short-form name ("pkg/.Provider") still matches.
            val provider = cursor.getString(2)?.let { ComponentName.unflattenFromString(it)?.flattenToString() } ?: continue
            rows += WidgetReuse.Widget(
                key = cursor.getLong(0),
                widgetId = cursor.getInt(1),
                provider = provider,
                profileId = cursor.getLong(3),
                container = cursor.getInt(4),
                screen = cursor.getInt(5),
                cellX = cursor.getInt(6),
                cellY = cursor.getInt(7),
            )
        }
        return rows
    }
}
