package com.ilieinc.harborlauncher.sync.core

import kotlin.test.Test
import kotlin.test.assertEquals

class SyncDeciderTest {
    private val me = "device-a"
    private val other = "device-b"

    private fun local(base: Long = 3, dirty: Boolean = false, updated: Long = 1_000) =
        SyncLocal(deviceId = me, baseRevision = base, dirty = dirty, localUpdatedAtMs = updated)

    private fun remote(rev: Long, at: Long = 500, by: String = other) = RemoteMeta(rev, at, by)

    private fun decide(l: SyncLocal, r: RemoteMeta?, pristine: Boolean = false) = SyncDecider.decide(l, r, pristine)

    @Test
    fun `no cloud copy and an untouched fresh install uploads nothing`() {
        assertEquals(SyncAction.Noop, decide(local(base = 0), null, pristine = true))
    }

    @Test
    fun `no cloud copy and a customised device uploads`() {
        assertEquals(SyncAction.Push, decide(local(base = 0), null))
    }

    @Test
    fun `cloud copy vanished after a previous sync is re-uploaded`() {
        assertEquals(SyncAction.Push, decide(local(base = 3), null))
    }

    @Test
    fun `a fresh device pulls the existing cloud layout`() {
        assertEquals(SyncAction.Pull(conflict = false), decide(local(base = 0), remote(5), pristine = true))
    }

    @Test
    fun `a customised device with cloud data asks the user instead of overwriting either side`() {
        assertEquals(SyncAction.AskUser, decide(local(base = 0), remote(5), pristine = false))
    }

    @Test
    fun `up to date and clean does nothing`() {
        assertEquals(SyncAction.Noop, decide(local(base = 3), remote(3)))
    }

    @Test
    fun `local edits on top of the current revision are pushed`() {
        assertEquals(SyncAction.Push, decide(local(base = 3, dirty = true), remote(3)))
    }

    @Test
    fun `newer cloud revision is pulled when there are no local edits`() {
        assertEquals(SyncAction.Pull(conflict = false), decide(local(base = 3), remote(4)))
    }

    @Test
    fun `both sides changed merges, whichever edit was later`() {
        val dirty = local(base = 3, dirty = true, updated = 1_000)
        assertEquals(SyncAction.Merge, decide(dirty, remote(4, at = 2_000)))
        assertEquals(SyncAction.Merge, decide(dirty, remote(4, at = 900)))
    }

    @Test
    fun `our own write coming back is not treated as a remote change`() {
        assertEquals(SyncAction.AdoptBase(4), decide(local(base = 3), remote(4, by = me)))
        // ...and does not hide a newer local edit
        assertEquals(SyncAction.Push, decide(local(base = 3, dirty = true), remote(4, by = me)))
    }

    @Test
    fun `own merge committed during an edit must still be reconciled on this device`() {
        val pending = local(base = 3, dirty = true).copy(pendingMergeRevision = 4)
        assertEquals(SyncAction.Merge, decide(pending, remote(4, by = me)))
        assertEquals(SyncAction.Pull(false), decide(pending.copy(dirty = false), remote(4, by = me)))
        assertEquals(SyncAction.Push, decide(pending.copy(baseRevision = 4), remote(4, by = me)))
        assertEquals(0L, pending.forGroupChange().pendingMergeRevision)
    }

    @Test
    fun `a cloud copy older than our base means it was reset`() {
        assertEquals(SyncAction.Pull(conflict = false), decide(local(base = 9), remote(2)))
        assertEquals(SyncAction.Push, decide(local(base = 9, dirty = true), remote(2)))
    }
}
