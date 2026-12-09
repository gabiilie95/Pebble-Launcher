package com.ilieinc.harborlauncher.sync

import android.content.ContentValues
import android.content.Context
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteDatabase
import android.provider.BaseColumns
import android.util.Log
import com.android.launcher3.LauncherAppState
import com.android.launcher3.LauncherSettings.Favorites
import com.ilieinc.harborlauncher.HarborProto.BackupInfo
import com.ilieinc.harborlauncher.backup.HarborBackup
import com.ilieinc.harborlauncher.backup.MatchSystemApps
import com.ilieinc.harborlauncher.preferences2.PreferenceManager2
import com.ilieinc.harborlauncher.preferences2.firstCached
import com.ilieinc.harborlauncher.sync.core.Chunker
import com.ilieinc.harborlauncher.sync.core.LayoutGrid
import com.ilieinc.harborlauncher.sync.core.LayoutItem
import com.ilieinc.harborlauncher.sync.core.LayoutMerge
import com.ilieinc.harborlauncher.sync.core.LayoutMerge.Container
import com.ilieinc.harborlauncher.sync.core.LayoutMerge.Source
import com.ilieinc.harborlauncher.sync.core.LayoutSnapshot
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Android side of the item-by-item layout merge ([LayoutMerge]): reads layouts out of sync payloads
 * and the live database, and writes a merged payload.
 *
 * The merged payload is this device's own export with its layout database edited: rows the other
 * device removed are deleted, its moves applied, and its new rows copied in (with the main profile
 * mapped to this device's, and work profile rows marked the way [com.ilieinc.harborlauncher.backup.KeepWorkProfileItems]
 * expects). Settings come from this device if they changed here since the last sync, else from the group.
 */
object SyncMerge {
    private const val TAG = "SyncMerge"

    private const val LAYOUT_DB = HarborBackup.LAUNCHER_DB_FILE_NAME
    private const val WORK_TABLE = "harbor_work_items"
    private const val ROLES_TABLE = "harbor_app_roles"

    private val COLUMNS = arrayOf(
        BaseColumns._ID,
        Favorites.ITEM_TYPE,
        Favorites.CONTAINER,
        Favorites.SCREEN,
        Favorites.CELLX,
        Favorites.CELLY,
        Favorites.SPANX,
        Favorites.SPANY,
        Favorites.RANK,
        Favorites.TITLE,
        Favorites.INTENT,
        Favorites.APPWIDGET_PROVIDER,
    )

    /** [changesLocal]: the merged payload differs from this device's own layout or settings. */
    class Outcome(val bytes: ByteArray, val result: LayoutMerge.Result?, val changesLocal: Boolean)

    // ------------------------------------------------------------------ reading layouts

    /** The layout in a sync payload, or null if it has none. */
    suspend fun itemsOf(context: Context, payload: ByteArray): List<LayoutItem>? = withContext(Dispatchers.IO) {
        val db = unzip(payload)[LAYOUT_DB] ?: return@withContext null
        withDatabase(context, db, "read") { readItems(it) }
    }

    /** This device's live layout, as export would write it (apps swapped on this device count as the original). */
    suspend fun liveItems(context: Context): List<LayoutItem>? = withContext(Dispatchers.IO) {
        runCatching {
            CloudBackup.checkpoint(context)
            LauncherAppState.getInstance(context).model.modelDbController
                .query(COLUMNS, null, null, null)
                .use { readCursor(it, mapIntent = true) }
        }.onFailure { Log.w(TAG, "could not read the live layout", it) }.getOrNull()
    }

    /** Hash of a payload's settings files. */
    fun settingsHash(payload: ByteArray): String = settingsHashOf(unzip(payload))

    /** Hash of this device's settings files as export would copy them. */
    fun liveSettingsHash(context: Context): String = settingsHashOf(
        HarborBackup.getFiles(context, forRestore = false)
            .filter { (name, file) -> isSettingsEntry(name) && file.exists() }
            .mapValues { (_, file) -> file.readBytes() },
    )

    private fun settingsHashOf(entries: Map<String, ByteArray>): String {
        val out = ByteArrayOutputStream()
        for ((name, bytes) in entries.filterKeys { isSettingsEntry(it) }.toSortedMap()) {
            out.write(name.toByteArray())
            out.write(0)
            out.write(bytes)
            out.write(0)
        }
        return Chunker.sha256Hex(out.toByteArray())
    }

    /** Settings are every file of a backup except the layout, its description and its pictures. */
    private fun isSettingsEntry(name: String): Boolean = name !in NOT_SETTINGS

    private val NOT_SETTINGS = setOf(
        LAYOUT_DB,
        HarborBackup.INFO_FILE_NAME,
        HarborBackup.SCREENSHOT_FILE_NAME,
        HarborBackup.WALLPAPER_FILE_NAME,
    )

    // ------------------------------------------------------------------ merging

    /**
     * Merges [remote] (the group's payload) into [local] (this device's export) against [base] (this
     * device's layout at its last sync, or null if unknown). Returns [local] unchanged if [remote] has
     * no layout.
     */
    suspend fun merge(context: Context, local: ByteArray, remote: ByteArray, base: LayoutSnapshot?): Outcome = withContext(Dispatchers.IO) {
        val localEntries = unzip(local)
        val remoteEntries = unzip(remote)
        val localDb = localEntries[LAYOUT_DB]
        val remoteDb = remoteEntries[LAYOUT_DB]
        if (localDb == null || remoteDb == null) {
            return@withContext if (localDb == null) Outcome(remote, null, changesLocal = true) else Outcome(local, null, changesLocal = false)
        }

        val localGrid = gridOf(localEntries)
        val remoteGrid = gridOf(remoteEntries)
        val grid = LayoutGrid(
            columns = localGrid?.first ?: 5,
            rows = localGrid?.second ?: 5,
            hotseat = localGrid?.third ?: 5,
            reservedTopRowsOnFirstPage = if (smartspaceOn(context)) 1 else 0,
        )
        val sameGrid = localGrid != null && localGrid == remoteGrid

        val remoteFile = tempFile(context, "remote")
        val localFile = tempFile(context, "local")
        try {
            remoteFile.writeBytes(remoteDb)
            localFile.writeBytes(localDb)
            val result: LayoutMerge.Result
            SQLiteDatabase.openDatabase(remoteFile.path, null, SQLiteDatabase.OPEN_READWRITE).use { rdb ->
                SQLiteDatabase.openDatabase(localFile.path, null, SQLiteDatabase.OPEN_READWRITE).use { ldb ->
                    ldb.rawQuery("PRAGMA journal_mode=DELETE", null).use { it.moveToFirst() }
                    val localItems = readItems(ldb)
                    result = LayoutMerge.merge(base?.items, localItems, readItems(rdb), grid, sameGrid)
                    // What a sync removes here, so a vanished icon can be traced in logcat (tag SyncMerge).
                    localItems.filter { it.id in result.deleted }.forEach { item ->
                        Log.i(TAG, "removed (gone on the other device): ${item.title ?: LayoutMerge.packageOf(item) ?: item.itemType}")
                    }
                    write(ldb, rdb, result)
                }
            }
            Log.i(TAG, "merged (base ${if (base == null) "unknown" else "r" + base.revision}, same grid $sameGrid): ${result.added.size} added, ${result.deleted.size} removed, ${result.moved.size} moved")

            val baseSettings = base?.settingsHash
            val localSettings = settingsHashOf(localEntries)
            val settingsFromRemote = baseSettings != null && localSettings == baseSettings && settingsHashOf(remoteEntries) != localSettings
            val merged = LinkedHashMap(localEntries)
            merged[LAYOUT_DB] = localFile.readBytes()
            if (settingsFromRemote) {
                merged.keys.filter { isSettingsEntry(it) }.forEach { merged.remove(it) }
                remoteEntries.filterKeys { isSettingsEntry(it) }.forEach { (name, bytes) -> merged[name] = bytes }
            }
            Outcome(zip(merged), result, changesLocal = result.changesLocal || settingsFromRemote)
        } finally {
            remoteFile.delete()
            localFile.delete()
            File(localFile.path + "-journal").delete()
            File(remoteFile.path + "-journal").delete()
        }
    }

    private fun write(ldb: SQLiteDatabase, rdb: SQLiteDatabase, result: LayoutMerge.Result) {
        val localColumns = columnsOf(ldb)
        val localDefault = defaultProfileId(ldb)
        val remoteDefault = defaultProfileId(rdb)
        val remoteWork = readWorkIds(rdb)
        var nextId = ldb.rawQuery("SELECT MAX(${BaseColumns._ID}) FROM ${Favorites.TABLE_NAME}", null).use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) + 1 else 1L
        }
        val newIds = HashMap<Long, Long>()
        val workMarkers = ArrayList<Pair<Long, String>>()

        fun containerId(container: Container): Long = when (container) {
            Container.Desktop -> LayoutMerge.DESKTOP
            Container.Hotseat -> LayoutMerge.HOTSEAT
            is Container.LocalFolder -> container.id
            is Container.RemoteFolder -> newIds[container.id] ?: LayoutMerge.DESKTOP
        }

        fun ContentValues.placement(p: LayoutMerge.Placement) {
            put(Favorites.CONTAINER, containerId(p.container))
            put(Favorites.SCREEN, p.screen)
            put(Favorites.CELLX, p.cellX)
            put(Favorites.CELLY, p.cellY)
            put(Favorites.SPANX, p.spanX)
            put(Favorites.SPANY, p.spanY)
            put(Favorites.RANK, p.rank)
        }

        ldb.beginTransaction()
        try {
            val localHasWork = hasTable(ldb, WORK_TABLE)
            for (id in result.deleted) {
                ldb.delete(Favorites.TABLE_NAME, "${BaseColumns._ID} = ?", arrayOf(id.toString()))
                if (localHasWork) ldb.delete(WORK_TABLE, "itemId = ?", arrayOf(id.toString()))
            }
            for (item in result.items) {
                when (val source = item.source) {
                    is Source.Local -> if (source.id in result.moved) {
                        val values = ContentValues().apply { placement(item.placement) }
                        ldb.update(Favorites.TABLE_NAME, values, "${BaseColumns._ID} = ?", arrayOf(source.id.toString()))
                    }

                    is Source.Remote -> {
                        val values = rdb.query(Favorites.TABLE_NAME, null, "${BaseColumns._ID} = ?", arrayOf(source.id.toString()), null, null, null).use { c ->
                            if (!c.moveToFirst()) null else ContentValues().also { DatabaseUtils.cursorRowToContentValues(c, it) }
                        } ?: continue
                        values.keySet().toList().filter { it !in localColumns }.forEach { values.remove(it) }
                        val newId = nextId++
                        newIds[source.id] = newId
                        values.put(BaseColumns._ID, newId)
                        values.placement(item.placement)
                        val profile = values.getAsLong(Favorites.PROFILE_ID)
                        val isWork = (profile != null && remoteDefault != null && profile != remoteDefault) || source.id in remoteWork
                        if (localDefault != null) values.put(Favorites.PROFILE_ID, localDefault)
                        if (isWork) {
                            val item = LayoutItem(
                                newId, values.getAsInteger(Favorites.ITEM_TYPE) ?: 0, 0, 0, 0, 0, 1, 1, 0, null,
                                values.getAsString(Favorites.INTENT), values.getAsString(Favorites.APPWIDGET_PROVIDER),
                            )
                            LayoutMerge.packageOf(item)?.let { workMarkers += newId to it }
                        }
                        ldb.insertOrThrow(Favorites.TABLE_NAME, null, values)
                    }
                }
            }
            if (workMarkers.isNotEmpty()) {
                ldb.execSQL("CREATE TABLE IF NOT EXISTS $WORK_TABLE (itemId INTEGER PRIMARY KEY, package TEXT NOT NULL)")
                for ((id, pkg) in workMarkers) {
                    ldb.insertWithOnConflict(
                        WORK_TABLE,
                        null,
                        ContentValues().apply {
                            put("itemId", id)
                            put("package", pkg)
                        },
                        SQLiteDatabase.CONFLICT_REPLACE,
                    )
                }
            }
            copyRoleTags(ldb, rdb)
            ldb.setTransactionSuccessful()
        } finally {
            ldb.endTransaction()
        }
    }

    /** System app tags (see [MatchSystemApps]) of both layouts, so swaps keep working for added items. */
    private fun copyRoleTags(ldb: SQLiteDatabase, rdb: SQLiteDatabase) {
        if (!hasTable(rdb, ROLES_TABLE)) return
        if (!hasTable(ldb, ROLES_TABLE)) {
            val create = rdb.rawQuery("SELECT sql FROM sqlite_master WHERE type = 'table' AND name = ?", arrayOf(ROLES_TABLE)).use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            } ?: return
            ldb.execSQL(create)
        }
        rdb.query(ROLES_TABLE, null, null, null, null, null, null).use { c ->
            while (c.moveToNext()) {
                val values = ContentValues().also { DatabaseUtils.cursorRowToContentValues(c, it) }
                ldb.insertWithOnConflict(ROLES_TABLE, null, values, SQLiteDatabase.CONFLICT_IGNORE)
            }
        }
    }

    // ------------------------------------------------------------------ helpers

    private fun readItems(db: SQLiteDatabase): List<LayoutItem> = db.query(Favorites.TABLE_NAME, COLUMNS, null, null, null, null, null).use { readCursor(it, mapIntent = false) }

    private fun readCursor(c: android.database.Cursor, mapIntent: Boolean): List<LayoutItem> {
        val out = ArrayList<LayoutItem>()
        while (c.moveToNext()) {
            val intent = if (c.isNull(10)) null else c.getString(10)
            out += LayoutItem(
                id = c.getLong(0),
                itemType = c.getInt(1),
                container = c.getLong(2),
                screen = c.getInt(3),
                cellX = c.getInt(4),
                cellY = c.getInt(5),
                spanX = c.getInt(6),
                spanY = c.getInt(7),
                rank = c.getInt(8),
                title = if (c.isNull(9)) null else c.getString(9),
                intent = if (mapIntent) MatchSystemApps.originalIntentUri(intent) else intent,
                provider = if (c.isNull(11)) null else c.getString(11),
            )
        }
        return out
    }

    private fun <T> withDatabase(context: Context, bytes: ByteArray, tag: String, block: (SQLiteDatabase) -> T): T? {
        val file = tempFile(context, tag)
        return try {
            file.writeBytes(bytes)
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use(block)
        } catch (t: Throwable) {
            Log.w(TAG, "could not read a synced layout", t)
            null
        } finally {
            file.delete()
        }
    }

    private fun tempFile(context: Context, tag: String) = File(context.cacheDir, "harbor-merge-$tag.db")

    private fun columnsOf(db: SQLiteDatabase): Set<String> = db.rawQuery("PRAGMA table_info (${Favorites.TABLE_NAME})", null).use { c ->
        val name = c.getColumnIndex("name")
        buildSet { while (c.moveToNext()) add(c.getString(name)) }
    }

    /** The layout's main profile: the default value of the favorites table's profile column. */
    private fun defaultProfileId(db: SQLiteDatabase): Long? = db.rawQuery("PRAGMA table_info (${Favorites.TABLE_NAME})", null).use { c ->
        val name = c.getColumnIndex("name")
        val default = c.getColumnIndex("dflt_value")
        while (c.moveToNext()) {
            if (c.getString(name) == Favorites.PROFILE_ID) return c.getString(default)?.toLongOrNull()
        }
        null
    }

    private fun readWorkIds(db: SQLiteDatabase): Set<Long> = if (!hasTable(db, WORK_TABLE)) {
        emptySet()
    } else {
        db.rawQuery("SELECT itemId FROM $WORK_TABLE", null).use { c -> buildSet { while (c.moveToNext()) add(c.getLong(0)) } }
    }

    private fun hasTable(db: SQLiteDatabase, table: String): Boolean = db.rawQuery("SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ?", arrayOf(table)).use { it.moveToFirst() }

    /** Columns, rows and hotseat size of the device that wrote a payload. */
    private fun gridOf(entries: Map<String, ByteArray>): Triple<Int, Int, Int>? = runCatching {
        val info = BackupInfo.parseFrom(entries[HarborBackup.INFO_FILE_NAME] ?: return null)
        val (columns, rows) = info.gridState.gridSize.split(",").map { it.trim().toInt() }
        Triple(columns, rows, info.gridState.hotseatCount)
    }.getOrNull()

    private fun smartspaceOn(context: Context): Boolean = runCatching { PreferenceManager2.INSTANCE.get(context).enableSmartspace.firstCached() }.getOrDefault(true)

    fun unzip(bytes: ByteArray): LinkedHashMap<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                out[entry.name] = zip.readBytes()
            }
        }
        return out
    }

    private fun zip(entries: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }
}
