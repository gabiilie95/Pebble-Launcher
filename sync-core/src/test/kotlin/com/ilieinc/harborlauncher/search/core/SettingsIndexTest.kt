package com.ilieinc.harborlauncher.search.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SettingsIndexTest {
    private val labels = mapOf("wifi" to "Wi‑Fi", "bluetooth" to "Bluetooth", "dark_theme" to "Dark theme")

    private fun ids(q: String, max: Int = 5) = SettingsIndex.search(q, labels, max).map { it.id }

    @Test
    fun prefixFindsPage() {
        assertEquals("bluetooth", ids("blu").first())
        assertEquals("wifi", ids("wifi").first())
        assertEquals("dark_theme", ids("dark m").first())
    }

    @Test
    fun keywordsFindPage() {
        assertTrue("display" in ids("brightness"))
        assertTrue("battery" in ids("batt"))
        assertTrue("hotspot" in ids("hotspot"))
    }

    @Test
    fun noMatchForUnrelatedQuery() {
        assertTrue(ids("pizza").isEmpty())
        assertTrue(ids("").isEmpty())
    }

    @Test
    fun respectsMax() {
        assertTrue(ids("s", max = 2).size <= 2)
    }

    @Test
    fun idsAreUnique() {
        val all = SettingsIndex.entries.map { it.id }
        assertEquals(all.size, all.toSet().size)
    }
}
