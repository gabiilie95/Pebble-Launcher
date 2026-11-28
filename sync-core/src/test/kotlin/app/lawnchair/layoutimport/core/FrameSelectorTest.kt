package app.lawnchair.layoutimport.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FrameSelectorTest {
    private val pixels = 64

    /** A "page": a distinct pattern per page id. */
    private fun page(id: Int) = IntArray(pixels) { i -> ((i * (id + 3) * 37) % 200) + 20 }

    /** Halfway between two pages, as in a swipe. */
    private fun blend(a: IntArray, b: IntArray, t: Float) = IntArray(pixels) { i -> (a[i] * (1 - t) + b[i] * t).toInt() }

    private fun frames(vararg luma: IntArray) = luma.mapIndexed { i, l -> FrameSelector.Frame(i * 250L, l) }

    @Test
    fun `one frame per page held still, none mid-swipe`() {
        val p0 = page(0)
        val p1 = page(1)
        val p2 = page(2)
        val video = frames(
            p0, p0, p0,
            blend(p0, p1, 0.3f), blend(p0, p1, 0.7f),
            p1, p1, p1, p1,
            blend(p1, p2, 0.5f),
            p2, p2,
        )
        val picked = FrameSelector.select(video)
        assertEquals(3, picked.size)
        assertTrue(picked[0].luma.contentEquals(p0))
        assertTrue(picked[1].luma.contentEquals(p1))
        assertTrue(picked[2].luma.contentEquals(p2))
        assertEquals(listOf(250L, 1500L), listOf(picked[0].timeMs, picked[1].timeMs))
    }

    @Test
    fun `swiping back to a page already seen adds nothing`() {
        val p0 = page(0)
        val p1 = page(1)
        val video = frames(p0, p0, blend(p0, p1, 0.5f), p1, p1, blend(p1, p0, 0.5f), p0, p0)
        assertEquals(2, FrameSelector.select(video).size)
    }

    @Test
    fun `a single still frame between swipes is not a hold`() {
        val p0 = page(0)
        val p1 = page(1)
        val p2 = page(2)
        val video = frames(p0, p0, blend(p0, p1, 0.5f), p1, blend(p1, p2, 0.5f), p2, p2)
        val picked = FrameSelector.select(video)
        assertEquals(2, picked.size)
    }

    @Test
    fun `small noise still counts as still`() {
        val p0 = page(0)
        val noisy = IntArray(pixels) { p0[it] + if (it % 2 == 0) 1 else -1 }
        assertEquals(1, FrameSelector.select(frames(p0, noisy, p0, noisy)).size)
    }

    @Test
    fun `edge cases`() {
        assertTrue(FrameSelector.select(emptyList()).isEmpty())
        assertEquals(1, FrameSelector.select(frames(page(0))).size)
        val many = (0 until 30).flatMap { listOf(page(it), page(it), blend(page(it), page(it + 1), 0.5f)) }
        assertEquals(5, FrameSelector.select(frames(*many.toTypedArray()), FrameSelector.Options(maxFrames = 5)).size)
    }
}
