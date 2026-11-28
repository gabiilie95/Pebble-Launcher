package com.ilieinc.harborlauncher.sync.core

/** Describes one uploaded backup. Stored as the metadata document next to its chunks. */
data class PayloadMeta(
    val revision: Long,
    val updatedAtMs: Long,
    val deviceId: String,
    val deviceName: String,
    /** Format of the payload itself; bump when the zip layout changes incompatibly. */
    val schema: Int,
    /** versionCode of the app that wrote it; older apps must not blindly restore newer data. */
    val appVersion: Long,
    val size: Int,
    val sha256: String,
    val chunks: Int,
) {
    fun toRemoteMeta() = RemoteMeta(revision, updatedAtMs, deviceId)

    fun toMap(): Map<String, Any> = mapOf(
        REVISION to revision,
        UPDATED_AT_MS to updatedAtMs,
        DEVICE_ID to deviceId,
        DEVICE_NAME to deviceName,
        SCHEMA to schema.toLong(),
        APP_VERSION to appVersion,
        SIZE to size.toLong(),
        SHA256 to sha256,
        CHUNKS to chunks.toLong(),
    )

    sealed interface Compat {
        data object Ok : Compat

        /** Written by a newer app or format than this device runs. */
        data object TooNew : Compat

        /** Missing or nonsensical fields. */
        data object Invalid : Compat
    }

    fun compatibility(localSchema: Int, localAppVersion: Long): Compat = when {
        chunks < 1 || size < 0 || sha256.length != 64 || deviceId.isEmpty() || revision < 1 -> Compat.Invalid
        schema > localSchema || appVersion > localAppVersion -> Compat.TooNew
        else -> Compat.Ok
    }

    companion object {
        const val REVISION = "revision"
        const val UPDATED_AT_MS = "updatedAtMs"
        const val DEVICE_ID = "deviceId"
        const val DEVICE_NAME = "deviceName"
        const val SCHEMA = "schema"
        const val APP_VERSION = "appVersion"
        const val SIZE = "size"
        const val SHA256 = "sha256"
        const val CHUNKS = "chunks"

        /** Parses a Firestore document map. Numbers may arrive as Long or Double; returns null if a field is missing. */
        fun fromMap(map: Map<String, Any?>): PayloadMeta? {
            fun num(key: String) = (map[key] as? Number)?.toLong()
            return PayloadMeta(
                revision = num(REVISION) ?: return null,
                updatedAtMs = num(UPDATED_AT_MS) ?: return null,
                deviceId = map[DEVICE_ID] as? String ?: return null,
                deviceName = map[DEVICE_NAME] as? String ?: "",
                schema = num(SCHEMA)?.toInt() ?: return null,
                appVersion = num(APP_VERSION) ?: return null,
                size = num(SIZE)?.toInt() ?: return null,
                sha256 = map[SHA256] as? String ?: return null,
                chunks = num(CHUNKS)?.toInt() ?: return null,
            )
        }
    }
}
