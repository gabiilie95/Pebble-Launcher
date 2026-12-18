package com.ilieinc.harborlauncher.sync.core

/** Metadata of the cloud copy, readable without downloading the payload. */
data class RemoteMeta(val revision: Long, val updatedAtMs: Long, val deviceId: String)

/** Bookkeeping for sync that lives on this device only. */
data class SyncLocal(
    val deviceId: String = "",
    /** Cloud revision this device last pulled or pushed; 0 means never synced. */
    val baseRevision: Long = 0,
    /** True when local data differs from what was last synced. Derived from [fingerprint] by the caller. */
    val dirty: Boolean = false,
    val localUpdatedAtMs: Long = 0,
    val enabled: Boolean = true,
    val lastSyncedAtMs: Long = 0,
    /** Fingerprint of the local data at the last sync point; null until captured. */
    val fingerprint: String? = null,
    /** A pull just replaced local data and the launcher has not yet settled (e.g. grid migration). */
    val settlePending: Boolean = false,
    /** An outgoing merge may reach Firestore before this device can safely apply it. */
    val pendingMergeRevision: Long = 0,
)

sealed interface SyncAction {
    /** Nothing to do. */
    data object Noop : SyncAction

    /** The cloud copy is our own earlier write; just record its revision. */
    data class AdoptBase(val revision: Long) : SyncAction

    /** Upload local state as the next revision. */
    data object Push : SyncAction

    /**
     * Replace local state with the cloud copy. [conflict] means local edits were pending and are
     * being discarded, so the caller should keep a backup the user can restore.
     */
    data class Pull(val conflict: Boolean) : SyncAction

    /**
     * Both sides changed since this device's last sync: merge item by item (see [LayoutMerge]),
     * apply the result here and upload it. Neither side's edits are thrown away.
     */
    data object Merge : SyncAction

    /** First sync on a device that has local data and the cloud has data too: let the user pick a side. */
    data object AskUser : SyncAction
}

/**
 * Pure decision logic for sync. When both sides changed, the layouts are merged item by item
 * instead of the newer edit replacing the other side's whole layout: device clocks and "edit"
 * times (which background writes also bump) decided which device lost its icons.
 */
object SyncDecider {
    fun decide(local: SyncLocal, remote: RemoteMeta?, localIsPristine: Boolean): SyncAction {
        val neverSynced = local.baseRevision == 0L

        if (remote == null) {
            // Nothing in the cloud yet. Don't upload an untouched fresh-install layout.
            return if (neverSynced && localIsPristine && !local.dirty) SyncAction.Noop else SyncAction.Push
        }

        // Our own upload can contain edits from another device we have not applied yet.
        val unapplied = remote.revision == local.pendingMergeRevision && remote.revision > local.baseRevision
        val ownWrite = remote.deviceId == local.deviceId && !unapplied
        val base = if (ownWrite) maxOf(local.baseRevision, remote.revision) else local.baseRevision

        if (neverSynced && !ownWrite) {
            return if (localIsPristine) SyncAction.Pull(conflict = false) else SyncAction.AskUser
        }

        return when {
            remote.revision == base -> when {
                local.dirty -> SyncAction.Push
                base != local.baseRevision -> SyncAction.AdoptBase(base)
                else -> SyncAction.Noop
            }
            remote.revision > base -> if (local.dirty) SyncAction.Merge else SyncAction.Pull(conflict = false)
            // The cloud copy is older than what we last saw: it was reset or restored.
            else -> if (local.dirty) SyncAction.Push else SyncAction.Pull(conflict = false)
        }
    }
}
