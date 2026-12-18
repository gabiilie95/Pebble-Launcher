package com.ilieinc.harborlauncher.tv.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TvRemoteTest {
    @Test
    fun holdAndReleaseOpenOnlyTheMenu() {
        val tile = TvSelect()
        assertTrue(tile.start(100, 0))
        assertFalse(tile.start(100, 1))
        assertTrue(tile.claim(100))
        val dialog = TvSelect()
        assertFalse(dialog.start(100, 2))
        assertFalse(dialog.claim(100))
        assertFalse(tile.claim(100))
        assertTrue(dialog.start(200, 0))
        assertTrue(dialog.claim(200))
        assertFalse(dialog.claim(200))
    }

    @Test
    fun shortPressConsumesItsTimerAndCancelledKeysNeverLaunch() {
        val press = TvSelect()
        assertTrue(press.start(12, 0))
        assertTrue(press.claim(12))
        assertFalse(press.claim(12))
        assertTrue(press.start(13, 0))
        press.cancel()
        assertFalse(press.claim(13))
        assertTrue(press.start(14, 0))
        assertFalse(press.claim(13))
        assertTrue(press.claim(14))
    }

    @Test
    fun visibleTilesStayPutAndOnlyOverflowScrolls() {
        assertEquals(0f, TvGrid.reveal(600f, 150f, 1000f))
        assertEquals(60f, TvGrid.reveal(800f, 150f, 1000f))
        assertEquals(-80f, TvGrid.reveal(30f, 150f, 1000f))
        assertEquals(0f, TvGrid.reveal(0f, 1100f, 1000f))
    }

    @Test
    fun gridMovesOneRowIncludingShortFinalRows() {
        for (count in 1..100) for (index in 0 until count) {
            val down = TvGrid.adjacent(index, count, 6, true)
            if (index / 6 == (count - 1) / 6) assertNull(down) else {
                assertEquals(index / 6 + 1, down!! / 6)
                assertEquals(minOf(index + 6, count - 1), down)
            }
            assertEquals((index - 6).takeIf { it >= 0 }, TvGrid.adjacent(index, count, 6, false))
        }
    }
}
