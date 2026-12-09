package com.ilieinc.harborlauncher.layoutimport.core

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

    /** Thumbnails (36×80) of a real recording sampled 4 times a second, as the importer samples it. */
    private fun recording(): List<FrameSelector.Frame> {
        val strip = javax.imageio.ImageIO.read(javaClass.getResource("/layoutimport/recording-thumbnails.png")!!)
        return (0 until strip.height / 80).map { i ->
            val luma = IntArray(36 * 80) { p -> strip.raster.getSample(p % 36, i * 80 + p / 36, 0) }
            FrameSelector.Frame(i * 250L, luma, width = 36)
        }
    }

    @Test
    fun `a real recording gives each page and each opened folder page once`() {
        val picked = FrameSelector.select(recording()).map { it.timeMs }
        // Home page 1, Entertainment (2 pages), Google, Music, YouTube, Mail, home page 2,
        // Finance (2 pages), an unnamed folder, Proton, another unnamed folder, home pages 3 and 4,
        // and the last frame, where the recording controls cover part of page 4 (the analyzer drops
        // it as a page already seen).
        assertEquals(16, picked.size, "$picked")
        // Two opened unnamed folders in the same place, paging inside a folder, and a folder opening
        // over its page all count as new.
        for (t in listOf(1250L, 2250L, 15250L, 23000L)) assertTrue(picked.any { kotlin.math.abs(it - t) <= 500 }, "$t in $picked")
    }
}
