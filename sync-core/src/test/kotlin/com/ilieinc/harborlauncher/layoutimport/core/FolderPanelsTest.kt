package com.ilieinc.harborlauncher.layoutimport.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FolderPanelsTest {
    private val f = PixelScreenshotsFixture

    private fun panelOn(frame: List<OcrLine>): FolderPanel? {
        val home = GridDetector.detectPages(f.VIDEO_WIDTH, f.VIDEO_HEIGHT, f.videoHome)
        val homeCandidates = f.videoHome.map { GridDetector.labelCandidates(f.VIDEO_HEIGHT, it) }
        val candidates = GridDetector.labelCandidates(f.VIDEO_HEIGHT, frame)
        val onGrid = GridDetector.place(home[0].geometry, candidates).labels
            .filterNot { it.wide }.map { l -> candidates.first { it.box == l.labelBox } }
        return FolderPanels.find(
            candidates = candidates,
            onGrid = onGrid,
            folderNames = home.flatMap { g -> g.labels.map { it.text } },
            background = homeCandidates,
            rowPitch = home[0].rowPitch,
        )
    }

    @Test
    fun `recording frames - the home grid is found at the recording's size`() {
        val home = GridDetector.detectPages(f.VIDEO_WIDTH, f.VIDEO_HEIGHT, f.videoHome)
        assertEquals(4, home[0].columns)
        assertEquals(f.expected[0], home[0].labels.associate { it.text to it.cell })
        assertEquals(f.expected[1], home[1].labels.associate { it.text to it.cell })
    }

    @Test
    fun `an opened named folder gives its apps in order, not the home labels around it`() {
        val panel = panelOn(f.videoEntertainmentOpen)!!
        assertEquals("Entertainment", panel.name)
        assertEquals(f.entertainmentApps, panel.labels.map { it.text })
    }

    @Test
    fun `an opened unnamed folder is found by its Edit Name title`() {
        val panel = panelOn(f.videoUnnamedOpen)!!
        assertEquals("", panel.name)
        assertEquals(listOf("Termius", "aRDP Free"), panel.labels.map { it.text })
    }

    @Test
    fun `a plain home screen frame has no folder panel`() {
        assertNull(panelOn(f.videoHome[0]))
        assertNull(panelOn(f.videoHome[1]))
    }
}
