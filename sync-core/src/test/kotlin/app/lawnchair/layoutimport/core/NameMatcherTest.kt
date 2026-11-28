package app.lawnchair.layoutimport.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NameMatcherTest {
    private val apps = listOf(
        "Google Photos", "Photos", "Messages", "Messenger", "Gmail", "YouTube", "YouTube Music",
        "Play Store", "Settings", "Calculator", "Calendar", "Café Lounge", "Files by Google", "Clock", "1Password",
    ).map { AppCandidate(key = it.lowercase(), label = it) }

    private fun best(label: String) = NameMatcher.best(label, apps)?.app?.label

    @Test
    fun `exact and case or punctuation differences`() {
        assertEquals("Gmail", best("Gmail"))
        assertEquals("YouTube", best("youtube"))
        assertEquals("Play Store", best("PlayStore"))
        assertEquals("Café Lounge", best("Cafe Lounge"))
    }

    @Test
    fun `truncated labels match the app they start`() {
        assertEquals("Google Photos", best("Google Pho…"))
        assertEquals("Files by Google", best("Files by Go..."))
        assertEquals("YouTube Music", best("YouTube Mu…"))
    }

    @Test
    fun `OCR confusions are forgiven`() {
        assertEquals("Clock", best("CIock"))
        assertEquals("1Password", best("lPassword"))
        assertEquals("Messages", best("Messaqes"))
        assertEquals("Settings", best("Setttngs"))
    }

    @Test
    fun `similar names keep the closer one first`() {
        assertEquals("Messages", best("Messages"))
        assertEquals("Messenger", best("Messenger"))
        assertEquals("Calendar", best("Calendar"))
        assertEquals("Photos", best("Photos"))
        val ranked = NameMatcher.rank("Messages", apps)
        assertEquals("Messages", ranked.first().app.label)
    }

    @Test
    fun `unrelated text matches nothing`() {
        assertNull(best("Work"))
        assertNull(best("Social"))
        assertNull(best(""))
        assertNull(best("…"))
    }

    @Test
    fun `scores stay in range and exact is perfect`() {
        assertEquals(1f, NameMatcher.score("Maps", "Maps"))
        for (label in listOf("x", "Gm", "Google Pho…", "zzzzzzzzzz")) for (app in apps) {
            val s = NameMatcher.score(label, app.label)
            assertTrue(s in 0f..1f, "$label vs ${app.label}: $s")
        }
    }

    @Test
    fun `levenshtein basics`() {
        assertEquals(0, NameMatcher.levenshtein("abc", "abc"))
        assertEquals(3, NameMatcher.levenshtein("", "abc"))
        assertEquals(1, NameMatcher.levenshtein("abc", "abd"))
        assertEquals(3, NameMatcher.levenshtein("kitten", "sitting"))
    }
}
