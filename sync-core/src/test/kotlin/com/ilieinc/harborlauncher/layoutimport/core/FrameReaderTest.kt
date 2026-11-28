package com.ilieinc.harborlauncher.layoutimport.core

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

    // ------------------------------------------------------------------ real recording, real OCR

    private val r = RecordingFixture

    private fun readRecording(): Map<String, FrameContent> {
        val read = FrameReader.read(r.WIDTH, r.HEIGHT, r.frames.map { it.second })
        return r.frames.map { it.first }.zip(read).toMap()
    }

    @Test
    fun `recording - opened folders are found by the dimmed home screen behind them`() {
        val read = readRecording()
        val folders = read.filterValues { it is FrameContent.OpenFolder }.mapValues { (_, c) -> (c as FrameContent.OpenFolder).name }
        assertEquals(
            mapOf(
                "1.25" to "Entertainment", "2.25" to "Entertainment", "4.0" to null, "7.4" to "Music", "9.0" to "YouTube",
                "10.5" to "Mail", "14.25" to "Finance", "15.25" to "Finance", "17.75" to "", "20.25" to "Proton", "23.0" to null,
            ),
            folders,
        )
        val home = read.filterValues { it is FrameContent.Home }.keys
        assertEquals(setOf("0.25", "13.25", "26.25", "28.25"), home)
        assertTrue(read.values.none { it is FrameContent.Home && it.duplicateOf != null })
    }

    @Test
    fun `recording - a folder's apps leave out the dimmed labels around it and text inside icons`() {
        fun apps(time: String) = (readRecording().getValue(time) as FrameContent.OpenFolder).apps.map { it.text }
        // Covered home labels show through as fragments ("Duc", "Ide", "DR" on the phone); they are dimmed.
        assertEquals(listOf("Gmail", "Outlook", "Proton Mail"), apps("10.5"))
        // "HBO max" and "prime video" drawn in icons are not apps.
        assertEquals(
            listOf("Plex", "Netflix", "Jellyfin", "Apple TV", "HBO Max", "Moonfin", "Prime Video", "Paramount+", "VOYO Rom..."),
            apps("1.25"),
        )
        // A cut-off name that starts like a weekday is still a label.
        assertTrue("Rocket Mon..." in apps("14.25"))
        assertEquals(listOf("Proton Pass", "Proton Auth...", "Proton VPN", "Proton Drive"), apps("20.25"))
        assertEquals(listOf("Termius", "aRDP Free"), apps("17.75"))
    }

    @Test
    fun `recording - the same home page seen again is marked as a duplicate`() {
        val frames = listOf(r.frame("13.25"), r.frame("28.25"), r.frame("13.25"))
        val read = FrameReader.read(r.WIDTH, r.HEIGHT, frames)
        assertEquals(listOf(null, null, 0), read.map { (it as FrameContent.Home).duplicateOf })
    }
}
