package com.ilieinc.harborlauncher.sync

import com.google.firebase.firestore.Blob
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.Transaction
import com.ilieinc.harborlauncher.sync.core.AccountState
import com.ilieinc.harborlauncher.sync.core.Chunker
import com.ilieinc.harborlauncher.sync.core.DeviceRecord
import com.ilieinc.harborlauncher.sync.core.FormFactor
import com.ilieinc.harborlauncher.sync.core.PayloadMeta
import com.ilieinc.harborlauncher.sync.core.SyncAction
import com.ilieinc.harborlauncher.sync.core.SyncDecider
import com.ilieinc.harborlauncher.sync.core.SyncGroup
import com.ilieinc.harborlauncher.sync.core.SyncLocal
import kotlinx.coroutines.delay

sealed interface UploadResult {
    data class Done(val meta: PayloadMeta) : UploadResult

    /** The decision made against the freshly read cloud copy was not "push"; nothing was written. */
    data class Rejected(val action: SyncAction) : UploadResult
}

class Downloaded(val meta: PayloadMeta, val bytes: ByteArray)

/**
 * Firestore layout (everything lives under the signed-in user, see firestore.rules):
 *
 *   users/{uid}/groups/{groupId}                          name, createdAtMs
 *   users/{uid}/devices/{deviceId}                        name, groupId (the one group), lastSeenMs, model, formFactor
 *   users/{uid}/groups/{groupId}/state/current            PayloadMeta: revision, sha256, chunks, ...
 *   users/{uid}/groups/{groupId}/state/current/chunks/{n} i, revision, data (Blob)
 *
 * A device belongs to exactly one group because that membership is a single field on its own record.
 */
class CloudStore(private val db: FirebaseFirestore = FirebaseFirestore.getInstance()) {
    private fun user(uid: String) = db.collection(USERS).document(uid)
    private fun groups(uid: String) = user(uid).collection(GROUPS)
    private fun devices(uid: String) = user(uid).collection(DEVICES)
    private fun stateDoc(uid: String, groupId: String) = groups(uid).document(groupId).collection(STATE).document(CURRENT)

    private fun chunks(uid: String, groupId: String) = stateDoc(uid, groupId).collection(CHUNKS)

    // ------------------------------------------------------------------ groups and devices

    suspend fun loadAccount(uid: String): AccountState {
        val groupDocs = groups(uid).get().await().documents
        val deviceDocs = devices(uid).get().await().documents
        return AccountState(
            groups = groupDocs.mapNotNull { doc -> doc.data?.let { SyncGroup.fromMap(doc.id, it) } },
            devices = deviceDocs.mapNotNull { doc -> doc.data?.let { DeviceRecord.fromMap(doc.id, it) } },
        )
    }

    /**
     * Set once the project's published rules rejected the `formFactor` field (rules older than this
     * app). Device records are then written without it, so sync keeps working until the rules are
     * republished.
     */
    @Volatile private var formFactorRejected = false

    /** Writes only what differs between [old] and [new], in one atomic batch. */
    suspend fun persist(uid: String, old: AccountState, new: AccountState) {
        try {
            commit(uid, old, new, includeFormFactor = !formFactorRejected)
        } catch (e: FirebaseFirestoreException) {
            val retry = e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED &&
                !formFactorRejected &&
                new.devices.any { it.formFactor != FormFactor.UNKNOWN }
            if (!retry) throw e
            formFactorRejected = true
            commit(uid, old, new, includeFormFactor = false)
        }
    }

    private suspend fun commit(uid: String, old: AccountState, new: AccountState, includeFormFactor: Boolean) {
        val batch = db.batch()
        var writes = 0
        for (group in new.groups) {
            if (old.group(group.id) != group) {
                batch.set(groups(uid).document(group.id), group.toMap())
                writes++
            }
        }
        for (group in old.groups) {
            if (new.group(group.id) == null) {
                batch.delete(groups(uid).document(group.id))
                writes++
            }
        }
        for (device in new.devices) {
            if (old.device(device.id) != device) {
                batch.set(devices(uid).document(device.id), device.toMap(includeFormFactor))
                writes++
            }
        }
        for (device in old.devices) {
            if (new.device(device.id) == null) {
                batch.delete(devices(uid).document(device.id))
                writes++
            }
        }
        if (writes > 0) batch.commit().await()
    }

    /**
     * The last upload of each group (who synced it and when), for the group list. Best effort: a
     * group whose metadata cannot be read is left out.
     */
    suspend fun loadGroupStatus(uid: String, groupIds: List<String>): Map<String, PayloadMeta> = buildMap {
        for (id in groupIds) {
            val meta = runCatching { stateDoc(uid, id).get().await().data?.let { PayloadMeta.fromMap(it) } }.getOrNull()
            if (meta != null) put(id, meta)
        }
    }

    // ------------------------------------------------------------------ layout payload

    suspend fun fetchMeta(uid: String, groupId: String): PayloadMeta? {
        val snapshot = stateDoc(uid, groupId).get(Source.SERVER).await()
        return snapshot.data?.let { PayloadMeta.fromMap(it) }
    }

    /**
     * Reads the current payload. The metadata and its chunks are separate reads, so if another device
     * uploads in between the pieces will not add up to the metadata's hash; in that case try again.
     */
    suspend fun download(uid: String, groupId: String): Downloaded? {
        for (attempt in 1..3) {
            val meta = fetchMeta(uid, groupId) ?: return null
            val docs = chunks(uid, groupId).get(Source.SERVER).await().documents
            val bytes = assemble(meta, docs)
            if (bytes != null && Chunker.matches(bytes, meta)) return Downloaded(meta, bytes)
            delay(400L * attempt)
        }
        return null
    }

    private fun assemble(meta: PayloadMeta, docs: List<DocumentSnapshot>): ByteArray? {
        val ours = docs.filter { it.getLong(REVISION) == meta.revision }.sortedBy { it.getLong(INDEX) ?: Long.MAX_VALUE }
        if (ours.size != meta.chunks) return null
        val parts = ArrayList<ByteArray>(ours.size)
        for ((index, doc) in ours.withIndex()) {
            if (doc.getLong(INDEX) != index.toLong()) return null
            parts += doc.getBlob(DATA)?.toBytes() ?: return null
        }
        return Chunker.join(parts)
    }

    /**
     * Uploads [data] as the group's next revision inside a transaction. Unless [force] is set, the
     * upload only goes ahead if the cloud copy is still [expectedRevision] (0: none), the revision
     * [data] was merged with. A push that raced with another device's push is rejected instead of
     * silently overwriting it; the caller merges again with the newer copy.
     */
    suspend fun upload(
        uid: String,
        groupId: String,
        data: ByteArray,
        local: SyncLocal,
        deviceName: String,
        appVersion: Long,
        schema: Int,
        nowMs: Long,
        force: Boolean,
        expectedRevision: Long,
    ): UploadResult {
        val stateRef = stateDoc(uid, groupId)
        val chunkRef = chunks(uid, groupId)
        val pieces = Chunker.split(data)
        val sha = Chunker.sha256Hex(data)
        return db.runTransaction(
            Transaction.Function<UploadResult> { tx ->
                val snapshot = tx.get(stateRef)
                val remote = if (snapshot.exists()) snapshot.data?.let { PayloadMeta.fromMap(it) } else null
                if (!force && (remote?.revision ?: 0L) != expectedRevision) {
                    return@Function UploadResult.Rejected(SyncDecider.decide(local, remote?.toRemoteMeta(), localIsPristine = false))
                }
                val revision = (remote?.revision ?: 0L) + 1
                val meta = PayloadMeta(
                    revision = revision,
                    updatedAtMs = nowMs,
                    deviceId = local.deviceId,
                    deviceName = deviceName,
                    schema = schema,
                    appVersion = appVersion,
                    size = data.size,
                    sha256 = sha,
                    chunks = pieces.size,
                )
                pieces.forEachIndexed { index, bytes ->
                    tx.set(
                        chunkRef.document(index.toString()),
                        mapOf(INDEX to index.toLong(), REVISION to revision, DATA to Blob.fromBytes(bytes)),
                    )
                }
                for (stale in pieces.size until (remote?.chunks ?: 0)) tx.delete(chunkRef.document(stale.toString()))
                tx.set(stateRef, meta.toMap())
                UploadResult.Done(meta)
            },
        ).await()
    }

    /** Calls [onMeta] whenever the group's cloud copy changes (server-confirmed snapshots only). */
    fun listen(
        uid: String,
        groupId: String,
        onMeta: (PayloadMeta?) -> Unit,
        onError: (Throwable) -> Unit,
    ): ListenerRegistration = stateDoc(uid, groupId).addSnapshotListener { snapshot, error ->
        when {
            error != null -> onError(error)

            snapshot != null && !snapshot.metadata.isFromCache && !snapshot.metadata.hasPendingWrites() ->
                onMeta(snapshot.data?.let { PayloadMeta.fromMap(it) })
        }
    }

    // ------------------------------------------------------------------ cleanup

    /** Removes a group's synced layout, wallpaper (metadata and chunks) and TV state. The group document itself is removed via [persist]. */
    suspend fun deleteGroupData(uid: String, groupId: String) {
        val chunkDocs = chunks(uid, groupId).get().await().documents
        for (part in chunkDocs.chunked(400)) {
            val batch = db.batch()
            part.forEach { batch.delete(it.reference) }
            batch.commit().await()
        }
        stateDoc(uid, groupId).delete().await()
        // The group's shared wallpaper lives next to its layout.
        WallpaperStore(db).deleteGroupData(uid, groupId)
        // So do the favorites and settings of Harbor for TV, when TVs used the group. Best effort: rules published
        // before Harbor for TV deny any access to it.
        runCatching { groups(uid).document(groupId).collection(TV).document(CURRENT).delete().await() }
    }

    /** Deletes everything this account has in the cloud: all groups' layouts and wallpapers, groups, and device records. */
    suspend fun deleteEverything(uid: String) {
        val account = loadAccount(uid)
        for (group in account.groups) deleteGroupData(uid, group.id)
        persist(uid, account, AccountState())
    }

    private companion object {
        const val USERS = "users"
        const val GROUPS = "groups"
        const val DEVICES = "devices"
        const val STATE = "state"
        const val TV = "tv"
        const val CURRENT = "current"
        const val CHUNKS = "chunks"
        const val INDEX = "i"
        const val REVISION = "revision"
        const val DATA = "data"
    }
}
