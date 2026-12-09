package com.ilieinc.harborlauncher.layoutimport

import android.content.ContentValues
import android.content.Context
import android.util.Log
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.LauncherAppState
import com.android.launcher3.LauncherPrefs
import com.android.launcher3.LauncherSettings.Favorites
import com.android.launcher3.model.data.AppInfo
import com.android.launcher3.model.data.LauncherAppWidgetInfo
import com.android.launcher3.pm.UserCache
import com.android.launcher3.util.Executors.MODEL_EXECUTOR
import com.ilieinc.harborlauncher.layoutimport.core.MappedLayout
import com.ilieinc.harborlauncher.layoutimport.core.Span
import com.ilieinc.harborlauncher.layoutimport.core.TargetGrid
import com.ilieinc.harborlauncher.preferences2.PreferenceManager2
import com.ilieinc.harborlauncher.preferences2.firstCached
import com.ilieinc.harborlauncher.sync.CloudBackup
import com.ilieinc.harborlauncher.util.restartLauncher
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * Writes an imported layout into the launcher's favorites table, the same table every home screen
 * edit goes to. That is what makes the result an ordinary layout: the model reloads it, cloud sync
 * notices the table change and pushes it to the group, and Lawnchair backups include it.
 */
object LayoutImportWriter {
    private const val TAG = "LayoutImportWriter"

    enum class Mode { REPLACE, ADD_PAGES }

    /**
     * What an import wrote, read back from the table afterwards, so a write that did not land shows
     * on the screen instead of only in logcat.
     */
    data class Report(
        val written: Int,
        val desktopRows: Int,
        val hotseatRows: Int,
        /** The database file the import wrote to, and the one the launcher loads for this grid. */
        val writtenDb: String,
        val gridDb: String,
    )

    private fun undoFile(context: Context) = File(context.filesDir, "harbor-import/before-import.zip")

    fun hasUndo(context: Context) = undoFile(context).exists()

    /** This device's grid. In [Mode.ADD_PAGES] the dock is only filled if it is empty. */
    suspend fun targetGrid(context: Context, mode: Mode): TargetGrid = withContext(MODEL_EXECUTOR.asCoroutineDispatcher()) {
        val idp = InvariantDeviceProfile.INSTANCE.get(context)
        val smartspace = PreferenceManager2.getInstance(context).enableSmartspace.firstCached()
        val hotseatInUse = mode == Mode.ADD_PAGES && countWhere(context, "${Favorites.CONTAINER} = ${Favorites.CONTAINER_HOTSEAT}") > 0
        TargetGrid(
            columns = idp.numColumns,
            rows = idp.numRows,
            hotseatSlots = if (hotseatInUse) 0 else idp.numDatabaseHotseatIcons,
            // At a Glance takes the top row of the first page; new pages added after it are free.
            firstPageReservedRows = if (smartspace && mode == Mode.REPLACE && idp.numRows > 1) 1 else 0,
        )
    }

    /** Writes [layout] and reads back what the table now holds. */
    suspend fun apply(context: Context, layout: MappedLayout<ImportItem>, apps: InstalledAppIndex, widgets: InstalledWidgetIndex?, mode: Mode): Report {
        // A copy of the current layout first, so the import can be undone.
        val before = CloudBackup.export(context)
        withContext(Dispatchers.IO) {
            undoFile(context).apply { parentFile?.mkdirs() }.writeBytes(before)
        }
        return withContext(MODEL_EXECUTOR.asCoroutineDispatcher()) {
            val written = write(context, layout, apps, widgets, mode)
            val controller = LauncherAppState.getInstance(context).model.modelDbController
            Report(
                written = written,
                desktopRows = countWhere(context, "${Favorites.CONTAINER} = ${Favorites.CONTAINER_DESKTOP}"),
                hotseatRows = countWhere(context, "${Favorites.CONTAINER} = ${Favorites.CONTAINER_HOTSEAT}"),
                writtenDb = controller.db.path.substringAfterLast('/'),
                gridDb = InvariantDeviceProfile.INSTANCE.get(context).dbFile,
            ).also { Log.i(TAG, "import ($mode): $it") }
        }
    }

    /**
     * Shows the imported layout. Reloading the model in place left the old home screen showing (the
     * launcher kept its bound workspace), so the launcher restarts and loads the table afresh, as it
     * does after restoring a backup.
     */
    fun showImported(context: Context) = restartLauncher(context)

    /** Puts back the layout from before the last import. Restarts the launcher, like any restore. */
    suspend fun undo(context: Context): Boolean {
        val file = undoFile(context)
        val data = withContext(Dispatchers.IO) { file.takeIf { it.exists() }?.readBytes() } ?: return false
        if (!CloudBackup.apply(context, data)) return false
        file.delete()
        restartLauncher(context)
        return true
    }

    private fun write(context: Context, layout: MappedLayout<ImportItem>, apps: InstalledAppIndex, widgets: InstalledWidgetIndex?, mode: Mode): Int {
        val controller = LauncherAppState.getInstance(context).model.modelDbController
        val userCache = UserCache.INSTANCE.get(context)
        var written = 0

        val firstScreen = when (mode) {
            Mode.REPLACE -> {
                // Everything on the home screen and dock goes, including items inside folders.
                controller.delete(
                    "${Favorites.CONTAINER} IN (${Favorites.CONTAINER_DESKTOP}, ${Favorites.CONTAINER_HOTSEAT}) OR ${Favorites.CONTAINER} >= 0",
                    null,
                )
                controller.removeGhostWidgets()
                0
            }

            Mode.ADD_PAGES -> maxScreen(context) + 1
        }

        fun appValues(key: String, container: Int, screen: Int, x: Int, y: Int, rank: Int): ContentValues? {
            val app = apps[key] ?: return null
            return ContentValues().apply {
                put(Favorites._ID, controller.generateNewItemId())
                put(Favorites.CONTAINER, container)
                put(Favorites.SCREEN, screen)
                put(Favorites.CELLX, x)
                put(Favorites.CELLY, y)
                put(Favorites.SPANX, 1)
                put(Favorites.SPANY, 1)
                put(Favorites.RANK, rank)
                put(Favorites.ITEM_TYPE, Favorites.ITEM_TYPE_APPLICATION)
                put(Favorites.TITLE, app.label)
                put(Favorites.INTENT, AppInfo.makeLaunchIntent(app.info).toUri(0))
                put(Favorites.PROFILE_ID, userCache.getSerialNumberForUser(app.info.user))
            }
        }

        fun insertItem(item: ImportItem, container: Int, screen: Int, x: Int, y: Int, span: Span = Span.ONE) {
            when (item) {
                // Written like a restored widget: on load the launcher allocates an id and binds it,
                // asking the user for permission (tap to set up) the first time if it must.
                is ImportItem.Widget -> {
                    val widget = widgets?.get(item.key) ?: return
                    val values = ContentValues().apply {
                        put(Favorites._ID, controller.generateNewItemId())
                        put(Favorites.CONTAINER, container)
                        put(Favorites.SCREEN, screen)
                        put(Favorites.CELLX, x)
                        put(Favorites.CELLY, y)
                        put(Favorites.SPANX, span.x)
                        put(Favorites.SPANY, span.y)
                        put(Favorites.ITEM_TYPE, Favorites.ITEM_TYPE_APPWIDGET)
                        put(Favorites.APPWIDGET_ID, LauncherAppWidgetInfo.NO_ID)
                        put(Favorites.APPWIDGET_PROVIDER, widget.info.provider.flattenToString())
                        put(Favorites.RESTORED, LauncherAppWidgetInfo.FLAG_ID_NOT_VALID or LauncherAppWidgetInfo.FLAG_PROVIDER_NOT_READY)
                        put(Favorites.PROFILE_ID, userCache.getSerialNumberForUser(widget.user))
                    }
                    if (controller.insert(values) >= 0) written++
                }

                is ImportItem.App -> appValues(item.key, container, screen, x, y, 0)?.let {
                    if (controller.insert(it) >= 0) written++
                }

                is ImportItem.Folder -> {
                    val folderId = controller.generateNewItemId()
                    val folder = ContentValues().apply {
                        put(Favorites._ID, folderId)
                        put(Favorites.CONTAINER, container)
                        put(Favorites.SCREEN, screen)
                        put(Favorites.CELLX, x)
                        put(Favorites.CELLY, y)
                        put(Favorites.SPANX, 1)
                        put(Favorites.SPANY, 1)
                        put(Favorites.ITEM_TYPE, Favorites.ITEM_TYPE_FOLDER)
                        put(Favorites.TITLE, item.name)
                    }
                    if (controller.insert(folder) < 0) return
                    written++
                    item.keys.forEachIndexed { rank, key ->
                        appValues(key, folderId, 0, rank, 0, rank)?.let { controller.insert(it) }
                    }
                }
            }
        }

        val screens = layout.pages.indices.map { firstScreen + it }
        for ((pageIndex, page) in layout.pages.withIndex()) {
            for (placed in page) {
                insertItem(placed.item, Favorites.CONTAINER_DESKTOP, screens[pageIndex], placed.cell.col, placed.cell.row, placed.span)
            }
        }
        // Hotseat items use their slot as both screen and x.
        for ((slot, item) in layout.hotseat) {
            insertItem(item, Favorites.CONTAINER_HOTSEAT, slot, slot, 0)
        }

        // The saved page order would otherwise keep pages that no longer exist, or put new ones first.
        val prefs = LauncherPrefs.get(context)
        val order = when (mode) {
            Mode.REPLACE -> screens

            Mode.ADD_PAGES -> {
                val existing = prefs.get(LauncherPrefs.WORKSPACE_SCREEN_ORDER)
                    .split(",").mapNotNull { it.trim().toIntOrNull() }
                    .ifEmpty { desktopScreens(context).filter { it !in screens } }
                existing + screens.filter { it !in existing }
            }
        }
        prefs.putSync(LauncherPrefs.WORKSPACE_SCREEN_ORDER to order.joinToString(","))
        // A freshly created database is flagged to be filled with the default layout on its next load,
        // which would replace the import.
        controller.clearEmptyDbFlag()
        return written
    }

    private fun countWhere(context: Context, selection: String): Int = LauncherAppState.getInstance(context).model.modelDbController
        .query(arrayOf(Favorites._ID), selection, null, null).use { it.count }

    private fun maxScreen(context: Context): Int = desktopScreens(context).maxOrNull() ?: -1

    private fun desktopScreens(context: Context): List<Int> = LauncherAppState.getInstance(context).model.modelDbController
        .query(arrayOf(Favorites.SCREEN), "${Favorites.CONTAINER} = ${Favorites.CONTAINER_DESKTOP}", null, null)
        .use { cursor ->
            val screens = sortedSetOf<Int>()
            while (cursor.moveToNext()) screens += cursor.getInt(0)
            screens.toList()
        }
}
