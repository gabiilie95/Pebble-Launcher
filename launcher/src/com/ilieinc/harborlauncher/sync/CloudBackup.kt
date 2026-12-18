package com.ilieinc.harborlauncher.sync

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.sqlite.db.SimpleSQLiteQuery
import com.android.launcher3.LauncherAppState
import com.android.launcher3.LauncherFiles
import com.ilieinc.harborlauncher.backup.HarborBackup
import com.ilieinc.harborlauncher.data.AppDatabase
import java.io.File
import java.util.zip.ZipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Cloud sync reuses Lawnchair's own backup format: the zip holds launcher.db (the home screen
 * layout), the preferences files and the icon/folder overrides database. Restoring goes through the
 * same path as "Restore backup", which runs Launcher3's [com.android.launcher3.provider.RestoreDbTask]:
 * layouts are re-fitted to this device's grid and apps that are not installed become
 * "restoring" icons that open the Play Store page.
 */
object CloudBackup {
    private const val TAG = "CloudBackup"

    /** Bump when the payload layout changes in a way older builds cannot read. */
    const val SCHEMA = 1

    private fun importFile(context: Context) = File(context.cacheDir, "harbor-sync-import.zip")

    private fun conflictBackupFile(context: Context) = File(context.filesDir, "harbor-sync/conflict-backup.zip")

    private fun beforeApplyFile(context: Context) = File(context.filesDir, "harbor-sync/before-apply.zip")

    /** Makes sure recent writes are in the main database files before they are copied or hashed. */
    suspend fun checkpoint(context: Context) {
        // A FULL checkpoint can return SQLITE_BUSY without throwing. The first column
        // is the busy flag. All three Room DAOs share the same preferences database.
        val busy = AppDatabase.INSTANCE.get(context).iconOverrideDao().checkpoint(SimpleSQLiteQuery("PRAGMA wal_checkpoint(FULL)"))
        check(busy == 0) { "Launcher preferences are busy. Try syncing again." }
        val db = LauncherAppState.getInstance(context).model.modelDbController.db
        db.rawQuery("PRAGMA wal_checkpoint(FULL)", null).use {
            check(it.moveToFirst() && it.getInt(0) == 0) { "The home screen is busy. Try syncing again." }
        }
    }

    /** Layout and settings, without the wallpaper (it is large and not what "my launcher" means). */
    suspend fun export(context: Context): ByteArray = withContext(Dispatchers.IO) {
        checkpoint(context)
        // The fingerprint sees in-memory values, while the backup copies the XML.
        // commit waits for any preceding asynchronous apply calls to reach disk.
        val prefs = context.getSharedPreferences(LauncherFiles.SHARED_PREFERENCES_KEY, Context.MODE_PRIVATE)
        check(prefs.edit().commit()) { "Could not save launcher preferences before sync." }
        val file = File.createTempFile("harbor-sync-export-", ".zip", context.cacheDir)
        try {
            val placeholder = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
            HarborBackup.create(context, HarborBackup.INCLUDE_LAYOUT_AND_SETTINGS, placeholder, Uri.fromFile(file))
            ZipFile(file).use { zip ->
                check((zip.getEntry(HarborBackup.LAUNCHER_DB_FILE_NAME)?.size ?: 0) > 0) { "The backup is missing the home screen." }
            }
            file.readBytes()
        } finally {
            file.delete()
        }
    }

    /**
     * Replaces this device's layout and settings with [data]. The files are swapped under the running
     * launcher, so the caller must restart the process right afterwards.
     */
    suspend fun apply(context: Context, data: ByteArray): Boolean = withContext(Dispatchers.IO) {
        val file = importFile(context)
        try {
            file.writeBytes(data)
            val backup = HarborBackup(context, Uri.fromFile(file))
            backup.readInfoAndPreview()
            backup.restore(HarborBackup.INCLUDE_LAYOUT_AND_SETTINGS)
            true
        } catch (t: Throwable) {
            Log.e(TAG, "failed to apply synced layout", t)
            false
        } finally {
            file.delete()
        }
    }

    // ------------------------------------------------------------------ safety net for overwritten local edits

    fun hasConflictBackup(context: Context): Boolean = conflictBackupFile(context).exists()

    fun saveConflictBackup(context: Context, data: ByteArray) {
        val file = conflictBackupFile(context)
        file.parentFile?.mkdirs()
        file.writeBytes(data)
    }

    fun readConflictBackup(context: Context): ByteArray? = conflictBackupFile(context).takeIf { it.exists() }?.readBytes()

    fun deleteConflictBackup(context: Context) {
        conflictBackupFile(context).delete()
    }

    // ------------------------------------------------------------------ safety net for a layout that crashes Harbor

    /**
     * This device's layout as it was just before a layout from the cloud replaced it. Crash-loop safe mode
     * ([com.ilieinc.harborlauncher.crash.CrashLoopGuard]) puts it back when Harbor keeps crashing right after.
     */
    fun saveBeforeApply(context: Context, data: ByteArray) {
        val file = beforeApplyFile(context)
        file.parentFile?.mkdirs()
        file.writeBytes(data)
    }

    fun readBeforeApply(context: Context): ByteArray? = beforeApplyFile(context).takeIf { it.exists() }?.readBytes()

    fun hasBeforeApply(context: Context): Boolean = beforeApplyFile(context).exists()
}
