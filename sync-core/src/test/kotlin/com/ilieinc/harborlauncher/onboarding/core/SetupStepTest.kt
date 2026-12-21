package com.ilieinc.harborlauncher.onboarding.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SetupStepTest {
    @Test
    fun resumeAtFirstIncompleteSyncPrompt() {
        assertEquals(SetupStep.SIGN_IN, SetupStep.syncEntry(signedIn = false, hasGroup = false))
        assertEquals(SetupStep.GROUP, SetupStep.syncEntry(signedIn = true, hasGroup = false))
        assertEquals(SetupStep.LAYOUT, SetupStep.syncEntry(signedIn = true, hasGroup = true))
    }

    @Test
    fun backSkipsAutomaticForwardStepsAndNeverStartsANewSync() {
        val history = listOf(SetupStep.WELCOME, SetupStep.DEFAULT_HOME, SetupStep.CHOOSE, SetupStep.SIGN_IN, SetupStep.GROUP, SetupStep.LAYOUT)
        assertEquals(SetupStep.CHOOSE, history.last { it.canRevisit(defaultHome = true, signedIn = true, hasGroup = true) })
        assertFalse(SetupStep.DEFAULT_HOME.canRevisit(defaultHome = true, signedIn = false, hasGroup = false))
        assertTrue(SetupStep.DEFAULT_HOME.canRevisit(defaultHome = false, signedIn = false, hasGroup = false))
        assertFalse(SetupStep.GROUP.canRevisit(defaultHome = false, signedIn = false, hasGroup = false))
    }

    @Test
    fun onlyOfferImportAfterAnUnsharedGroupHasSynced() {
        assertEquals(SetupStep.IMPORT, SetupStep.afterSync(synced = true, hasOtherDevices = false))
        assertEquals(SetupStep.DONE, SetupStep.afterSync(synced = true, hasOtherDevices = true))
        assertEquals(SetupStep.DONE, SetupStep.afterSync(synced = false, hasOtherDevices = false))
    }
}
