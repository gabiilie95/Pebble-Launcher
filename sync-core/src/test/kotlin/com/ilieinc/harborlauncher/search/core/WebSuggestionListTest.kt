package com.ilieinc.harborlauncher.search.core

import kotlin.test.Test
import kotlin.test.assertEquals

class WebSuggestionListTest {
    @Test
    fun typedQueryAlwaysShows() {
        assertEquals(listOf("weather"), WebSuggestionList.build("weather ", emptyList(), 3))
    }

    @Test
    fun suggestionsFollowWithoutRepeats() {
        assertEquals(
            listOf("weather", "weather tomorrow", "weather radar"),
            WebSuggestionList.build(
                "weather",
                listOf("Weather", "weather tomorrow", "weather tomorrow", " ", "weather radar", "weather map"),
                3,
            ),
        )
    }

    @Test
    fun emptyQueryOrNoRowsGivesNothing() {
        assertEquals(emptyList(), WebSuggestionList.build("  ", listOf("a"), 3))
        assertEquals(emptyList(), WebSuggestionList.build("a", listOf("ab"), 0))
    }
}
