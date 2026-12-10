package com.ilieinc.harborlauncher.layoutimport.core

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import org.junit.jupiter.api.Assumptions.assumeTrue

class SamsungScreenshotsTest {
    private val f = SamsungScreenshotsFixture

    private fun checkFrames(read: List<FrameContent>, columns: Int) {
        val home = assertIs<FrameContent.Home>(read[0])
        assertEquals(columns, home.grid.columns)
        // Widget text can land on the grid too ("Set to current location"); the matcher drops it later.
        val apps = home.grid.labels.filter { it.text in f.homeApps }
        val row = apps.first().cell.row
        assertEquals(f.homeApps.mapIndexed { col, name -> name to Cell(col, row) }.toMap(), apps.associate { it.text to it.cell })

        val folder = assertIs<FrameContent.OpenFolder>(read[1])
        assertEquals("Google", folder.name)
        assertEquals(3, folder.columns)
        assertEquals(f.folderApps, folder.apps.map { it.text })
        assertEquals(listOf(Cell(0, 0), Cell(1, 0), Cell(2, 0), Cell(0, 1), Cell(1, 1), Cell(2, 1), Cell(0, 2)), folder.apps.map { it.cell })
    }

    @Test
    fun `cover screen - a One UI folder, titled above its panel, is read as an opened folder`() {
        checkFrames(FrameReader.read(f.COVER_WIDTH, f.COVER_HEIGHT, f.cover), columns = 4)
    }

    @Test
    fun `inner screen - the folder does not skew the home grid, which has 8 columns`() {
        checkFrames(FrameReader.read(f.INNER_WIDTH, f.INNER_HEIGHT, f.inner), columns = 8)
    }

    @Test
    fun `a lone home page is not taken for a folder`() {
        assertIs<FrameContent.Home>(FrameReader.read(f.COVER_WIDTH, f.COVER_HEIGHT, listOf(f.cover[0])).single())
        assertIs<FrameContent.Home>(FrameReader.read(f.INNER_WIDTH, f.INNER_HEIGHT, listOf(f.inner[0])).single())
    }

    /** Widgets on the real cover screenshot, when it is on disk (HARBOR_SAMSUNG_SAMPLES=dir with home.jpg). */
    @Test
    fun `cover screen - the weather widget is one widget`() {
        val dir = System.getenv("HARBOR_SAMSUNG_SAMPLES")?.let(::File)
        assumeTrue(dir != null && File(dir, "home.jpg").exists())
        val home = FrameReader.read(f.COVER_WIDTH, f.COVER_HEIGHT, f.cover)[0] as FrameContent.Home
        // Only labels that matched an app hold their cell ([ScreenshotAnalyzer] drops the rest).
        val appLabels = home.grid.labels.filter { it.text in f.homeApps }
        val apps = appLabels.map { it.cell }.toSet()
        val labelBoxes = appLabels.map { it.labelBox }.toSet()
        val text = f.cover[0].flatMap { GridDetector.splitAtGaps(it.words) }
            .filter { it.box.centerY > f.COVER_HEIGHT * 0.05f }
            .filterNot { line -> labelBoxes.any { it.left <= line.box.centerX && line.box.centerX <= it.right && it.top <= line.box.centerY && line.box.centerY <= it.bottom } }
        val rows = appLabels.maxOf { it.cell.row } + 1
        val found = WidgetRegions.find(SampleRaster.load(File(dir, "home.jpg")), home.grid.geometry, rows, apps, text)
        println("rows $rows: " + found.joinToString { "${it.cell} ${it.spanX}x${it.spanY} ${it.text}" })
        assertEquals(1, found.size)
        assertEquals(Cell(0, 0), found.single().cell)
        assertEquals(4, found.single().spanX)
        assertEquals(2, found.single().spanY)
    }
}
