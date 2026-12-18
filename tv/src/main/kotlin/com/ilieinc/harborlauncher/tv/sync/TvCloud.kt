package com.ilieinc.harborlauncher.tv.sync

import com.google.firebase.firestore.Blob
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.SnapshotMetadata
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.Transaction
import com.ilieinc.harborlauncher.sync.core.AccountState
import com.ilieinc.harborlauncher.sync.core.Chunker
import com.ilieinc.harborlauncher.sync.core.DeviceRecord
import com.ilieinc.harborlauncher.sync.core.SyncGroup
import com.ilieinc.harborlauncher.sync.core.WallpaperContent
import com.ilieinc.harborlauncher.sync.core.WallpaperMeta
import com.ilieinc.harborlauncher.sync.core.WallpaperRules
import com.ilieinc.harborlauncher.tv.core.TvState

/**
 * Firestore I/O for the TV. It shares the phone app's layout (see firebase/firestore.rules) and adds one document:
 *
 *   users/{uid}/groups/{groupId}/tv/current   TvState (favorites, app order, hidden apps, TV settings)
 *
 * and uses the group's `wallpaper/current` for the TV group's wallpaper photo, in the phone layout.
 */
class TvCloud(private val db: FirebaseFirestore = FirebaseFirestore.getInstance()) {
    private fun user(uid: String) = db.collection("users").document(uid)
    private fun groups(uid: String) = user(uid).collection("groups")
    private fun devices(uid: String) = user(uid).collection("devices")
    private fun group(uid: String, groupId: String) = groups(uid).document(groupId)
    private fun tvDoc(uid: String, groupId: String) = group(uid, groupId).collection("tv").document("current")
    private fun wallpaper(uid: String, groupId: String) = group(uid, groupId).collection("wallpaper").document("current")

    // ------------------------------------------------------------------ groups and devices

    // Source.SERVER can still overlay pending writes from this client.
    private fun requireConfirmed(metadata: SnapshotMetadata) {
        check(!metadata.isFromCache && !metadata.hasPendingWrites()) { "Sync is waiting for confirmed cloud data. Try again shortly." }
    }

    suspend fun loadAccount(uid: String): AccountState {
        val groupDocs = groups(uid).get(Source.SERVER).await().also { requireConfirmed(it.metadata) }.documents
        val deviceDocs = devices(uid).get(Source.SERVER).await().also { requireConfirmed(it.metadata) }.documents
        return AccountState(
            groups = groupDocs.mapNotNull { doc -> doc.data?.let { SyncGroup.fromMap(doc.id, it) } },
            devices = deviceDocs.mapNotNull { doc -> doc.data?.let { DeviceRecord.fromMap(doc.id, it) } },
        )
    }

    /** Writes what differs between [old] and [new] in one transaction, like the phone app's `CloudStore.persist`. */
    suspend fun persist(uid: String, old: AccountState, new: AccountState) {
        try {
            commit(uid, old, new, includeFormFactor = true)
        } catch (e: FirebaseFirestoreException) {
            // Rules published before form factors existed reject the field; keep syncing without it.
            if (e.code != FirebaseFirestoreException.Code.PERMISSION_DENIED) throw e
            commit(uid, old, new, includeFormFactor = false)
        }
    }

    private suspend fun commit(uid: String, old: AccountState, new: AccountState, includeFormFactor: Boolean) {
        val groupIds = (old.groups + new.groups).map { it.id }.distinct().filter { old.group(it) != new.group(it) }
        val deviceIds = (old.devices + new.devices).map { it.id }.distinct().filter { old.device(it) != new.device(it) }
        if (groupIds.isEmpty() && deviceIds.isEmpty()) return
        db.runTransaction(
            Transaction.Function<Unit> { tx ->
                // A last-seen refresh must never undo a concurrent rename, removal or group change.
                for (id in groupIds) {
                    val snapshot = tx.get(groups(uid).document(id))
                    val current = snapshot.data?.let { SyncGroup.fromMap(id, it) }
                    check(snapshot.exists() == (old.group(id) != null) && current == old.group(id)) { "Groups changed. Try again." }
                }
                for (id in deviceIds) {
                    val snapshot = tx.get(devices(uid).document(id))
                    val current = snapshot.data?.let { DeviceRecord.fromMap(id, it) }
                    check(snapshot.exists() == (old.device(id) != null) && current == old.device(id)) { "Devices changed. Try again." }
                }
                for (id in groupIds) {
                    val ref = groups(uid).document(id)
                    val group = new.group(id)
                    if (group == null) tx.delete(ref) else tx.set(ref, group.toMap())
                }
                for (id in deviceIds) {
                    val ref = devices(uid).document(id)
                    val device = new.device(id)
                    if (device == null) tx.delete(ref) else tx.set(ref, device.toMap(includeFormFactor))
                }
                Unit
            },
        ).await()
    }

    fun newGroupId(uid: String): String = groups(uid).document().id

    // ------------------------------------------------------------------ the TV group's state

    private fun checkMembership(tx: Transaction, uid: String, groupId: String, deviceId: String) {
        check(tx.get(devices(uid).document(deviceId)).getString(DeviceRecord.GROUP_ID) == groupId && tx.get(group(uid, groupId)).exists()) {
            "This TV’s group changed. Sync again."
        }
    }

    /** Read the layout and this TV's membership at the same server snapshot. */
    suspend fun fetchTv(uid: String, groupId: String, deviceId: String): TvState? = db.runTransaction(
        Transaction.Function<TvState?> { tx ->
            checkMembership(tx, uid, groupId, deviceId)
            val snapshot = tx.get(tvDoc(uid, groupId))
            if (!snapshot.exists()) return@Function null
            checkNotNull(TvState.fromMap(snapshot.data)) { "This TV layout is invalid or needs a newer Harbor version." }
        },
    ).await()

    /**
     * Stores [state] as the next revision, but only if the cloud copy is still [expectedRevision] (0: none).
     * Returns the stored state, or null when another TV got there first (the caller merges again).
     */
    suspend fun uploadTv(uid: String, groupId: String, state: TvState, expectedRevision: Long): TvState? {
        val ref = tvDoc(uid, groupId)
        return db.runTransaction(
            Transaction.Function<TvState?> { tx ->
                checkMembership(tx, uid, groupId, state.deviceId)
                val snapshot = tx.get(ref)
                val remoteRevision = if (snapshot.exists()) checkNotNull(TvState.fromMap(snapshot.data)).revision else 0L
                if (remoteRevision != expectedRevision) return@Function null
                val next = state.copy(revision = remoteRevision + 1)
                tx.set(ref, next.toMap())
                next
            },
        ).await()
    }

    fun listenTv(uid: String, groupId: String, onState: (TvState?) -> Unit): ListenerRegistration = tvDoc(uid, groupId).addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
        if (error == null && snapshot != null && !snapshot.metadata.isFromCache && !snapshot.metadata.hasPendingWrites()) {
            onState(TvState.fromMap(snapshot.data))
        }
    }

    suspend fun deleteTv(uid: String, groupId: String) {
        tvDoc(uid, groupId).delete().await()
    }

    // ------------------------------------------------------------------ the TV group's wallpaper photo

    suspend fun fetchWallpaperMeta(uid: String, groupId: String): WallpaperMeta? = WallpaperMeta.fromMap(wallpaper(uid, groupId).get(Source.SERVER).await().also { requireConfirmed(it.metadata) }.data)

    /** Reads one wallpaper image, or null if its chunks are missing or do not add up to its hash. */
    suspend fun downloadWallpaper(uid: String, groupId: String, image: WallpaperContent.Image): ByteArray? {
        val chunks = wallpaper(uid, groupId).collection("chunks")
        val parts = ArrayList<ByteArray>(image.chunks)
        for (i in 0 until image.chunks) {
            parts += chunks.document(WallpaperRules.chunkId(image.sha256, i)).get(Source.SERVER).await().getBlob("data")?.toBytes() ?: return null
        }
        val bytes = Chunker.join(parts)
        return bytes.takeIf { it.size == image.size && Chunker.sha256Hex(it) == image.sha256 }
    }

    /**
     * Makes [bytes] the group's wallpaper photo, in the same layout phone groups use: chunks named after the image's
     * hash first, then the metadata as the next revision. Old chunks are left for the next upload to replace.
     */
    suspend fun uploadWallpaper(uid: String, groupId: String, bytes: ByteArray, width: Int, height: Int, deviceId: String, deviceName: String) {
        val sha = Chunker.sha256Hex(bytes)
        val parts = Chunker.split(bytes, WallpaperRules.CHUNK_SIZE)
        val image = WallpaperContent.Image(sha, bytes.size, parts.size, width, height)
        require(WallpaperRules.isValid(image)) { "The photo is too large to sync." }
        val chunks = wallpaper(uid, groupId).collection("chunks")
        parts.forEachIndexed { i, part ->
            chunks.document(WallpaperRules.chunkId(sha, i)).set(mapOf("i" to i.toLong(), "sha256" to sha, "data" to Blob.fromBytes(part))).await()
        }
        val ref = wallpaper(uid, groupId)
        db.runTransaction(
            Transaction.Function<Unit> { tx ->
                val revision = WallpaperMeta.fromMap(tx.get(ref).data)?.revision ?: 0L
                val meta = WallpaperMeta(revision + 1, System.currentTimeMillis(), deviceId, deviceName, image, WallpaperContent.SameAsHome)
                tx.set(ref, meta.toMap())
                Unit
            },
        ).await()
    }

    fun listenWallpaper(uid: String, groupId: String, onMeta: (WallpaperMeta?) -> Unit): ListenerRegistration = wallpaper(uid, groupId).addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
        if (error == null && snapshot != null && !snapshot.metadata.isFromCache && !snapshot.metadata.hasPendingWrites()) {
            onMeta(WallpaperMeta.fromMap(snapshot.data))
        }
    }
}
