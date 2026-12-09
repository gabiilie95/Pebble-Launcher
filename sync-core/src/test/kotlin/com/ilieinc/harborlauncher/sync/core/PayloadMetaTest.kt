package com.ilieinc.harborlauncher.sync.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PayloadMetaTest {
    companion object {
        fun meta(
            revision: Long = 4,
            schema: Int = 1,
            appVersion: Long = 1_600_020_100,
            size: Int = 123,
            sha256: String = "a".repeat(64),
            chunks: Int = 1,
            deviceId: String = "dev-1",
        ) = PayloadMeta(revision, 1_700_000_000_000, deviceId, "Pixel 8", schema, appVersion, size, sha256, chunks)
    }

    @Test
    fun `map round trip`() {
        val m = meta()
        assertEquals(m, PayloadMeta.fromMap(m.toMap()))
    }

    @Test
    fun `numbers decoded from Firestore as Long or Double are accepted`() {
        val raw: Map<String, Any?> = meta().toMap().toMutableMap().apply {
            put(PayloadMeta.REVISION, 4.0)
            put(PayloadMeta.CHUNKS, 1)
        }
        assertEquals(meta(), PayloadMeta.fromMap(raw))
    }

    @Test
    fun `missing or mistyped required fields give null`() {
        for (key in listOf(
            PayloadMeta.REVISION, PayloadMeta.UPDATED_AT_MS, PayloadMeta.DEVICE_ID, PayloadMeta.SCHEMA,
            PayloadMeta.APP_VERSION, PayloadMeta.SIZE, PayloadMeta.SHA256, PayloadMeta.CHUNKS,
        )) {
            assertNull(PayloadMeta.fromMap(meta().toMap() - key), "without $key")
        }
        assertNull(PayloadMeta.fromMap(meta().toMap() + (PayloadMeta.SHA256 to 5)))
    }

    @Test
    fun `device name is optional`() {
        val raw = meta().toMap() - PayloadMeta.DEVICE_NAME
        assertEquals("", PayloadMeta.fromMap(raw)!!.deviceName)
    }

    @Test
    fun `remote meta view`() {
        assertEquals(RemoteMeta(4, 1_700_000_000_000, "dev-1"), meta().toRemoteMeta())
    }

    @Test
    fun `compatibility gates on schema and app version`() {
        val local = 1_600_020_100L
        assertEquals(PayloadMeta.Compat.Ok, meta().compatibility(localSchema = 1, localAppVersion = local))
        assertEquals(PayloadMeta.Compat.Ok, meta(appVersion = local - 1).compatibility(1, local))
        assertEquals(PayloadMeta.Compat.TooNew, meta(schema = 2).compatibility(1, local))
        assertEquals(PayloadMeta.Compat.TooNew, meta(appVersion = local + 1).compatibility(1, local))
    }

    @Test
    fun `nonsensical metadata is invalid rather than applied`() {
        val ok = 1_600_020_100L
        assertEquals(PayloadMeta.Compat.Invalid, meta(chunks = 0).compatibility(1, ok))
        assertEquals(PayloadMeta.Compat.Invalid, meta(size = -1).compatibility(1, ok))
        assertEquals(PayloadMeta.Compat.Invalid, meta(sha256 = "short").compatibility(1, ok))
        assertEquals(PayloadMeta.Compat.Invalid, meta(deviceId = "").compatibility(1, ok))
        assertEquals(PayloadMeta.Compat.Invalid, meta(revision = 0).compatibility(1, ok))
    }
}
