package com.ilieinc.harborlauncher.layoutimport.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class GeminiCheckTest {
    private val items = listOf(
        CheckItem(1, CheckItem.Kind.APP, label = "Spotfy", options = listOf("Spotify", "Shopify")),
        CheckItem(2, CheckItem.Kind.DOCK_APP, options = listOf("Phone", "Messages", "Chrome")),
        CheckItem(3, CheckItem.Kind.WIDGET, text = listOf("12:30", "Mon \"Nov\" 30"), span = Span(2, 2), options = listOf("Clock: Digital clock", "Clock: World clock")),
    )

    @Test
    fun promptNamesEveryItemAndItsOptions() {
        val prompt = GeminiCheck.prompt(items)
        assertTrue("1. App icon, name read as \"Spotfy\". Options: 1 = Spotify; 2 = Shopify." in prompt, prompt)
        assertTrue("2. App icon in the dock, without a name. Options: 1 = Phone; 2 = Messages; 3 = Chrome." in prompt, prompt)
        assertTrue("3. Widget, 2×2 cells, showing \"12:30\", \"Mon 'Nov' 30\". Options: 1 = Clock: Digital clock; 2 = Clock: World clock." in prompt, prompt)
    }

    @Test
    fun parsesPlainAndFencedJson() {
        assertEquals(mapOf(1 to 0, 2 to 2, 3 to null), GeminiCheck.parse("{\"1\": 1, \"2\": 3, \"3\": 0}", items))
        assertEquals(mapOf(1 to 1, 3 to 1), GeminiCheck.parse("```json\n{\n  \"1\": \"2\",\n  3: 2\n}\n```", items))
    }

    @Test
    fun dropsAnswersThatAreNotOptions() {
        // Item 1 has two options, item 7 does not exist.
        assertEquals(mapOf(2 to 0), GeminiCheck.parse("{\"1\": 5, \"2\": 1, \"7\": 1}", items))
        assertEquals(emptyMap<Int, Int?>(), GeminiCheck.parse("I can't tell from this image.", items))
    }
}
