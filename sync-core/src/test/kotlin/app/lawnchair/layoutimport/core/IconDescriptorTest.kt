package app.lawnchair.layoutimport.core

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
}
