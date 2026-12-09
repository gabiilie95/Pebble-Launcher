package com.ilieinc.harborlauncher.sync.core

import java.security.MessageDigest

/**
 * Cloud Firestore documents are capped at 1 MiB, so a backup is stored as a small metadata
 * document plus numbered chunk documents. These helpers split, rejoin and verify the bytes.
 */
object Chunker {
    /** Leaves generous headroom under the 1 MiB document limit for field names and overhead. */
    const val DEFAULT_MAX_CHUNK = 700_000

    /** Always returns at least one chunk, so an empty payload still round-trips. */
    fun split(data: ByteArray, maxChunk: Int = DEFAULT_MAX_CHUNK): List<ByteArray> {
        require(maxChunk > 0) { "maxChunk must be positive" }
        if (data.isEmpty()) return listOf(ByteArray(0))
        val chunks = ArrayList<ByteArray>((data.size + maxChunk - 1) / maxChunk)
        var offset = 0
        while (offset < data.size) {
            val end = minOf(offset + maxChunk, data.size)
            chunks += data.copyOfRange(offset, end)
            offset = end
        }
        return chunks
    }

    fun join(chunks: List<ByteArray>): ByteArray {
        val out = ByteArray(chunks.sumOf { it.size })
        var offset = 0
        for (chunk in chunks) {
            chunk.copyInto(out, offset)
            offset += chunk.size
        }
        return out
    }

    fun sha256Hex(data: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }

    /** True when [data] is exactly what [meta] describes. A mismatch means chunks from two revisions got mixed. */
    fun matches(data: ByteArray, meta: PayloadMeta): Boolean =
        data.size == meta.size && sha256Hex(data) == meta.sha256
}

/**
 * Stable hash of several named byte blobs, used to tell whether local launcher data changed since
 * the last sync without caring about volatile details like timestamps (callers leave those out).
 */
object Fingerprint {
    fun of(parts: List<Pair<String, ByteArray>>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        for ((name, bytes) in parts.sortedBy { it.first }) {
            // Length-prefix every field so ("ab","c") and ("a","bc") hash differently.
            val nameBytes = name.toByteArray(Charsets.UTF_8)
            digest.update(lengthPrefix(nameBytes.size))
            digest.update(nameBytes)
            digest.update(lengthPrefix(bytes.size))
            digest.update(bytes)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun lengthPrefix(n: Int): ByteArray =
        byteArrayOf((n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte())
}
