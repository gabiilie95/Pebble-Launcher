package com.ilieinc.harborlauncher.sync

import com.google.firebase.firestore.Blob
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import com.ilieinc.harborlauncher.sync.core.BackupKind
import com.ilieinc.harborlauncher.sync.core.BackupMeta
import com.ilieinc.harborlauncher.sync.core.BackupRules
import com.ilieinc.harborlauncher.sync.core.Chunker
import com.ilieinc.harborlauncher.sync.core.StoredChunk
import java.util.UUID

/** The payload is larger than one backup may be (see [BackupRules.MAX_CHUNKS]). */
class BackupTooLargeException(val size: Int) : Exception("backup of $size bytes is too large")

/**
 * Cloud backups (restore points), kept apart from the groups' live copies:
 *
 *   users/{uid}/backups/{backupId}             BackupMeta: name, kind, createdAtMs, deviceName, groupName, sha256, chunks, ...
 *   users/{uid}/backups/{backupId}/chunks/{n}  i, data (Blob)
 *
 * A backup is written once, in a single batch (metadata and all chunks), and never updated, so a
 * listed backup always has all of its chunks.
 */
class BackupStore(private val db: FirebaseFirestore = FirebaseFirestore.getInstance()) {
    private fun backups(uid: String) = db.collection(USERS).document(uid).collection(BACKUPS)

    private fun chunks(uid: String, backupId: String) = backups(uid).document(backupId).collection(CHUNKS)

    /** Metadata only; chunks are a subcollection and are not downloaded. Newest first. */
    suspend fun list(uid: String): List<BackupMeta> {
        val docs = backups(uid).get(Source.SERVER).await().documents
        return BackupRules.sortedForDisplay(docs.mapNotNull { doc -> doc.data?.let { BackupMeta.fromMap(doc.id, it) } })
    }

    suspend fun create(
        uid: String,
        data: ByteArray,
        name: String,
        kind: BackupKind,
        deviceId: String,
        deviceName: String,
        groupId: String?,
        groupName: String,
        schema: Int,
        appVersion: Long,
        nowMs: Long,
    ): BackupMeta {
        if (!BackupRules.fits(data.size)) throw BackupTooLargeException(data.size)
        val pieces = Chunker.split(data)
        val meta = BackupMeta(
            id = UUID.randomUUID().toString(),
            name = name,
            kind = kind,
            createdAtMs = nowMs,
            deviceId = deviceId,
            deviceName = deviceName,
            groupId = groupId,
            groupName = groupName,
            schema = schema,
            appVersion = appVersion,
            size = data.size,
            sha256 = Chunker.sha256Hex(data),
            chunks = pieces.size,
        )
        val batch = db.batch()
        val chunkRef = chunks(uid, meta.id)
        pieces.forEachIndexed { index, bytes ->
            batch.set(chunkRef.document(index.toString()), mapOf(INDEX to index.toLong(), DATA to Blob.fromBytes(bytes)))
        }
        batch.set(backups(uid).document(meta.id), meta.toMap())
        batch.commit().await()
        return meta
    }

    /** The backup's bytes, verified against its size and hash; null if it is gone or damaged. */
    suspend fun download(uid: String, meta: BackupMeta): ByteArray? {
        val docs = chunks(uid, meta.id).get(Source.SERVER).await().documents
        val stored = docs.map { StoredChunk(it.getLong(INDEX), it.getBlob(DATA)?.toBytes()) }
        return BackupRules.assemble(meta, stored)
    }

    /** Deletes the chunks first and the metadata last, so an interrupted delete still shows up and can be retried. */
    suspend fun delete(uid: String, backupId: String) {
        val chunkDocs = chunks(uid, backupId).get().await().documents
        val batch = db.batch()
        chunkDocs.forEach { batch.delete(it.reference) }
        batch.delete(backups(uid).document(backupId))
        batch.commit().await()
    }

    /** Keeps the newest [BackupRules.MAX_BACKUPS] (never deleting [keepIds]); returns what is left. */
    suspend fun prune(uid: String, keepIds: Set<String>): List<BackupMeta> {
        val all = list(uid)
        val doomed = BackupRules.toPrune(all, keepIds)
        for (backup in doomed) delete(uid, backup.id)
        val gone = doomed.map { it.id }.toSet()
        return all.filter { it.id !in gone }
    }

    suspend fun deleteAll(uid: String) {
        for (backup in backups(uid).get().await().documents) delete(uid, backup.id)
    }

    private companion object {
        const val USERS = "users"
        const val BACKUPS = "backups"
        const val CHUNKS = "chunks"
        const val INDEX = "i"
        const val DATA = "data"
    }
}
