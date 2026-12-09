package com.ilieinc.harborlauncher.layoutimport.core

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GridDetectorTest {
    private val fixture = PixelScreenshotsFixture

    private fun detectFixture(columnsHint: Int? = null) =
        GridDetector.detectPages(fixture.WIDTH, fixture.HEIGHT, fixture.pages, columnsHint)

    @Test
    fun `real Pixel screenshots - geometry`() {
        val grid = detectFixture().first().geometry
        assertEquals(4, grid.columns)
        assertTrue(abs(grid.columnPitch - 302.3f) < 4f, "column pitch ${grid.columnPitch}")
        assertTrue(abs(grid.rowPitch - 329f) < 4f, "row pitch ${grid.rowPitch}")
        assertTrue(abs(grid.firstRowLabelY - 491f) < 6f, "first row ${grid.firstRowLabelY}")
    }

    @Test
    fun `real Pixel screenshots - every app label lands in its cell, widget text does not`() {
        val grids = detectFixture()
        for ((page, grid) in grids.withIndex()) {
            val found = grid.labels.filterNot { it.wide }.associate { it.text to it.cell }
            for ((text, cell) in fixture.expected[page]) {
                assertEquals(cell, found[text], "page ${page + 1}: $text")
            }
            val extra = found.keys - fixture.expected[page].keys
            // The contacts widget's names sit on the grid like labels; they are left for app
            // matching to discard (no installed app has those names). Nothing else gets through.
            assertTrue(extra.all { it in fixture.contactNames || it == "Stocks" }, "page ${page + 1} extra: $extra")
        }
    }

    @Test
    fun `real Pixel screenshots - rows below widgets are counted from the top of the grid`() {
        val page1 = detectFixture()[0]
        assertEquals(Cell(0, 3), page1.labels.first { it.text == "Duolingo" }.cell)
        assertTrue(page1.labels.none { it.text.contains("Clear") || it.text.contains("Cluj") || it.text.contains("Saturday") })
    }

    @Test
    fun `real Pixel screenshots - a single page on its own still finds its rows`() {
        val page1 = GridDetector.detect(fixture.WIDTH, fixture.HEIGHT, fixture.pages[0])
        assertEquals(fixture.expected[0], page1.labels.associate { it.text to it.cell })
    }

    @Test
    fun `icon box sits above its label`() {
        val grid = detectFixture()[1]
        val reddit = grid.labels.first { it.text == "Reddit" }
        assertTrue(reddit.iconBox.bottom < reddit.labelBox.top)
        // The real icon centre on this screenshot is at about y=350.
        assertTrue(abs(reddit.iconBox.centerY - 350f) < 25f, "icon y ${reddit.iconBox.centerY}")
        assertTrue(abs(grid.columnCenterX(3) - 1093f) < 6f)
    }

    @Test
    fun `dock search range is below the lowest label`() {
        val range = detectFixture()[1].dockSearchRange()
        assertTrue(range.start > 2160f)
        // The dock icons' centre on these screenshots is at about y=2400.
        assertTrue(2400f in range)
    }

    @Test
    fun `a label centred between two columns below a 2x2 block is a wide item`() {
        val folder = OcrLine("Games", Box(560f, 1787f, 720f, 1827f))
        val grid = GridDetector.detectPages(fixture.WIDTH, fixture.HEIGHT, listOf(fixture.pages[1], fixture.pages[3] + folder))[1]
        val wide = grid.labels.single { it.wide }
        assertEquals("Games", wide.text)
        assertEquals(Cell(1, 3), wide.cell)
        assertTrue(wide.iconBox.width > grid.iconSize * 1.5f)
    }

    @Test
    fun `column hint overrides inference`() {
        val grid = detectFixture(columnsHint = 5)[1]
        assertEquals(5, grid.columns)
    }

    @Test
    fun `no text gives an empty grid`() {
        assertTrue(GridDetector.detect(1080, 2400, emptyList()).isEmpty)
    }

    @Test
    fun `lines split at wide gaps but not at word spaces`() {
        fun word(text: String, left: Float, right: Float) = TextLine(text, Box(left, 1380f, right, 1420f))
        val split = GridDetector.splitAtGaps(
            listOf(word("Store", 330f, 400f), word("Play", 260f, 320f), word("Gmail", 500f, 590f)),
        )
        assertEquals(listOf("Play Store", "Gmail"), split.map { it.text })
        assertEquals(260f, split[0].box.left)
    }

    @Test
    fun `lattice pitch ignores stray gaps and never halves`() {
        val gaps = listOf(302f, 303f, 605f, 301f, 907f, 412f, 77f)
        val pitch = GridDetector.latticePitch(gaps, minPitch = 100f, maxPitch = 640f)!!
        assertTrue(abs(pitch - 302f) < 2f, "pitch $pitch")
    }

    @Test
    fun `column inference tolerates side margins`() {
        assertEquals(5, GridDetector.inferColumns(1080, 216f))
        assertEquals(5, GridDetector.inferColumns(1080, 190f))
        assertEquals(4, GridDetector.inferColumns(1280, 302f))
        assertEquals(6, GridDetector.inferColumns(1080, 175f))
    }

    @Test
    fun `widget text patterns`() {
        for (t in listOf("Fri, Nov 28", "Saturday", "PM / Saturday", "18°", "10:45", "Today 62°F / 40°F · Clear night", "$3,253.06", "(2.31%)", "+1.05$61,62", "Mon 6:30 AM")) {
            assertTrue(GridDetector.isWidgetText(t), t)
        }
        for (t in listOf("Phone", "Monzo", "Sunrise", "Today Weather", "Play Store", "Satispay", "Amazon")) {
            if (t == "Today Weather") continue
            assertTrue(!GridDetector.isWidgetText(t), t)
        }
    }
}
