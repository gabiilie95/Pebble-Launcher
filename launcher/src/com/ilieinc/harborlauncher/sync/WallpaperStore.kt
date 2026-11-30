package com.ilieinc.harborlauncher.sync

import com.google.firebase.firestore.Blob
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.Transaction
import com.ilieinc.harborlauncher.sync.core.Chunker
import com.ilieinc.harborlauncher.sync.core.WallpaperContent
import com.ilieinc.harborlauncher.sync.core.WallpaperMeta
import com.ilieinc.harborlauncher.sync.core.WallpaperRules

/**
 * Firestore I/O for the group wallpaper (layout described in sync-core `WallpaperSync.kt`):
 *
 *   users/{uid}/groups/{groupId}/wallpaper/current                  WallpaperMeta
 *   users/{uid}/groups/{groupId}/wallpaper/current/chunks/{sha}-{n}  i, sha256, data
 *
 * Firestore rather than Cloud Storage, like the layout: Storage needs the paid Blaze plan.
 */
class WallpaperStore(private val db: FirebaseFirestore = FirebaseFirestore.getInstance()) {
    private fun current(uid: String, groupId: String) = db.collection("users").document(uid).collection("groups").document(groupId).collection(WALLPAPER).document(CURRENT)

    private fun chunks(uid: String, groupId: String) = current(uid, groupId).collection(CHUNKS)

    suspend fun fetchMeta(uid: String, groupId: String): WallpaperMeta? = WallpaperMeta.fromMap(current(uid, groupId).get(Source.SERVER).await().data)

    /** Reads one image, or null if its chunks are missing or do not add up to its hash. */
    suspend fun download(uid: String, groupId: String, image: WallpaperContent.Image): ByteArray? {
        val parts = ArrayList<ByteArray>(image.chunks)
        for (i in 0 until image.chunks) {
            val doc = chunks(uid, groupId).document(WallpaperRules.chunkId(image.sha256, i)).get(Source.SERVER).await()
            parts += doc.getBlob(DATA)?.toBytes() ?: return null
        }
        val bytes = Chunker.join(parts)
        return bytes.takeIf { it.size == image.size && Chunker.sha256Hex(it) == image.sha256 }
    }

    /**
     * Writes the images of [meta] that the cloud does not have yet, one chunk per write (an image
     * can be larger than a single request may carry), then the metadata in a transaction. The
     * transaction gives up if another device published a revision newer than [baseRevision]
     * in the meantime, unless [force] is set; returns the stored metadata, or null when it gave up.
     */
    suspend fun upload(
        uid: String,
        groupId: String,
        meta: WallpaperMeta,
        images: Map<String, ByteArray>,
        baseRevision: Long,
        force: Boolean,
    ): WallpaperMeta? {
        val remoteBefore = runCatching { fetchMeta(uid, groupId) }.getOrNull()
        val alreadyThere = remoteBefore?.images?.map { it.sha256 }?.toSet().orEmpty()
        for (image in meta.images) {
            if (image.sha256 in alreadyThere) continue
            val bytes = images[image.sha256] ?: error("missing bytes for ${image.sha256}")
            Chunker.split(bytes, WallpaperRules.CHUNK_SIZE).forEachIndexed { i, part ->
                chunks(uid, groupId).document(WallpaperRules.chunkId(image.sha256, i)).set(
                    mapOf(INDEX to i.toLong(), SHA256 to image.sha256, DATA to Blob.fromBytes(part)),
                ).await()
            }
        }
        val ref = current(uid, groupId)
        val stored = db.runTransaction(
            Transaction.Function<WallpaperMeta?> { tx ->
                val remote = WallpaperMeta.fromMap(tx.get(ref).data)
                val remoteRevision = remote?.revision ?: 0L
                if (!force && remoteRevision > baseRevision && remote?.deviceId != meta.deviceId) return@Function null
                val next = meta.copy(revision = remoteRevision + 1)
                tx.set(ref, next.toMap())
                next
            },
        ).await() ?: return null
        runCatching { deleteStaleChunks(uid, groupId, stored) }
        return stored
    }

    private suspend fun deleteStaleChunks(uid: String, groupId: String, meta: WallpaperMeta) {
        val existing = chunks(uid, groupId).get(Source.SERVER).await().documents.map { it.id }
        val stale = WallpaperRules.staleChunkIds(existing, meta)
        for (part in stale.chunked(400)) {
            val batch = db.batch()
            part.forEach { batch.delete(chunks(uid, groupId).document(it)) }
            batch.commit().await()
        }
    }

    /** Calls [onMeta] whenever the group's wallpaper changes (server-confirmed snapshots only). */
    fun listen(uid: String, groupId: String, onMeta: (WallpaperMeta?) -> Unit, onError: (Throwable) -> Unit): ListenerRegistration = current(uid, groupId).addSnapshotListener { snapshot, error ->
        when {
            error != null -> onError(error)

            snapshot != null && !snapshot.metadata.isFromCache && !snapshot.metadata.hasPendingWrites() ->
                onMeta(WallpaperMeta.fromMap(snapshot.data))
        }
    }

    /** Removes the group's wallpaper (metadata and every chunk). */
    suspend fun deleteGroupData(uid: String, groupId: String) {
        val docs = chunks(uid, groupId).get().await().documents
        for (part in docs.chunked(400)) {
            val batch = db.batch()
            part.forEach { batch.delete(it.reference) }
            batch.commit().await()
        }
        current(uid, groupId).delete().await()
    }

    private companion object {
        const val WALLPAPER = "wallpaper"
        const val CURRENT = "current"
        const val CHUNKS = "chunks"
        const val INDEX = "i"
        const val SHA256 = "sha256"
        const val DATA = "data"
    }
}
