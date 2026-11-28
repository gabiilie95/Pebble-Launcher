package com.ilieinc.harborlauncher.sync.core

/** Why a cloud backup (restore point) was made. Stored as a string so new kinds can be added later. */
enum class BackupKind(val key: String) {
    /** The user tapped "Back up now". */
    MANUAL("manual"),

    /** Made automatically just before a pull replaced this device's unsynced edits. */
    BEFORE_PULL("before_pull"),

    /** Made automatically just before another backup was restored over this device's layout. */
    BEFORE_RESTORE("before_restore"),
    ;

    val isAutomatic: Boolean get() = this != MANUAL

    companion object {
        /** Unknown kinds (written by a newer app) are shown as manual backups rather than dropped. */
        fun fromKey(key: String?): BackupKind = entries.firstOrNull { it.key == key } ?: MANUAL
    }
}

/**
 * Metadata of one cloud backup, stored at users/{uid}/backups/{id} with its bytes in numbered chunk
 * documents underneath. Unlike the group's live copy, a backup is written once and never changed.
 */
data class BackupMeta(
    val id: String,
    /** The user's name for it; empty when none was given (the UI then shows a default). */
    val name: String,
    val kind: BackupKind,
    val createdAtMs: Long,
    val deviceId: String,
    val deviceName: String,
    /** The group the device was in when the backup was made, if any. Informational only. */
    val groupId: String?,
    val groupName: String,
    val schema: Int,
    val appVersion: Long,
    val size: Int,
    val sha256: String,
    val chunks: Int,
) {
    fun toMap(): Map<String, Any?> = mapOf(
        NAME to name,
        KIND to kind.key,
        CREATED_AT_MS to createdAtMs,
        DEVICE_ID to deviceId,
        DEVICE_NAME to deviceName,
        GROUP_ID to groupId,
        GROUP_NAME to groupName,
        SCHEMA to schema.toLong(),
        APP_VERSION to appVersion,
        SIZE to size.toLong(),
        SHA256 to sha256,
        CHUNKS to chunks.toLong(),
    )

    /** Same rules as the live copy: refuse damaged metadata and data written by a newer app or format. */
    fun compatibility(localSchema: Int, localAppVersion: Long): PayloadMeta.Compat = when {
        chunks < 1 || chunks > BackupRules.MAX_CHUNKS || size < 0 || sha256.length != 64 || deviceId.isEmpty() ->
            PayloadMeta.Compat.Invalid
        schema > localSchema || appVersion > localAppVersion -> PayloadMeta.Compat.TooNew
        else -> PayloadMeta.Compat.Ok
    }

    companion object {
        const val NAME = "name"
        const val KIND = "kind"
        const val CREATED_AT_MS = "createdAtMs"
        const val DEVICE_ID = "deviceId"
        const val DEVICE_NAME = "deviceName"
        const val GROUP_ID = "groupId"
        const val GROUP_NAME = "groupName"
        const val SCHEMA = "schema"
        const val APP_VERSION = "appVersion"
        const val SIZE = "size"
        const val SHA256 = "sha256"
        const val CHUNKS = "chunks"

        /** Parses a Firestore document. Numbers may arrive as Long or Double; returns null if a required field is missing. */
        fun fromMap(id: String, map: Map<String, Any?>): BackupMeta? {
            fun num(key: String) = (map[key] as? Number)?.toLong()
            return BackupMeta(
                id = id.takeIf { it.isNotEmpty() } ?: return null,
                name = map[NAME] as? String ?: "",
                kind = BackupKind.fromKey(map[KIND] as? String),
                createdAtMs = num(CREATED_AT_MS) ?: return null,
                deviceId = map[DEVICE_ID] as? String ?: return null,
                deviceName = map[DEVICE_NAME] as? String ?: "",
                groupId = (map[GROUP_ID] as? String)?.takeIf { it.isNotEmpty() },
                groupName = map[GROUP_NAME] as? String ?: "",
                schema = num(SCHEMA)?.toInt() ?: return null,
                appVersion = num(APP_VERSION) ?: return null,
                size = num(SIZE)?.toInt() ?: return null,
                sha256 = map[SHA256] as? String ?: return null,
                chunks = num(CHUNKS)?.toInt() ?: return null,
            )
        }
    }
}

/** One stored chunk as read back: its index field and its bytes (either may be missing in damaged data). */
data class StoredChunk(val index: Long?, val data: ByteArray?)

/** Rules for cloud backups: naming, how many are kept, and checking downloaded bytes. */
object BackupRules {
    /** How many backups an account keeps. Older ones are deleted after a new one is made. */
    const val MAX_BACKUPS = 10

    /** Matches firestore.rules: at most 8 chunks of ~700 KB, about 5.6 MB per backup. */
    const val MAX_CHUNKS = 8

    const val MAX_NAME_LENGTH = GroupRules.MAX_NAME_LENGTH

    /** An optional name: blank means "no name" (empty string); otherwise the group naming rules apply. Null when too long. */
    fun normalizeName(raw: String): String? {
        if (raw.isBlank()) return ""
        return GroupRules.normalizeName(raw)
    }

    /** Whether the payload is small enough to store as one backup. */
    fun fits(size: Int, maxChunk: Int = Chunker.DEFAULT_MAX_CHUNK): Boolean =
        size <= maxChunk.toLong() * MAX_CHUNKS

    /**
     * The backups to delete so that at most [max] remain. Automatic backups go first, oldest first,
     * then the oldest manual ones. Backups in [keepIds] (the one just made, the one being restored) are
     * never chosen, even if that leaves more than [max].
     */
    fun toPrune(backups: List<BackupMeta>, keepIds: Set<String> = emptySet(), max: Int = MAX_BACKUPS): List<BackupMeta> {
        val excess = backups.size - max
        if (excess <= 0) return emptyList()
        val oldestFirst = compareBy<BackupMeta>({ it.createdAtMs }, { it.id })
        val candidates = backups.filter { it.id !in keepIds }
        val ordered = candidates.filter { it.kind.isAutomatic }.sortedWith(oldestFirst) +
            candidates.filter { !it.kind.isAutomatic }.sortedWith(oldestFirst)
        return ordered.take(excess)
    }

    /** Newest first, the order the settings screen lists them in. */
    fun sortedForDisplay(backups: List<BackupMeta>): List<BackupMeta> =
        backups.sortedWith(compareByDescending<BackupMeta> { it.createdAtMs }.thenBy { it.id })

    /**
     * Rebuilds a backup's bytes from its chunk documents. Returns null unless there are exactly
     * [BackupMeta.chunks] chunks numbered 0 to n-1 and the result matches the size and hash.
     */
    fun assemble(meta: BackupMeta, chunks: List<StoredChunk>): ByteArray? {
        if (chunks.size != meta.chunks) return null
        val ordered = chunks.sortedBy { it.index ?: Long.MAX_VALUE }
        val parts = ArrayList<ByteArray>(ordered.size)
        for ((i, chunk) in ordered.withIndex()) {
            if (chunk.index != i.toLong()) return null
            parts += chunk.data ?: return null
        }
        val bytes = Chunker.join(parts)
        return bytes.takeIf { it.size == meta.size && Chunker.sha256Hex(it) == meta.sha256 }
    }

    /** A pull that throws away unsynced local edits is the case worth an automatic backup. */
    fun shouldBackUpBeforePull(action: SyncAction.Pull, autoBackupEnabled: Boolean): Boolean =
        autoBackupEnabled && action.conflict
}
