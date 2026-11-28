package app.lawnchair.layoutimport.core

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GridDetectorTest {
    private val width = 1080
    private val height = 2400
    private val pitch = 196f
    private val x0 = width / 2f - 2 * pitch // 5 centred columns with side margins
    private val labelHeight = 40f

    private fun label(text: String, col: Int, rowY: Float, textWidth: Float = 120f): TextLine {
        val cx = x0 + col * pitch
        return TextLine(text, Box(cx - textWidth / 2, rowY - labelHeight / 2, cx + textWidth / 2, rowY + labelHeight / 2))
    }

    private fun pixelLikeScreen(): List<TextLine> = listOf(
        // Status bar clock and At a Glance: never labels.
        TextLine("9:41", Box(60f, 30f, 160f, 70f)),
        TextLine("Fri, Nov 28", Box(80f, 260f, 420f, 330f)),
        TextLine("12 °C", Box(80f, 340f, 220f, 380f)),
        // Row 0 has a gap in column 1, row 2 is skipped entirely, row 3 has two apps.
        label("Photos", 0, 1400f),
        label("Gmail", 2, 1400f),
        label("Maps", 3, 1400f),
        label("YouTube", 4, 1400f),
        label("Calendar", 0, 1680f),
        label("Clock", 1, 1680f),
        label("Settings", 2, 1680f),
        label("Play Store", 3, 2240f, 170f),
        label("Files", 4, 2240f),
    )

    @Test
    fun `finds columns, rows and cells, skipping status bar and glance text`() {
        val grid = GridDetector.detect(width, height, pixelLikeScreen())
        assertEquals(5, grid.columns)
        assertTrue(abs(grid.columnPitch - pitch) < 2f, "pitch ${grid.columnPitch}")
        assertTrue(abs(grid.rowPitch - 280f) < 2f, "row pitch ${grid.rowPitch}")
        val cells = grid.labels.associate { it.text to it.cell }
        assertEquals(
            mapOf(
                "Photos" to Cell(0, 0), "Gmail" to Cell(2, 0), "Maps" to Cell(3, 0), "YouTube" to Cell(4, 0),
                "Calendar" to Cell(0, 1), "Clock" to Cell(1, 1), "Settings" to Cell(2, 1),
                "Play Store" to Cell(3, 3), "Files" to Cell(4, 3),
            ),
            cells,
        )
    }

    @Test
    fun `icon box sits above its label and column centres line up`() {
        val grid = GridDetector.detect(width, height, pixelLikeScreen())
        val photos = grid.labels.first { it.text == "Photos" }
        assertTrue(photos.iconBox.bottom < photos.labelBox.top)
        assertTrue(abs(photos.iconBox.centerX - photos.labelBox.centerX) < 0.5f)
        assertTrue(abs(grid.columnCenterX(3) - (x0 + 3 * pitch)) < 5f)
    }

    @Test
    fun `dock search range is below the lowest label and on screen`() {
        val grid = GridDetector.detect(width, height, pixelLikeScreen())
        val range = grid.dockSearchRange()
        assertTrue(range.start > 2260f)
        assertTrue(range.endInclusive <= height.toFloat())
    }

    @Test
    fun `column hint overrides inference`() {
        val grid = GridDetector.detect(width, height, pixelLikeScreen(), columnsHint = 4)
        assertEquals(4, grid.columns)
        assertTrue(grid.labels.all { it.cell.col in 0..3 })
    }

    @Test
    fun `a single label still gets a sane grid`() {
        val grid = GridDetector.detect(width, height, listOf(label("Phone", 2, 1500f)))
        assertEquals(5, grid.columns)
        assertEquals(Cell(2, 0), grid.labels.single().cell)
    }

    @Test
    fun `no text gives an empty grid`() {
        val grid = GridDetector.detect(width, height, emptyList())
        assertTrue(grid.isEmpty)
    }

    @Test
    fun `column inference tolerates side margins`() {
        assertEquals(5, GridDetector.inferColumns(1080, 216f)) // no margins
        assertEquals(5, GridDetector.inferColumns(1080, 190f)) // margins of about half a cell
        assertEquals(4, GridDetector.inferColumns(1080, 250f))
        assertEquals(6, GridDetector.inferColumns(1080, 175f))
    }

    @Test
    fun `glance text patterns`() {
        assertTrue(GridDetector.isGlanceText("Fri, Nov 28"))
        assertTrue(GridDetector.isGlanceText("Saturday 29"))
        assertTrue(GridDetector.isGlanceText("18°"))
        assertTrue(GridDetector.isGlanceText("10:45"))
        assertTrue(!GridDetector.isGlanceText("Phone"))
        assertTrue(!GridDetector.isGlanceText("Monzo"))
    }

    @Test
    fun `words merge into labels but not across grid cells`() {
        fun word(text: String, left: Float, right: Float, y: Float = 1400f) =
            TextLine(text, Box(left, y - 20f, right, y + 20f))
        val merged = GridDetector.mergeWords(
            listOf(
                word("Store", 330f, 400f), word("Play", 260f, 320f), // a word space apart, out of order
                word("Gmail", 500f, 590f), // a cell gap away
                word("Files", 100f, 170f, y = 1680f),
            ),
        )
        assertEquals(listOf("Play Store", "Gmail", "Files"), merged.map { it.text })
        assertEquals(260f, merged[0].box.left)
        assertEquals(400f, merged[0].box.right)
    }
}
