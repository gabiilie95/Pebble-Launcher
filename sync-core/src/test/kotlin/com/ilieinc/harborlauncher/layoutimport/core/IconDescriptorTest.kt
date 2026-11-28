package com.ilieinc.harborlauncher.layoutimport.core

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class IconDescriptorTest {
    private val size = IconDescriptor.SIZE

    private fun argb(r: Int, g: Int, b: Int, a: Int = 255) = (a shl 24) or (r shl 16) or (g shl 8) or b

    /** A coloured circle with a stripe: different "apps" differ in colours and stripe direction. */
    private fun icon(background: Int, foreground: Int, vertical: Boolean, outside: Int = argb(255, 255, 255, 0)): IntArray =
        IntArray(size * size) { i ->
            val x = i % size
            val y = i / size
            val dx = x - size / 2f
            val dy = y - size / 2f
            when {
                dx * dx + dy * dy > (size * 0.48f) * (size * 0.48f) -> outside
                (if (vertical) x else y) in (size / 2 - 3)..(size / 2 + 2) -> foreground
                else -> background
            }
        }

    @Test
    fun `identical icons match perfectly`() {
        val a = IconDescriptor.of(icon(argb(220, 40, 40), argb(255, 255, 255), vertical = true))
        assertEquals(1f, a.similarity(a), 1e-4f)
    }

    @Test
    fun `same icon on a different wallpaper and with noise beats other icons`() {
        val random = Random(7)
        val red = icon(argb(220, 40, 40), argb(255, 255, 255), vertical = true)
        val shot = IntArray(red.size) { i ->
            val p = if ((red[i] ushr 24) == 0) argb(20, 30, 90) else red[i] // dark wallpaper behind the shape
            val n = random.nextInt(-12, 13)
            argb(((p shr 16 and 0xFF) + n).coerceIn(0, 255), ((p shr 8 and 0xFF) + n).coerceIn(0, 255), ((p and 0xFF) + n).coerceIn(0, 255))
        }
        val candidates = mapOf(
            "red" to red,
            "green" to icon(argb(40, 180, 60), argb(255, 255, 255), vertical = true),
            "redHorizontal" to icon(argb(220, 40, 40), argb(255, 255, 255), vertical = false),
            "blue" to icon(argb(30, 90, 220), argb(250, 200, 0), vertical = false),
        ).mapValues { IconDescriptor.of(it.value) }
        val query = IconDescriptor.of(shot)
        val ranked = candidates.entries.sortedByDescending { query.similarity(it.value) }
        assertEquals("red", ranked.first().key)
        assertTrue(query.similarity(candidates.getValue("red")) > 0.85f)
        assertTrue(query.similarity(candidates.getValue("blue")) < 0.6f)
    }

    @Test
    fun `wrong pixel count is rejected`() {
        assertFailsWith<IllegalArgumentException> { IconDescriptor.of(IntArray(10)) }
    }

    @Test
    fun `resolver combines name and icon scores`() {
        // OCR misread the label, but the icon is unmistakable.
        val rescued = MatchResolver.resolve(names = emptyMap(), icons = mapOf("maps" to 0.9f, "photos" to 0.5f))
        assertEquals("maps", rescued.first().key)
        // Two similar names; the icon decides.
        val tie = MatchResolver.resolve(
            names = mapOf("messages" to 0.86f, "messenger" to 0.88f),
            icons = mapOf("messages" to 0.95f, "messenger" to 0.30f),
        )
        assertEquals("messages", tie.first().key)
        // Weak evidence alone is not accepted.
        assertTrue(MatchResolver.resolve(emptyMap(), mapOf("x" to 0.6f)).isEmpty())
    }

    @Test
    fun `a full name with an icon that is clearly not the app's is left for the user`() {
        // A folder named "Google": the name matches the Google app, its icon does not.
        assertTrue(MatchResolver.resolve(mapOf("google" to 1f), mapOf("google" to 0.3f)).isEmpty())
        assertEquals("google", MatchResolver.resolve(mapOf("google" to 1f), mapOf("google" to 0.85f)).first().key)
        // No icon to check (cropped off the screenshot): a full name is enough, a partial one is not.
        assertEquals("google", MatchResolver.resolve(mapOf("google" to 1f), emptyMap()).first().key)
        assertTrue(MatchResolver.resolve(mapOf("protonvpn" to 0.8f), emptyMap()).isEmpty())
    }

    @Test
    fun `a partly read name needs an icon that looks like the app`() {
        // A folder named "Proton" next to the Proton VPN app.
        assertTrue(MatchResolver.resolve(mapOf("protonvpn" to 0.8f), mapOf("protonvpn" to 0.45f)).isEmpty())
        assertEquals("protonvpn", MatchResolver.resolve(mapOf("protonvpn" to 0.8f), mapOf("protonvpn" to 0.9f)).first().key)
    }
}

class RealIconTest {
    private val icons: Map<String, IntArray> = javaClass.getResourceAsStream("/layoutimport/icons.txt")!!
        .bufferedReader().readLines()
        .filterNot { it.startsWith("#") || it.isBlank() }
        .associate { line ->
            val parts = line.split(' ')
            parts[0] to IntArray(parts.size - 1) { java.lang.Long.parseLong(parts[it + 1], 16).toInt() }
        }

    private fun d(name: String) = IconDescriptor.of(icons.getValue(name))

    @Test
    fun `the same dock icon on two screenshots matches, other icons do not`() {
        val phone = d("phone_p1")
        assertTrue(phone.similarity(d("phone_p2")) > 0.9f, "phone vs phone ${phone.similarity(d("phone_p2"))}")
        assertTrue(d("camera_p1").similarity(d("camera_p4")) > 0.9f)
        for (other in listOf("messages_p1", "firefox_p1", "reddit", "discord", "github", "playstore", "claude")) {
            val s = phone.similarity(d(other))
            assertTrue(s < MatchResolver.ICON_ONLY_MIN, "phone vs $other = $s")
        }
    }

    @Test
    fun `a folder's icon is not taken for an app it holds or is named after`() {
        val apps = listOf("ytmusic_panel", "gmail_panel", "protonvpn_panel", "youtube_panel", "playstore", "claude", "github")
        for (folder in listOf("folder_google", "folder_music", "folder_mail", "folder_proton")) {
            for (app in apps) {
                val s = d(folder).similarity(d(app))
                assertTrue(s < MatchResolver.ICON_VETO, "$folder vs $app = $s")
            }
        }
    }

    @Test
    fun `an icon cropped slightly off centre still picks the right app`() {
        val query = d("phone_p1_shifted")
        val ranked = listOf("phone_p2", "messages_p1", "firefox_p1", "camera_p1", "reddit", "discord", "github", "playstore", "claude")
            .sortedByDescending { query.similarity(d(it)) }
        assertEquals("phone_p2", ranked.first())
    }
}

class FolderLayoutsTest {
    @Test
    fun `best layout needs two different apps and prefers more matches`() {
        val two = listOf("a" to 0.9f, "b" to 0.85f)
        val three = listOf("a" to 0.8f, "b" to 0.8f, "c" to 0.81f)
        val weak = listOf("a" to 0.9f, null, null, null)
        assertEquals(listOf("a", "b", "c"), FolderLayouts.best(listOf(two, three, weak), minScore = 0.78f))
        assertEquals(null, FolderLayouts.best(listOf(weak, listOf("a" to 0.9f, "a" to 0.9f)), minScore = 0.78f))
    }

    @Test
    fun `slots stay inside the folder icon`() {
        val box = Box.centered(500f, 500f, 188f)
        for (layout in FolderLayouts.ALL) for (slot in FolderLayouts.slots(box, layout)) {
            assertTrue(slot.left >= box.left - 1 && slot.right <= box.right + 1 && slot.top >= box.top - 1 && slot.bottom <= box.bottom + 1, "$slot")
        }
    }
}
