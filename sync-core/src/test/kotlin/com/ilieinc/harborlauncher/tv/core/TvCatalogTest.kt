package com.ilieinc.harborlauncher.tv.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TvCatalogTest {
    @Test
    fun missingAppsKeepTheirSlotsAndBecomeLocalAfterInstall() {
        val state = TvState(
            favorites = listOf("tv.movies", "tv.radio"),
            order = listOf("tv.radio", "tv.movies"),
            hidden = listOf("tv.secret"),
            appLabels = mapOf("tv.movies" to "Movies", "tv.extra" to "Extra", "tv.secret" to "Hidden"),
        )
        val stored = TvState.fromMap(state.toMap())!!
        assertEquals(state, stored)
        val installed = listOf(TvApp("tv.radio", "Radio"))
        val before = TvArrangement.arrange(installed, stored)
        assertEquals(listOf("Movies", "Radio"), before.favorites.map { it.label })
        assertEquals(listOf("Radio", "Movies", "Extra"), before.apps.map { it.label })
        val after = TvArrangement.arrange(installed + TvApp("tv.movies", "Local movies"), stored)
        assertEquals("Local movies", after.favorites.first().label)
        assertEquals(before.apps.map { it.packageName }, after.apps.map { it.packageName })
    }

    @Test
    fun concurrentCatalogsMergeWithoutOverwritingNamesOrRequiringReordering() {
        val a = TvState(appLabels = mapOf("tv.a" to "A", "tv.b" to "Local"))
        val b = TvState(appLabels = mapOf("tv.b" to "B", "tv.c" to "C"))
        val merged = TvMerge.merge(null, a, b)
        assertEquals(listOf("A", "B", "C"), TvArrangement.arrange(emptyList(), merged).apps.map { it.label })
        assertEquals(merged, TvMerge.merge(a, a, merged))
    }

    @Test
    fun oldLayoutsUseSafePackageFallbackAndBadCatalogEntriesAreIgnored() {
        val legacy = TvState(favorites = listOf("tv.a"), order = listOf("tv.b")).toMap()
        val restored = TvState.fromMap(legacy)!!
        assertEquals(listOf("tv.b", "tv.a"), TvArrangement.arrange(emptyList(), restored).apps.map { it.label })
        val catalog = TvCatalog.read(mapOf("tv.b" to " B\n", "tv.c&referrer=bad" to "bad", "tv.d" to 7, "tv.e" to " "))
        assertEquals(mapOf("tv.b" to "B"), catalog)
        assertTrue(TvArrangement.arrange(emptyList(), TvState(order = listOf("market://bad"))).apps.isEmpty())
        assertEquals(TvState.MAX_APPS, TvCatalog.read((1..900).associate { "tv.app$it" to "A" }).size)
    }
}
