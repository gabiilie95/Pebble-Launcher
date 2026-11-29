package com.ilieinc.harborlauncher.layoutimport.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WidgetMatcherTest {
    /** A 16×16 picture: [top] colour over the top half, [bottom] over the rest. */
    private fun look(top: Int, bottom: Int, alpha: Int = 0xFF) = LookDescriptor.of(
        IntArray(LookDescriptor.SIZE * LookDescriptor.SIZE) { i ->
            (alpha shl 24) or if (i / LookDescriptor.SIZE < LookDescriptor.SIZE / 2) top else bottom
        },
    )

    private fun widget(key: String, label: String, app: String, min: Span, max: Span, look: LookDescriptor? = null) =
        WidgetCandidate(key, label, app, min, max, look)

    @Test
    fun `a widget that names its app is taken, the best looking of that app's widgets`() {
        val shot = look(0x00C000, 0x000000)
        val candidates = listOf(
            widget("a", "Watchlist", "Stocks Pro", Span(2, 2), Span(4, 4), look(0xFFFFFF, 0xFFFFFF)),
            widget("b", "Portfolio", "Stocks Pro", Span(2, 2), Span(4, 4), look(0x00B000, 0x101010)),
            widget("c", "Clock", "Clock", Span(2, 2), Span(4, 4)),
        )
        val ranked = WidgetMatcher.rank(Span(2, 2), listOf("Stocks Pro", "BTC"), shot, candidates)
        assertEquals("b", WidgetMatcher.accepted(ranked)?.candidate?.key)
    }

    @Test
    fun `a clear look-alike of the right size is taken, a close call is left to the user`() {
        val shot = look(0x3030A0, 0xF0F0F0)
        val clear = listOf(
            widget("vpn", "Quick connect", "VPN", Span(2, 1), Span(4, 2), look(0x3030A0, 0xF0F0F0)),
            widget("other", "Notes", "Notes", Span(2, 2), Span(4, 4), look(0xF0F0F0, 0x202020)),
        )
        assertEquals("vpn", WidgetMatcher.accepted(WidgetMatcher.rank(Span(2, 2), emptyList(), shot, clear))?.candidate?.key)

        val close = clear + widget("twin", "Connect", "Other VPN", Span(2, 2), Span(4, 4), look(0x3030A0, 0xF0F0F0))
        assertNull(WidgetMatcher.accepted(WidgetMatcher.rank(Span(2, 2), emptyList(), shot, close)))
    }

    @Test
    fun `a widget that cannot be that size is never taken`() {
        val shot = look(0x3030A0, 0xF0F0F0)
        val ranked = WidgetMatcher.rank(Span(4, 1), emptyList(), shot, listOf(widget("x", "Big", "App", Span(3, 3), Span(4, 4), look(0x3030A0, 0xF0F0F0))))
        assertNull(WidgetMatcher.accepted(ranked))
        assertTrue(!ranked.single().sizeFits)
    }
}
