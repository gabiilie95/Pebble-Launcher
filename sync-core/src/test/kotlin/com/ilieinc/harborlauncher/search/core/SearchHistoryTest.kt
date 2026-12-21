package com.ilieinc.harborlauncher.search.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SearchHistoryTest {
    @Test
    fun removingAnAppKeepsItsNeighborsAndAllowsAFutureLaunch() {
        val remaining = SearchHistory.withoutApp(listOf("mail/Main", "mailbox/Open", "mail/Other", "clock/Main"), "mail")
        assertEquals(listOf("mailbox/Open", "clock/Main"), remaining)
        assertEquals(listOf("mail/New") + remaining, SearchHistory.record(remaining, "mail/New"))
        assertTrue(SearchHistory.withoutApp(listOf("clock/Main"), "clock").isEmpty())
    }

    @Test
    fun removalUsesTheSameIdentityAsDisplayedHistory() {
        val stored = listOf(" Café_% ", "CAFÉ_%", "café", "café_% today", "CAFE_%")
        val visible = SearchHistory.keywords(stored.asSequence(), "", 10)
        val key = SearchHistory.keywordKey(visible.first())
        val kept = stored.filterNot { SearchHistory.keywordKey(it) == key }
        assertEquals(listOf("café", "café_% today", "CAFE_%"), kept)
        assertEquals(visible.drop(1), SearchHistory.keywords(kept.asSequence(), "", 10))
    }

    @Test
    fun recentAppsMoveToFrontAndReplaceOtherActivitiesFromTheSamePackage() {
        val before = listOf("mail/Main", "maps/Main", "clock/Main")
        assertEquals(listOf("maps/Alt", "mail/Main", "clock/Main"), SearchHistory.record(before, "maps/Alt"))
        assertEquals(before, SearchHistory.record(before, "mail/Main"))
        assertEquals(before, SearchHistory.record(before, "broken"))
    }

    @Test
    fun keepsOnlyAShortLocalList() {
        val apps = (1..25).fold(emptyList<String>()) { list, i -> SearchHistory.record(list, "app$i/Main") }
        assertEquals((25 downTo 20).map { "app$it/Main" }, apps)
    }

    @Test
    fun onlyEligibleAppsFillOneRow() {
        val recent = listOf("hidden/Main", "one/Main", "gone/Main", "one/Other", "two/Main", "three/Main")
        val eligible = setOf("one/Main", "two/Main", "one/Other", "three/Main", "unused/Main")
        assertEquals(listOf("one/Main", "two/Main"), SearchHistory.visibleApps(recent, eligible, 2))
        assertTrue(SearchHistory.visibleApps(recent, eligible, 0).isEmpty())
        assertTrue(SearchHistory.visibleApps(recent, emptySet(), 5).isEmpty())
    }

    @Test
    fun historyKeepsNewestSpellingAndFillsSixRowsAfterDeduplication() {
        val rows = sequenceOf(" Harbor ", "harbor", "", "a", "b", "c", "d", "e", "f")
        assertEquals(listOf("Harbor", "a", "b", "c", "d", "e"), SearchHistory.keywords(rows, "", 6))
    }

    @Test
    fun prefixMatchesSkipExactSearchAndRespectTheLimit() {
        val rows = sequenceOf("weather", "Web", "News", "we", "west", "welcome")
        assertEquals(listOf("weather", "Web"), SearchHistory.keywords(rows, " WE ", 2))
        assertTrue(SearchHistory.keywords(rows, "", -1).isEmpty())
        assertEquals(20, SearchHistory.keywords((1..50).asSequence().map(Int::toString), "", 100).size)
    }
}
