package app.lawnchair.layoutimport.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class FrameReaderTest {
    private val f = PixelScreenshotsFixture

    @Test
    fun `a recording is split into home pages and opened folders`() {
        val frames = f.videoHome + listOf(f.videoEntertainmentOpen, f.videoUnnamedOpen)
        val read = FrameReader.read(f.VIDEO_WIDTH, f.VIDEO_HEIGHT, frames)

        val home0 = assertIs<FrameContent.Home>(read[0])
        val home1 = assertIs<FrameContent.Home>(read[1])
        assertEquals(f.expected[0], home0.grid.labels.associate { it.text to it.cell })
        assertEquals(f.expected[1], home1.grid.labels.associate { it.text to it.cell })

        val named = assertIs<FrameContent.OpenFolder>(read[2])
        assertEquals("Entertainment", named.name)
        assertEquals(f.entertainmentApps, named.apps.map { it.text })
        assertEquals(3, named.columns)
        assertEquals(Cell(2, 2), named.apps.last().cell)
        // The icon sits just above its label.
        val plex = named.apps.first()
        assertTrue(plex.iconBox.bottom < plex.labelBox.top && plex.iconBox.bottom > plex.labelBox.top - plex.labelBox.height)

        val unnamed = assertIs<FrameContent.OpenFolder>(read[3])
        assertEquals("", unnamed.name)
        assertEquals(listOf("Termius", "aRDP Free"), unnamed.apps.map { it.text })
    }

    @Test
    fun `the home grid is not skewed by folder panels`() {
        val alone = GridDetector.detectPages(f.VIDEO_WIDTH, f.VIDEO_HEIGHT, f.videoHome)[0].geometry
        val read = FrameReader.read(f.VIDEO_WIDTH, f.VIDEO_HEIGHT, f.videoHome + listOf(f.videoEntertainmentOpen))
        assertEquals(alone, assertIs<FrameContent.Home>(read[0]).grid.geometry)
    }

    @Test
    fun `screenshots of home pages alone have no opened folders, big folders included`() {
        val folder = OcrLine("Games", Box(560f, 1787f, 720f, 1827f))
        val pages = listOf(f.pages[0], f.pages[1], f.pages[2], f.pages[3] + folder)
        val read = FrameReader.read(f.WIDTH, f.HEIGHT, pages)
        assertTrue(read.all { it is FrameContent.Home })
        assertTrue(assertIs<FrameContent.Home>(read[3]).grid.labels.any { it.wide && it.text == "Games" })
    }

    @Test
    fun `the same home page twice is still two home pages`() {
        val read = FrameReader.read(f.VIDEO_WIDTH, f.VIDEO_HEIGHT, listOf(f.videoHome[0], f.videoHome[0], f.videoHome[1]))
        assertTrue(read.all { it is FrameContent.Home })
    }
}
