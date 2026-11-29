package com.ilieinc.harborlauncher.sync.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FormFactorTest {
    private fun account(): AccountState {
        var s = AccountState()
        s = GroupRules.registerDevice(s, "pixel", "Pixel 9", "Pixel 9", 1, FormFactor.PHONE)
        s = GroupRules.registerDevice(s, "fold", "Pixel Fold", "Pixel Fold", 2, FormFactor.FOLDABLE)
        s = GroupRules.registerDevice(s, "old", "Old phone", "Galaxy", 3)
        s = (GroupRules.createGroup(s, "pixel", "Phones", "g-phones", 10) as GroupResult.Ok).state
        s = (GroupRules.createGroup(s, "fold", "Foldables", "g-folds", 11) as GroupResult.Ok).state
        return s
    }

    @Test
    fun `form factor round-trips through storage and unknown values fall back`() {
        for (f in FormFactor.entries) assertEquals(f, FormFactor.fromStorage(f.storageKey))
        assertEquals(FormFactor.UNKNOWN, FormFactor.fromStorage(null))
        assertEquals(FormFactor.UNKNOWN, FormFactor.fromStorage("watch"))
    }

    @Test
    fun `device records keep the form factor and old records read as unknown`() {
        val d = DeviceRecord("x", "Fold", "g", 5, "Pixel Fold", FormFactor.FOLDABLE)
        assertEquals(d, DeviceRecord.fromMap("x", d.toMap()))
        assertFalse(DeviceRecord.FORM_FACTOR in d.toMap(includeFormFactor = false))
        assertEquals(FormFactor.UNKNOWN, DeviceRecord.fromMap("x", d.toMap(includeFormFactor = false))!!.formFactor)
        assertFalse(DeviceRecord.FORM_FACTOR in DeviceRecord("y", "n", null, 0).toMap())
    }

    @Test
    fun `registering with an unknown form factor keeps the known one`() {
        var s = account()
        s = GroupRules.registerDevice(s, "fold", "ignored", "Pixel Fold", 50)
        assertEquals(FormFactor.FOLDABLE, s.device("fold")!!.formFactor)
        s = GroupRules.registerDevice(s, "old", "ignored", "Galaxy", 51, FormFactor.TABLET)
        assertEquals(FormFactor.TABLET, s.device("old")!!.formFactor)
    }

    @Test
    fun `suggested names avoid existing groups ignoring case`() {
        val s = account()
        assertEquals("Phones 2", GroupAdvice.suggestName(s, FormFactor.PHONE))
        assertEquals("Tablets", GroupAdvice.suggestName(s, FormFactor.TABLET))
        assertEquals("My devices", GroupAdvice.suggestName(s, FormFactor.UNKNOWN))
        val more = (GroupRules.createGroup(s, "old", "phones 2", "g3", 12) as GroupResult.Ok).state
        assertEquals("Phones 3", GroupAdvice.suggestName(more, FormFactor.PHONE))
        assertTrue(GroupRules.normalizeName(GroupAdvice.suggestName(more, FormFactor.FOLDABLE)) != null)
    }

    @Test
    fun `mismatch lists other members of a different kind and ignores unknown and self`() {
        val s = account()
        assertEquals(setOf(FormFactor.PHONE), GroupAdvice.mismatchedFormFactors(s, "g-phones", "fold", FormFactor.FOLDABLE))
        assertEquals(emptySet(), GroupAdvice.mismatchedFormFactors(s, "g-phones", "pixel", FormFactor.PHONE))
        assertEquals(emptySet(), GroupAdvice.mismatchedFormFactors(s, "g-phones", "old", FormFactor.UNKNOWN))
        val withOld = (GroupRules.joinGroup(s, "old", "g-folds") as GroupResult.Ok).state
        assertEquals(emptySet(), GroupAdvice.mismatchedFormFactors(withOld, "g-folds", "x", FormFactor.FOLDABLE))
    }

    @Test
    fun `best group is the one with matching members`() {
        val s = account()
        assertEquals("g-phones", GroupAdvice.bestGroupFor(s, "new", FormFactor.PHONE)?.id)
        assertEquals("g-folds", GroupAdvice.bestGroupFor(s, "new", FormFactor.FOLDABLE)?.id)
        assertNull(GroupAdvice.bestGroupFor(s, "new", FormFactor.TABLET))
        // A device does not count as a match for itself.
        assertNull(GroupAdvice.bestGroupFor(s, "pixel", FormFactor.TABLET))
    }

    @Test
    fun `status priorities`() {
        fun status(
            configured: Boolean = true,
            signedIn: Boolean = true,
            loaded: Boolean = true,
            inGroup: Boolean = true,
            enabled: Boolean = true,
            busy: Boolean = false,
            choice: Boolean = false,
            update: Boolean = false,
            error: Boolean = false,
            last: Long = 100,
        ) = SyncStatus.of(configured, signedIn, loaded, inGroup, enabled, busy, choice, update, error, last)

        assertEquals(SyncStatus.NOT_CONFIGURED, status(configured = false, signedIn = false))
        assertEquals(SyncStatus.SIGNED_OUT, status(signedIn = false))
        assertEquals(SyncStatus.LOADING, status(loaded = false))
        assertEquals(SyncStatus.ERROR, status(loaded = false, error = true))
        assertEquals(SyncStatus.NO_GROUP, status(inGroup = false, error = true))
        assertEquals(SyncStatus.PAUSED, status(enabled = false, busy = true))
        assertEquals(SyncStatus.NEEDS_CHOICE, status(choice = true, busy = true, error = true))
        assertEquals(SyncStatus.SYNCING, status(busy = true, error = true))
        assertEquals(SyncStatus.ERROR, status(error = true, update = true))
        assertEquals(SyncStatus.UPDATE_READY, status(update = true))
        assertEquals(SyncStatus.UP_TO_DATE, status())
        assertEquals(SyncStatus.NOT_SYNCED_YET, status(last = 0))
    }
}
