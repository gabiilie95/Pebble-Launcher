package com.ilieinc.harborlauncher.sync

import android.content.Context
import android.util.Log
import com.ilieinc.harborlauncher.sync.core.Chunker
import com.ilieinc.harborlauncher.sync.core.LayoutSnapshot
import java.io.File

/**
 * Files cloud sync keeps on this device for merging (never part of a backup, so a restore does not
 * touch them):
 *
 *  * the group's payload as of the last pull or push, so an upload can be merged with it without
 *    downloading it again;
 *  * this device's layout at that point (the merge base, see [com.ilieinc.harborlauncher.sync.core.LayoutMerge]).
 */
object SyncCache {
    private const val TAG = "SyncCache"

    private fun dir(context: Context) = File(context.filesDir, "harbor-sync").apply { mkdirs() }

    private fun cloudFile(context: Context) = File(dir(context), "cloud.zip")

    private fun cloudMetaFile(context: Context) = File(dir(context), "cloud.meta")

    private fun baseFile(context: Context) = File(dir(context), "base.txt")

    /**
     * The group's payload at [revision], if that is the one kept here. [sha256] must match too:
     * revisions start again at 1 after the cloud data is deleted, so a number alone can name an old copy.
     */
    fun readCloud(context: Context, groupId: String, revision: Long, sha256: String): ByteArray? = runCatching {
        val meta = cloudMetaFile(context).takeIf { it.exists() }?.readText()?.lines() ?: return null
        if (meta.getOrNull(0) != groupId || meta.getOrNull(1)?.toLongOrNull() != revision || meta.getOrNull(2) != sha256) return null
        cloudFile(context).takeIf { it.exists() }?.readBytes()?.takeIf { Chunker.sha256Hex(it) == sha256 }
    }.getOrNull()

    fun saveCloud(context: Context, groupId: String, revision: Long, bytes: ByteArray) {
        runCatching {
            cloudMetaFile(context).delete()
            cloudFile(context).writeBytes(bytes)
            cloudMetaFile(context).writeText("$groupId\n$revision\n${Chunker.sha256Hex(bytes)}\n")
        }.onFailure { Log.w(TAG, "could not keep the cloud copy", it) }
    }

    fun readBase(context: Context): LayoutSnapshot? = runCatching {
        baseFile(context).takeIf { it.exists() }?.readText()?.let { LayoutSnapshot.decode(it) }
    }.getOrNull()

    fun saveBase(context: Context, snapshot: LayoutSnapshot) {
        runCatching {
            val tmp = File(dir(context), "base.tmp")
            tmp.writeText(snapshot.encode())
            if (!tmp.renameTo(baseFile(context))) {
                baseFile(context).writeText(snapshot.encode())
                tmp.delete()
            }
        }.onFailure { Log.w(TAG, "could not keep the merge base", it) }
    }

    fun clear(context: Context) {
        cloudFile(context).delete()
        cloudMetaFile(context).delete()
        baseFile(context).delete()
    }
}
