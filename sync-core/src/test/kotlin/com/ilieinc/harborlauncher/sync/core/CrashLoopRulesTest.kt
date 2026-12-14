package com.ilieinc.harborlauncher.sync.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CrashLoopRulesTest {

    private val minute = 60_000L

    @Test
    fun earlyCrashesAreRecorded() {
        val history = CrashLoopRules.recordCrash(emptyList(), crashAtMs = 10 * minute, uptimeMs = 5_000)
        assertEquals(listOf(10 * minute), history)
    }

    @Test
    fun lateCrashIsNotPartOfALoopButKeepsRecentHistory() {
        val history = CrashLoopRules.recordCrash(listOf(9 * minute), crashAtMs = 10 * minute, uptimeMs = 30 * minute)
        assertEquals(listOf(9 * minute), history)
    }

    @Test
    fun oldCrashesAreDropped() {
        val history = CrashLoopRules.recordCrash(listOf(0L, 15 * minute), crashAtMs = 20 * minute, uptimeMs = 1_000)
        assertEquals(listOf(15 * minute, 20 * minute), history)
    }

    @Test
    fun threeQuickCrashesAreALoop() {
        var history = emptyList<Long>()
        listOf(0L, 20_000L, 40_000L).forEach { history = CrashLoopRules.recordCrash(history, it, uptimeMs = 3_000) }
        assertTrue(CrashLoopRules.isLoop(history))
    }

    @Test
    fun twoCrashesOrSpreadOutCrashesAreNotALoop() {
        assertFalse(CrashLoopRules.isLoop(listOf(0L, 20_000L)))
        assertFalse(CrashLoopRules.isLoop(listOf(0L, 11 * minute, 22 * minute)))
        assertFalse(CrashLoopRules.isLoop(emptyList()))
    }

    @Test
    fun applyLoopNeedsMoreRestartsThanACrashLoop() {
        var applies = emptyList<Long>()
        repeat(4) { applies = CrashLoopRules.recordCrash(applies, it * minute, uptimeMs = 0) }
        assertFalse(CrashLoopRules.isLoop(applies, CrashLoopRules.APPLY_LOOP_COUNT))
        applies = CrashLoopRules.recordCrash(applies, 4 * minute, uptimeMs = 0)
        assertTrue(CrashLoopRules.isLoop(applies, CrashLoopRules.APPLY_LOOP_COUNT))
    }

    @Test
    fun layoutAppliedJustBeforeTheLoopIsRestored() {
        val loop = listOf(10 * minute, 10 * minute + 20_000, 10 * minute + 40_000)
        assertTrue(CrashLoopRules.shouldRestorePreviousLayout(loop, layoutAppliedAtMs = 9 * minute, hasPreviousLayout = true))
        assertFalse(CrashLoopRules.shouldRestorePreviousLayout(loop, layoutAppliedAtMs = 9 * minute, hasPreviousLayout = false))
        // Applied long before, or after the loop began: not the cause.
        assertFalse(CrashLoopRules.shouldRestorePreviousLayout(loop, layoutAppliedAtMs = 0, hasPreviousLayout = true))
        assertFalse(CrashLoopRules.shouldRestorePreviousLayout(loop, layoutAppliedAtMs = 10 * minute + 30_000, hasPreviousLayout = true))
        assertFalse(
            CrashLoopRules.shouldRestorePreviousLayout(
                listOf(60 * minute, 60 * minute + 1, 60 * minute + 2),
                layoutAppliedAtMs = 9 * minute,
                hasPreviousLayout = true,
            ),
        )
    }

    @Test
    fun historyRoundTrips() {
        val history = listOf(1L, 22L, 333L)
        assertEquals(history, CrashLoopRules.decode(CrashLoopRules.encode(history)))
        assertEquals(emptyList(), CrashLoopRules.decode(null))
        assertEquals(emptyList(), CrashLoopRules.decode("garbage"))
    }
}
