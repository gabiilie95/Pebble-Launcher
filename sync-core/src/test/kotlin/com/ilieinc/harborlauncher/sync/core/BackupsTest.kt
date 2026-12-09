package com.ilieinc.harborlauncher.sync.core

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BackupsTest {
    private fun backup(
        id: String = "b1",
        createdAtMs: Long = 1_700_000_000_000,
        kind: BackupKind = BackupKind.MANUAL,
        size: Int = 123,
        sha256: String = "a".repeat(64),
        chunks: Int = 1,
        schema: Int = 1,
        appVersion: Long = 100,
        groupId: String? = "g1",
    ) = BackupMeta(
        id = id,
        name = "Before trip",
        kind = kind,
        createdAtMs = createdAtMs,
        deviceId = "dev-1",
        deviceName = "Pixel 8",
        groupId = groupId,
        groupName = "Phone",
        schema = schema,
        appVersion = appVersion,
        size = size,
        sha256 = sha256,
        chunks = chunks,
    )

    // ------------------------------------------------------------------ metadata

    @Test
    fun `map round trip`() {
        for (b in listOf(backup(), backup(groupId = null, kind = BackupKind.BEFORE_PULL))) {
            assertEquals(b, BackupMeta.fromMap(b.id, b.toMap()))
        }
    }

    @Test
    fun `numbers decoded from Firestore as Double are accepted`() {
        val raw = backup().toMap().toMutableMap().apply {
            put(BackupMeta.CREATED_AT_MS, 1_700_000_000_000.0)
            put(BackupMeta.CHUNKS, 1.0)
        }
        assertEquals(backup(), BackupMeta.fromMap("b1", raw))
    }

    @Test
    fun `missing required fields give null, optional ones get defaults`() {
        for (key in listOf(
            BackupMeta.CREATED_AT_MS, BackupMeta.DEVICE_ID, BackupMeta.SCHEMA, BackupMeta.APP_VERSION,
            BackupMeta.SIZE, BackupMeta.SHA256, BackupMeta.CHUNKS,
        )) {
            assertNull(BackupMeta.fromMap("b1", backup().toMap() - key), "without $key")
        }
        assertNull(BackupMeta.fromMap("", backup().toMap()))
        val minimal = BackupMeta.fromMap(
            "b1",
            backup().toMap() - BackupMeta.NAME - BackupMeta.KIND - BackupMeta.DEVICE_NAME -
                BackupMeta.GROUP_ID - BackupMeta.GROUP_NAME,
        )!!
        assertEquals("", minimal.name)
        assertEquals(BackupKind.MANUAL, minimal.kind)
        assertNull(minimal.groupId)
    }

    @Test
    fun `unknown kind written by a newer app reads as manual`() {
        val raw = backup().toMap() + (BackupMeta.KIND to "something_new")
        assertEquals(BackupKind.MANUAL, BackupMeta.fromMap("b1", raw)!!.kind)
        for (kind in BackupKind.entries) assertEquals(kind, BackupKind.fromKey(kind.key))
    }

    @Test
    fun `compatibility gates damaged and newer backups`() {
        assertEquals(PayloadMeta.Compat.Ok, backup().compatibility(localSchema = 1, localAppVersion = 100))
        assertEquals(PayloadMeta.Compat.Ok, backup(appVersion = 50).compatibility(1, 100))
        assertEquals(PayloadMeta.Compat.TooNew, backup(schema = 2).compatibility(1, 100))
        assertEquals(PayloadMeta.Compat.TooNew, backup(appVersion = 101).compatibility(1, 100))
        assertEquals(PayloadMeta.Compat.Invalid, backup(chunks = 0).compatibility(1, 100))
        assertEquals(PayloadMeta.Compat.Invalid, backup(chunks = BackupRules.MAX_CHUNKS + 1).compatibility(1, 100))
        assertEquals(PayloadMeta.Compat.Invalid, backup(sha256 = "abc").compatibility(1, 100))
        assertEquals(PayloadMeta.Compat.Invalid, backup(size = -1).compatibility(1, 100))
    }

    // ------------------------------------------------------------------ naming and size

    @Test
    fun `names are optional and follow the group naming rules`() {
        assertEquals("", BackupRules.normalizeName(""))
        assertEquals("", BackupRules.normalizeName("   "))
        assertEquals("Before trip", BackupRules.normalizeName("  Before   trip "))
        assertNull(BackupRules.normalizeName("x".repeat(BackupRules.MAX_NAME_LENGTH + 1)))
        assertEquals("x".repeat(BackupRules.MAX_NAME_LENGTH), BackupRules.normalizeName("x".repeat(BackupRules.MAX_NAME_LENGTH)))
    }

    @Test
    fun `size limit matches the chunk limit`() {
        assertTrue(BackupRules.fits(0))
        assertTrue(BackupRules.fits(Chunker.DEFAULT_MAX_CHUNK * BackupRules.MAX_CHUNKS))
        assertFalse(BackupRules.fits(Chunker.DEFAULT_MAX_CHUNK * BackupRules.MAX_CHUNKS + 1))
        assertEquals(BackupRules.MAX_CHUNKS, Chunker.split(ByteArray(Chunker.DEFAULT_MAX_CHUNK * BackupRules.MAX_CHUNKS)).size)
    }

    // ------------------------------------------------------------------ keeping the last N

    @Test
    fun `nothing is pruned at or under the limit`() {
        val ten = (1..10).map { backup(id = "b$it", createdAtMs = it.toLong()) }
        assertEquals(emptyList(), BackupRules.toPrune(ten))
        assertEquals(emptyList(), BackupRules.toPrune(emptyList()))
    }

    @Test
    fun `oldest backups go first when over the limit`() {
        val twelve = (1..12).map { backup(id = "b$it", createdAtMs = it.toLong()) }.shuffled(Random(7))
        assertEquals(listOf("b1", "b2"), BackupRules.toPrune(twelve).map { it.id })
    }

    @Test
    fun `automatic backups are pruned before manual ones`() {
        val manual = (1..9).map { backup(id = "m$it", createdAtMs = it.toLong()) }
        val auto = listOf(
            backup(id = "a1", createdAtMs = 50, kind = BackupKind.BEFORE_PULL),
            backup(id = "a2", createdAtMs = 60, kind = BackupKind.BEFORE_RESTORE),
        )
        assertEquals(listOf("a1"), BackupRules.toPrune(manual + auto).map { it.id })
        val more = manual + auto + backup(id = "m10", createdAtMs = 70)
        assertEquals(listOf("a1", "a2"), BackupRules.toPrune(more).map { it.id })
    }

    @Test
    fun `the backup just made is never pruned`() {
        val manual = (1..10).map { backup(id = "m$it", createdAtMs = it.toLong()) }
        val fresh = backup(id = "new", createdAtMs = 100, kind = BackupKind.BEFORE_PULL)
        assertEquals(listOf("m1"), BackupRules.toPrune(manual + fresh, keepIds = setOf("new")).map { it.id })
    }

    @Test
    fun `protected backups are skipped even if that keeps more than the limit`() {
        val auto = (1..11).map { backup(id = "a$it", createdAtMs = it.toLong(), kind = BackupKind.BEFORE_RESTORE) }
        assertEquals(listOf("a2"), BackupRules.toPrune(auto, keepIds = setOf("a1", "a11")).map { it.id })
        assertEquals(emptyList(), BackupRules.toPrune(auto.take(11), keepIds = auto.map { it.id }.toSet()))
    }

    @Test
    fun `pruning always leaves exactly the limit`() {
        val random = Random(42)
        repeat(500) {
            val n = random.nextInt(0, 30)
            val list = (0 until n).map {
                backup(
                    id = "b$it",
                    createdAtMs = random.nextLong(0, 1_000),
                    kind = BackupKind.entries[random.nextInt(BackupKind.entries.size)],
                )
            }
            val keep = list.shuffled(random).take(random.nextInt(0, 3)).map { it.id }.toSet()
            val pruned = BackupRules.toPrune(list, keepIds = keep)
            assertEquals(minOf(maxOf(0, n - BackupRules.MAX_BACKUPS), n - keep.size), pruned.size)
            assertEquals(pruned.size, pruned.map { it.id }.toSet().size)
            assertTrue(pruned.none { it.id in keep })
        }
    }

    @Test
    fun `display order is newest first`() {
        val list = listOf(backup(id = "b", createdAtMs = 2), backup(id = "c", createdAtMs = 3), backup(id = "a", createdAtMs = 1))
        assertEquals(listOf("c", "b", "a"), BackupRules.sortedForDisplay(list).map { it.id })
    }

    // ------------------------------------------------------------------ reading the bytes back

    private fun stored(data: ByteArray, maxChunk: Int): Pair<BackupMeta, List<StoredChunk>> {
        val parts = Chunker.split(data, maxChunk)
        val meta = backup(size = data.size, sha256 = Chunker.sha256Hex(data), chunks = parts.size)
        return meta to parts.mapIndexed { i, bytes -> StoredChunk(i.toLong(), bytes) }
    }

    @Test
    fun `assemble round trips in any order`() {
        val data = Random(1).nextBytes(10_000)
        val (meta, chunks) = stored(data, maxChunk = 3_000)
        assertContentEquals(data, BackupRules.assemble(meta, chunks.shuffled(Random(3))))
        val (emptyMeta, emptyChunks) = stored(ByteArray(0), maxChunk = 3_000)
        assertContentEquals(ByteArray(0), BackupRules.assemble(emptyMeta, emptyChunks))
    }

    @Test
    fun `assemble rejects missing, extra, renumbered or corrupted chunks`() {
        val data = Random(2).nextBytes(10_000)
        val (meta, chunks) = stored(data, maxChunk = 3_000)
        assertNull(BackupRules.assemble(meta, chunks.dropLast(1)), "missing")
        assertNull(BackupRules.assemble(meta, chunks + StoredChunk(4, ByteArray(1))), "extra")
        assertNull(BackupRules.assemble(meta, chunks.mapIndexed { i, c -> if (i == 1) c.copy(index = 5) else c }), "gap")
        assertNull(BackupRules.assemble(meta, chunks.mapIndexed { i, c -> if (i == 1) c.copy(index = null) else c }), "no index")
        assertNull(BackupRules.assemble(meta, chunks.mapIndexed { i, c -> if (i == 1) c.copy(data = null) else c }), "no data")
        val flipped = chunks.mapIndexed { i, c ->
            if (i == 0) c.copy(data = c.data!!.copyOf().also { it[0] = (it[0] + 1).toByte() }) else c
        }
        assertNull(BackupRules.assemble(meta, flipped), "corrupted")
    }

    // ------------------------------------------------------------------ automatic backups

    @Test
    fun `automatic backup only before a pull that discards local edits`() {
        assertTrue(BackupRules.shouldBackUpBeforePull(SyncAction.Pull(conflict = true), autoBackupEnabled = true))
        assertFalse(BackupRules.shouldBackUpBeforePull(SyncAction.Pull(conflict = false), autoBackupEnabled = true))
        assertFalse(BackupRules.shouldBackUpBeforePull(SyncAction.Pull(conflict = true), autoBackupEnabled = false))
    }
}
