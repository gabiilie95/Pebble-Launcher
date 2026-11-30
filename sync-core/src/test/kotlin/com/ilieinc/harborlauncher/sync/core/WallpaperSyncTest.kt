package com.ilieinc.harborlauncher.sync.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WallpaperSyncTest {
    private val shaA = "a".repeat(64)
    private val shaB = "b".repeat(64)
    private fun image(sha: String = shaA, size: Int = 1_000_000) =
        WallpaperContent.Image(sha, size, WallpaperRules.chunkCount(size), 1344, 2992)

    private fun meta(
        revision: Long = 3,
        deviceId: String = "other",
        updatedAtMs: Long = 1_000,
        home: WallpaperContent = image(),
        lock: WallpaperContent = WallpaperContent.SameAsHome,
    ) = WallpaperMeta(revision, updatedAtMs, deviceId, "Pixel", home, lock)

    private val ids = WallpaperIds(home = 10, lock = -1)

    // ------------------------------------------------------------------ decisions

    @Test
    fun `first device in a group shares its wallpaper when it can read it`() {
        val local = WallpaperLocal("me")
        assertEquals(WallpaperAction.Push, WallpaperDecider.decide(local, ids, remote = null, canRead = true))
        assertEquals(WallpaperAction.None, WallpaperDecider.decide(local, ids, remote = null, canRead = false))
    }

    @Test
    fun `a device joining a group takes the group's wallpaper`() {
        val remote = meta()
        val action = WallpaperDecider.decide(WallpaperLocal("me"), ids, remote, canRead = true)
        assertEquals(WallpaperAction.Pull(remote), action)
    }

    @Test
    fun `newer wallpaper from another device is pulled when nothing changed here`() {
        val local = WallpaperLocal("me", baseRevision = 2, syncedIds = ids)
        assertEquals(WallpaperAction.Pull(meta(revision = 3)), WallpaperDecider.decide(local, ids, meta(revision = 3), true))
    }

    @Test
    fun `up to date and unchanged does nothing`() {
        val local = WallpaperLocal("me", baseRevision = 3, syncedIds = ids)
        assertEquals(WallpaperAction.None, WallpaperDecider.decide(local, ids, meta(revision = 3), true))
    }

    @Test
    fun `a local change is pushed, or flagged when the wallpaper cannot be read`() {
        val local = WallpaperLocal("me", baseRevision = 3, syncedIds = ids, changedAtMs = 5_000)
        val changed = WallpaperIds(home = 11, lock = -1)
        assertEquals(WallpaperAction.Push, WallpaperDecider.decide(local, changed, meta(revision = 3), true))
        assertEquals(WallpaperAction.ChangedButUnreadable, WallpaperDecider.decide(local, changed, meta(revision = 3), false))
    }

    @Test
    fun `when both sides changed the most recent change wins`() {
        val changed = WallpaperIds(home = 11, lock = -1)
        val remote = meta(revision = 4, updatedAtMs = 2_000)
        val localNewer = WallpaperLocal("me", baseRevision = 3, syncedIds = ids, changedAtMs = 3_000)
        val localOlder = localNewer.copy(changedAtMs = 1_000)
        assertEquals(WallpaperAction.Push, WallpaperDecider.decide(localNewer, changed, remote, true))
        assertEquals(WallpaperAction.Pull(remote), WallpaperDecider.decide(localOlder, changed, remote, true))
        // A newer local change that cannot be uploaded still gives way to the group.
        assertEquals(WallpaperAction.Pull(remote), WallpaperDecider.decide(localNewer, changed, remote, false))
    }

    @Test
    fun `this device's own upload is adopted, not re-applied`() {
        val remote = meta(revision = 5, deviceId = "me")
        val local = WallpaperLocal("me", baseRevision = 2, syncedIds = ids)
        assertEquals(WallpaperAction.Adopt(remote), WallpaperDecider.decide(local, ids, remote, true))
    }

    @Test
    fun `any negative lock id means the lock screen follows home`() {
        assertTrue(WallpaperDecider.sameIds(WallpaperIds(1, -1), WallpaperIds(1, 0 - 2)))
        assertFalse(WallpaperDecider.sameIds(WallpaperIds(1, -1), WallpaperIds(1, 4)))
        assertFalse(WallpaperDecider.sameIds(WallpaperIds(1, 4), WallpaperIds(2, 4)))
    }

    @Test
    fun `group change forgets the revision but keeps the ids`() {
        val local = WallpaperLocal("me", baseRevision = 7, syncedIds = ids, changedAtMs = 9).forGroupChange()
        assertEquals(0, local.baseRevision)
        assertEquals(ids, local.syncedIds)
    }

    // ------------------------------------------------------------------ document format

    @Test
    fun `meta round trips through a Firestore map with doubles for numbers`() {
        val original = meta(home = image(shaA), lock = WallpaperContent.Live("com.example/.Live", "Waves"))
        val map = original.toMap()
        assertEquals(original, WallpaperMeta.fromMap(map))

        @Suppress("UNCHECKED_CAST")
        val home = (map[WallpaperMeta.HOME] as Map<String, Any>).mapValues { (_, v) -> if (v is Long) v.toDouble() else v }
        assertEquals(original, WallpaperMeta.fromMap(map + (WallpaperMeta.HOME to home)))
    }

    @Test
    fun `missing lock means same as home and invalid docs are rejected`() {
        val map = meta().toMap() - WallpaperMeta.LOCK
        assertEquals(WallpaperContent.SameAsHome, WallpaperMeta.fromMap(map)?.lock)
        assertNull(WallpaperMeta.fromMap(meta().toMap() + (WallpaperMeta.SCHEMA to 99L)))
        assertNull(WallpaperMeta.fromMap(meta(home = WallpaperContent.SameAsHome).toMap()))
        assertNull(WallpaperMeta.fromMap(meta(home = image().copy(sha256 = "xyz")).toMap()))
        assertNull(WallpaperMeta.fromMap(meta(home = image().copy(chunks = 5)).toMap()))
        assertNull(WallpaperMeta.fromMap(meta(home = WallpaperContent.Live("nocomponent", "")).toMap()))
        assertNull(WallpaperMeta.fromMap(null))
    }

    // ------------------------------------------------------------------ images and chunks

    @Test
    fun `images are scaled down evenly and never up`() {
        assertEquals(1344 to 2992, WallpaperRules.scaledSize(1344, 2992))
        assertEquals(3200 to 2400, WallpaperRules.scaledSize(4000, 3000))
        assertEquals(1500 to 3200, WallpaperRules.scaledSize(3000, 6400))
        assertEquals(1 to 3200, WallpaperRules.scaledSize(1, 9000))
    }

    @Test
    fun `largest allowed image fits the chunk limit`() {
        assertTrue(WallpaperRules.chunkCount(WallpaperRules.MAX_BYTES) <= WallpaperRules.MAX_CHUNKS)
        assertEquals(1, WallpaperRules.chunkCount(1))
        assertEquals(2, WallpaperRules.chunkCount(WallpaperRules.CHUNK_SIZE + 1))
    }

    @Test
    fun `only images this device does not show yet are downloaded, once`() {
        val shared = meta(home = image(shaA), lock = image(shaA))
        assertEquals(listOf(image(shaA)), WallpaperRules.imagesToFetch(shared, emptySet()))
        val split = meta(home = image(shaA), lock = image(shaB))
        assertEquals(listOf(image(shaB)), WallpaperRules.imagesToFetch(split, setOf(shaA)))
        assertTrue(WallpaperRules.imagesToFetch(meta(home = WallpaperContent.Live("a/.B", "")), emptySet()).isEmpty())
    }

    @Test
    fun `stale chunks are the ones no screen uses`() {
        val current = meta(home = image(shaA, size = WallpaperRules.CHUNK_SIZE + 5))
        val existing = listOf("$shaA-0", "$shaA-1", "$shaA-2", "$shaB-0")
        assertEquals(listOf("$shaA-2", "$shaB-0"), WallpaperRules.staleChunkIds(existing, current))
    }

    @Test
    fun `content kinds parse from their maps`() {
        assertIs<WallpaperContent.Image>(WallpaperContent.fromMap(image().toMap()))
        assertEquals(WallpaperContent.SameAsHome, WallpaperContent.fromMap(mapOf("kind" to "same")))
        assertNull(WallpaperContent.fromMap(mapOf("kind" to "video")))
    }
}
