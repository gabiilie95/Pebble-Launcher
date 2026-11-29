package com.ilieinc.harborlauncher.layoutimport.core

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LayoutMapperTest {
    private fun page(columns: Int, vararg items: Pair<Cell, String>) = SourcePage(columns, items.toList())

    private fun MappedLayout<String>.cellOf(name: String) =
        pages.flatten().first { it.item == name }.let { it.page to it.cell }

    @Test
    fun `same size grid keeps positions and keeps the glance row free on the first page only`() {
        val target = TargetGrid(columns = 5, rows = 6, hotseatSlots = 5, firstPageReservedRows = 1)
        val layout = LayoutMapper.map(
            target,
            listOf(
                page(5, Cell(0, 0) to "a", Cell(4, 2) to "b"),
                page(5, Cell(0, 0) to "c"),
            ),
        )
        assertEquals(0 to Cell(0, 1), layout.cellOf("a"))
        assertEquals(0 to Cell(4, 2), layout.cellOf("b"))
        assertEquals(1 to Cell(0, 0), layout.cellOf("c"))
    }

    @Test
    fun `fewer target columns squeeze positions proportionally`() {
        val target = TargetGrid(columns = 4, rows = 5, hotseatSlots = 4)
        val layout = LayoutMapper.map(target, listOf(page(5, Cell(0, 0) to "a", Cell(2, 0) to "b", Cell(4, 0) to "c")))
        assertEquals(Cell(0, 0), layout.cellOf("a").second)
        assertEquals(Cell(2, 0), layout.cellOf("b").second) // 2 * 3/4 = 1.5 rounds to 2
        assertEquals(Cell(3, 0), layout.cellOf("c").second)
    }

    @Test
    fun `collisions move to the nearest free cell`() {
        val target = TargetGrid(columns = 4, rows = 5, hotseatSlots = 4)
        // 5 columns into 4: columns 3 and 4 both squeeze onto 3 and 2 already taken... they must not overlap.
        val layout = LayoutMapper.map(
            target,
            listOf(page(5, Cell(0, 0) to "a", Cell(1, 0) to "b", Cell(2, 0) to "c", Cell(3, 0) to "d", Cell(4, 0) to "e")),
        )
        val cells = layout.pages[0].map { it.cell }
        assertEquals(cells.size, cells.toSet().size)
        assertEquals(5, layout.itemCount)
        // The fifth item lands next to the row, on the row below.
        assertTrue(layout.pages[0].count { it.cell.row == 0 } == 4)
    }

    @Test
    fun `items that do not fit spill onto new pages`() {
        val target = TargetGrid(columns = 2, rows = 2, hotseatSlots = 0)
        val items = (0 until 9).map { Cell(it % 3, it / 3) to "app$it" }.toTypedArray()
        val layout = LayoutMapper.map(target, listOf(page(3, *items)))
        assertEquals(9, layout.itemCount)
        assertEquals(3, layout.pages.size)
        assertEquals(listOf(4, 4, 1), layout.pages.map { it.size })
    }

    @Test
    fun `dock maps to hotseat and overflows to the workspace`() {
        val target = TargetGrid(columns = 4, rows = 4, hotseatSlots = 4)
        val dock = SourceDock(5, listOf(0 to "phone", 1 to "messages", 2 to "chrome", 3 to "camera", 4 to "maps"))
        val layout = LayoutMapper.map(target, emptyList(), dock)
        assertEquals(4, layout.hotseat.size)
        assertEquals("phone", layout.hotseat.first { it.first == 0 }.second)
        assertEquals(5, layout.itemCount)
        assertEquals(1, layout.pages.flatten().size)
    }

    @Test
    fun `sparse dock keeps slot positions`() {
        val target = TargetGrid(columns = 5, rows = 5, hotseatSlots = 5)
        val layout = LayoutMapper.map(target, emptyList(), SourceDock(5, listOf(0 to "a", 4 to "b")))
        assertEquals(listOf(0 to "a", 4 to "b"), layout.hotseat)
    }

    @Test
    fun `taller source grids squeeze rows into the space under the glance`() {
        val target = TargetGrid(columns = 5, rows = 4, hotseatSlots = 5, firstPageReservedRows = 1)
        val layout = LayoutMapper.map(target, listOf(page(5, Cell(0, 0) to "top", Cell(0, 5) to "bottom")))
        assertEquals(Cell(0, 1), layout.cellOf("top").second)
        assertEquals(Cell(0, 3), layout.cellOf("bottom").second)
    }

    @Test
    fun `random layouts never lose or overlap items`() {
        val random = Random(42)
        repeat(500) { round ->
            val target = TargetGrid(
                columns = random.nextInt(3, 7),
                rows = random.nextInt(3, 8),
                hotseatSlots = random.nextInt(0, 7),
                firstPageReservedRows = random.nextInt(0, 2),
            )
            var n = 0
            val pages = List(random.nextInt(0, 4)) {
                val cols = random.nextInt(3, 8)
                SourcePage(cols, List(random.nextInt(0, 30)) { Cell(random.nextInt(cols), random.nextInt(9)) to "p${n++}" })
            }
            val dockSlots = random.nextInt(1, 7)
            val dock = SourceDock(dockSlots, List(random.nextInt(0, dockSlots + 1)) { random.nextInt(dockSlots) to "d${n++}" })
            val layout = LayoutMapper.map(target, pages, dock)

            val all = layout.pages.flatten().map { it.item } + layout.hotseat.map { it.second }
            assertEquals((0 until n).count(), all.size, "round $round")
            assertEquals(all.size, all.toSet().size, "round $round")
            for ((index, placed) in layout.pages.withIndex()) {
                assertEquals(placed.size, placed.map { it.cell }.toSet().size, "overlap, round $round")
                val minRow = if (index == 0) target.firstPageReservedRows else 0
                assertTrue(placed.all { it.page == index && it.cell.col in 0 until target.columns && it.cell.row in minRow until target.rows })
            }
            assertEquals(layout.hotseat.size, layout.hotseat.map { it.first }.toSet().size)
            assertTrue(layout.hotseat.all { it.first in 0 until target.hotseatSlots })
        }
    }

    @Test
    fun `grid that reserves every row is rejected`() {
        assertFailsWith<IllegalArgumentException> { TargetGrid(4, 1, 4, firstPageReservedRows = 1) }
    }

    @Test
    fun `squeeze keeps or scales indices`() {
        assertEquals(3, LayoutMapper.squeeze(3, 4, 5))
        assertEquals(0, LayoutMapper.squeeze(0, 6, 4))
        assertEquals(3, LayoutMapper.squeeze(5, 6, 4))
        assertEquals(0, LayoutMapper.squeeze(7, 9, 1))
    }

    private val spans = mapOf("clock" to Span(2, 2), "contacts" to Span(4, 1), "wide" to Span(5, 2))

    private fun spanOf(item: String) = spans[item] ?: Span.ONE

    @Test
    fun `widgets keep their size and place, and apps make room for them`() {
        val target = TargetGrid(columns = 4, rows = 6, hotseatSlots = 4)
        val layout = LayoutMapper.map(
            target,
            listOf(page(4, Cell(0, 1) to "clock", Cell(1, 1) to "app", Cell(0, 3) to "contacts")),
            spanOf = ::spanOf,
        )
        val clock = layout.pages[0].first { it.item == "clock" }
        assertEquals(Cell(0, 1), clock.cell)
        assertEquals(Span(2, 2), clock.span)
        assertEquals(Span(4, 1), layout.pages[0].first { it.item == "contacts" }.span)
        // The app the clock now covers moves next to it.
        assertEquals(Cell(2, 1), layout.cellOf("app").second)
    }

    @Test
    fun `a widget wider than the target grid shrinks to fit, and one that cannot fit spills over`() {
        val target = TargetGrid(columns = 4, rows = 3, hotseatSlots = 4, firstPageReservedRows = 1)
        val layout = LayoutMapper.map(
            target,
            listOf(page(5, Cell(0, 0) to "wide", Cell(0, 2) to "clock")),
            spanOf = ::spanOf,
        )
        val wide = layout.pages[0].first { it.item == "wide" }
        assertEquals(Span(4, 2), wide.span)
        assertEquals(Cell(0, 1), wide.cell)
        // Nothing is left on page one for a 2x2, so the clock gets a page of its own.
        assertEquals(1 to Cell(0, 0), layout.cellOf("clock"))
    }
}
