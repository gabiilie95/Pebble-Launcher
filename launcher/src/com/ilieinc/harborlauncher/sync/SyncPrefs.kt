package com.ilieinc.harborlauncher.sync

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.core.content.edit
import com.ilieinc.harborlauncher.sync.core.CrashLoopRules
import com.ilieinc.harborlauncher.sync.core.SyncLocal
import com.ilieinc.harborlauncher.sync.core.forGroupChange
import java.util.UUID

/**
 * Sync bookkeeping that lives on this device only. It sits in its own preferences file so that
 * restoring a backup (which rewrites the launcher's own files) never touches it.
 */
class SyncPrefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** Stable random id for this installation; identifies the device in the account's device list. */
    val deviceId: String
        get() = sp.getString(KEY_DEVICE_ID, null) ?: UUID.randomUUID().toString().also { id ->
            sp.edit { putString(KEY_DEVICE_ID, id) }
        }

    val defaultDeviceName: String
        get() = listOf(Build.MANUFACTURER, Build.MODEL)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .replaceFirstChar { it.uppercase() }
            .ifBlank { "Android device" }

    var enabled: Boolean
        get() = sp.getBoolean(KEY_ENABLED, true)
        set(value) = sp.edit { putBoolean(KEY_ENABLED, value) }

    /** The group this device last knew it belonged to; the cloud device record is the source of truth. */
    val groupId: String?
        get() = sp.getString(KEY_GROUP_ID, null)

    /** A restart must never pair the new group with the previous group's merge base. */
    fun changeGroup(groupId: String?) {
        val reset = load().forGroupChange()
        sp.edit(commit = true) {
            putString(KEY_GROUP_ID, groupId)
            remove(KEY_FORCE_PUSH)
            putSyncState(reset)
        }
    }

    fun load(): SyncLocal = SyncLocal(
        deviceId = deviceId,
        baseRevision = sp.getLong(KEY_BASE_REVISION, 0),
        dirty = false, // derived from the fingerprint at decision time
        localUpdatedAtMs = sp.getLong(KEY_LOCAL_UPDATED_AT, 0),
        enabled = enabled,
        lastSyncedAtMs = sp.getLong(KEY_LAST_SYNCED_AT, 0),
        fingerprint = sp.getString(KEY_FINGERPRINT, null),
        settlePending = sp.getBoolean(KEY_SETTLE_PENDING, false),
        pendingMergeRevision = sp.getLong(KEY_PENDING_MERGE, 0),
    )

    /** Written with commit() because a restore may kill the process right after. */
    fun save(local: SyncLocal) {
        sp.edit(commit = true) { putSyncState(local) }
    }

    private fun SharedPreferences.Editor.putSyncState(local: SyncLocal) {
        putLong(KEY_BASE_REVISION, local.baseRevision)
        putLong(KEY_LOCAL_UPDATED_AT, local.localUpdatedAtMs)
        putLong(KEY_LAST_SYNCED_AT, local.lastSyncedAtMs)
        putBoolean(KEY_SETTLE_PENDING, local.settlePending)
        putLong(KEY_PENDING_MERGE, local.pendingMergeRevision)
        if (local.fingerprint == null) remove(KEY_FINGERPRINT) else putString(KEY_FINGERPRINT, local.fingerprint)
    }

    fun clearAccountData() {
        sp.edit(commit = true) {
            remove(KEY_GROUP_ID)
            remove(KEY_BASE_REVISION)
            remove(KEY_LAST_SYNCED_AT)
            remove(KEY_FINGERPRINT)
            remove(KEY_SETTLE_PENDING)
            remove(KEY_PENDING_MERGE)
            remove(KEY_FORCE_PUSH)
        }
    }

    /**
     * The next upload replaces the group's layout with this device's as it is, without merging: set
     * after the person restored a backup on purpose.
     */
    var forcePush: Boolean
        get() = sp.getBoolean(KEY_FORCE_PUSH, false)
        set(value) = sp.edit(commit = true) { putBoolean(KEY_FORCE_PUSH, value) }

    var conflictBackupAtMs: Long
        get() = sp.getLong(KEY_CONFLICT_BACKUP_AT, 0)
        set(value) = sp.edit { putLong(KEY_CONFLICT_BACKUP_AT, value) }

    /** When a layout from the cloud last replaced this device's layout (see [CloudBackup.saveBeforeApply]). */
    var layoutAppliedAtMs: Long
        get() = sp.getLong(KEY_LAYOUT_APPLIED_AT, 0)
        set(value) = sp.edit(commit = true) { putLong(KEY_LAYOUT_APPLIED_AT, value) }

    /** When recent layouts from the cloud were applied, to notice sync restarting Harbor over and over. */
    var recentApplies: List<Long>
        get() = CrashLoopRules.decode(sp.getString(KEY_RECENT_APPLIES, null))
        set(value) = sp.edit(commit = true) { putString(KEY_RECENT_APPLIES, CrashLoopRules.encode(value)) }

    /** Upload a cloud backup of this device's layout before a sync replaces its unsynced edits. */
    var autoBackupBeforePull: Boolean
        get() = sp.getBoolean(KEY_AUTO_BACKUP, true)
        set(value) = sp.edit { putBoolean(KEY_AUTO_BACKUP, value) }

    private companion object {
        const val FILE = "harbor_cloud_sync"
        const val KEY_DEVICE_ID = "deviceId"
        const val KEY_ENABLED = "enabled"
        const val KEY_GROUP_ID = "groupId"
        const val KEY_BASE_REVISION = "baseRevision"
        const val KEY_LOCAL_UPDATED_AT = "localUpdatedAtMs"
        const val KEY_LAST_SYNCED_AT = "lastSyncedAtMs"
        const val KEY_FINGERPRINT = "fingerprint"
        const val KEY_PENDING_MERGE = "pendingMergeRevision"
        const val KEY_SETTLE_PENDING = "settlePending"
        const val KEY_CONFLICT_BACKUP_AT = "conflictBackupAtMs"
        const val KEY_AUTO_BACKUP = "autoBackupBeforePull"
        const val KEY_FORCE_PUSH = "forcePush"
        const val KEY_LAYOUT_APPLIED_AT = "layoutAppliedAtMs"
        const val KEY_RECENT_APPLIES = "recentApplies"
    }
}
