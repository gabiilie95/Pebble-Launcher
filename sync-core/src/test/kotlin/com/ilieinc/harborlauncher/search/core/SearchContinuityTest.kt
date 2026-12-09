package com.ilieinc.harborlauncher.search.core

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SearchContinuityTest {
    @Test
    fun typingAndDeletingContinue() {
        assertTrue(SearchContinuity.continues("wea", "weat"))
        assertTrue(SearchContinuity.continues("weat", "wea"))
        assertTrue(SearchContinuity.continues("Wea", "weather "))
        assertTrue(SearchContinuity.continues("wea", "wea"))
    }

    @Test
    fun newQueriesDoNotContinue() {
        assertFalse(SearchContinuity.continues(null, "wea"))
        assertFalse(SearchContinuity.continues("", "wea"))
        assertFalse(SearchContinuity.continues("wea", ""))
        assertFalse(SearchContinuity.continues("weather", "map"))
        assertFalse(SearchContinuity.continues("wea", "wex"))
    }
}
