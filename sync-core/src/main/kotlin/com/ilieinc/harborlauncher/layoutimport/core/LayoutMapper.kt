package com.ilieinc.harborlauncher.layoutimport.core

import kotlin.math.abs
import kotlin.math.roundToInt

/** The home screen grid of this device. */
data class TargetGrid(
    val columns: Int,
    val rows: Int,
    val hotseatSlots: Int,
    /** Rows at the top of the first page taken by At a Glance / the search widget. */
    val firstPageReservedRows: Int = 0,
) {
    init {
        require(columns > 0 && rows > 0 && hotseatSlots >= 0) { "bad grid $this" }
        require(firstPageReservedRows in 0 until rows) { "reserved rows must leave room: $this" }
    }
}

/**
 * One screenshot's items, in the screenshot's own grid. [rows] is the source grid's height when
 * known (all pages of one phone share it); otherwise the lowest item decides.
 */
data class SourcePage<T>(val columns: Int, val items: List<Pair<Cell, T>>, val rows: Int? = null)

/** The dock as seen on a screenshot: [slots] positions, some of them filled. */
data class SourceDock<T>(val slots: Int, val items: List<Pair<Int, T>>)

/** How many cells an item covers. */
data class Span(val x: Int, val y: Int) {
    companion object {
        val ONE = Span(1, 1)
    }
}

/** [cell] is the top-left cell of the item, which covers [span] cells. */
data class PlacedItem<T>(val page: Int, val cell: Cell, val item: T, val span: Span = Span.ONE)

data class MappedLayout<T : Any>(val pages: List<List<PlacedItem<T>>>, val hotseat: List<Pair<Int, T>>) {
    val itemCount: Int get() = pages.sumOf { it.size } + hotseat.size
}

/**
 * Maps items read off screenshots onto this device's grid. Positions are kept where they fit;
 * a smaller target grid squeezes them proportionally, collisions move to the nearest free cell,
 * and whatever does not fit spills onto extra pages, so no item is ever dropped. Items larger than
 * a cell (widgets) are placed first, since they are the hardest to fit, and shrink only when the
 * target grid is smaller than they are.
 */
object LayoutMapper {
    fun <T : Any> map(
        target: TargetGrid,
        pages: List<SourcePage<T>>,
        dock: SourceDock<T>? = null,
        spanOf: (T) -> Span = { Span.ONE },
    ): MappedLayout<T> {
        val output = mutableListOf<Page<T>>()
        val overflow = mutableListOf<Pair<T, Span>>()

        fun reserved(page: Int) = if (page == 0) target.firstPageReservedRows else 0
        fun newPage(index: Int) = Page<T>(target.columns, target.rows, reserved(index))
        fun fit(span: Span, page: Page<T>) = Span(span.x.coerceIn(1, target.columns), span.y.coerceIn(1, target.rows - page.firstRow))

        pages.forEachIndexed { pageIndex, source ->
            val page = newPage(pageIndex)
            output += page
            val lowest = (source.items.maxOfOrNull { it.first.row + spanOf(it.second).y - 1 } ?: -1) + 1
            val sourceRows = maxOf(source.rows ?: 0, lowest)
            val ordered = source.items.sortedWith(
                compareBy<Pair<Cell, T>>({ spanOf(it.second).let { s -> if (s.x * s.y > 1) 0 else 1 } }, { it.first.row }, { it.first.col }),
            )
            for ((cell, item) in ordered) {
                val span = fit(spanOf(item), page)
                val col = squeeze(cell.col.coerceAtLeast(0), source.columns, target.columns).coerceAtMost(target.columns - span.x)
                // Every page maps rows the same way, so pages stay aligned with each other. On the
                // first page the old launcher's own At a Glance row usually lines up with ours.
                val row = squeeze(cell.row.coerceAtLeast(0), sourceRows, target.rows).coerceAtLeast(page.firstRow).coerceAtMost(target.rows - span.y)
                val free = page.nearestFree(Cell(col, row), span)
                if (free == null) overflow += item to span else page.put(free, item, span)
            }
        }

        val hotseat = MutableList<T?>(target.hotseatSlots) { null }
        if (dock != null) {
            for ((index, item) in dock.items.sortedBy { it.first }) {
                if (target.hotseatSlots == 0) {
                    overflow += item to Span.ONE
                    continue
                }
                val slot = squeeze(index.coerceAtLeast(0), dock.slots, target.hotseatSlots)
                val free = hotseat.indices.filter { hotseat[it] == null }.minByOrNull { abs(it - slot) }
                if (free == null) overflow += item to Span.ONE else hotseat[free] = item
            }
        }

        // Spill-over fills extra pages in reading order.
        for ((item, wanted) in overflow) {
            var placed = false
            for ((pageIndex, page) in output.withIndex()) {
                if (pageIndex < pages.size) continue
                val span = fit(wanted, page)
                val cell = page.firstFree(span) ?: continue
                page.put(cell, item, span)
                placed = true
                break
            }
            if (!placed) {
                val page = newPage(output.size)
                output += page
                val span = fit(wanted, page)
                page.put(page.firstFree(span)!!, item, span)
            }
        }

        val mappedPages = output.mapIndexed { pageIndex, page ->
            page.placed.sortedWith(compareBy({ it.first.row }, { it.first.col })).map { (cell, item, span) -> PlacedItem(pageIndex, cell, item, span) }
        }
        return MappedLayout(mappedPages, hotseat.withIndex().mapNotNull { (i, item) -> item?.let { i to it } })
    }

    /** Keeps [index] when the target is at least as large, otherwise scales it into range. */
    internal fun squeeze(index: Int, sourceSize: Int, targetSize: Int): Int {
        if (targetSize <= 1) return 0
        if (sourceSize <= targetSize) return index.coerceAtMost(targetSize - 1)
        return (index * (targetSize - 1).toFloat() / (sourceSize - 1)).roundToInt().coerceIn(0, targetSize - 1)
    }

    private class Page<T>(val columns: Int, val rows: Int, val firstRow: Int) {
        private val taken = Array(rows) { BooleanArray(columns) }
        val placed = mutableListOf<Triple<Cell, T, Span>>()

        fun fits(cell: Cell, span: Span): Boolean {
            if (cell.row < firstRow || cell.col < 0 || cell.col + span.x > columns || cell.row + span.y > rows) return false
            for (r in cell.row until cell.row + span.y) for (c in cell.col until cell.col + span.x) if (taken[r][c]) return false
            return true
        }

        fun put(cell: Cell, item: T, span: Span) {
            for (r in cell.row until cell.row + span.y) for (c in cell.col until cell.col + span.x) taken[r][c] = true
            placed += Triple(cell, item, span)
        }

        fun nearestFree(want: Cell, span: Span): Cell? {
            if (fits(want, span)) return want
            var best: Cell? = null
            var bestDistance = Int.MAX_VALUE
            for (row in firstRow until rows) for (col in 0 until columns) {
                val cell = Cell(col, row)
                if (!fits(cell, span)) continue
                val distance = abs(row - want.row) + abs(col - want.col)
                // Ties prefer the same row, then later cells, so a pushed item keeps reading order.
                val better = distance < bestDistance ||
                    (distance == bestDistance && best != null && (row == want.row && best.row != want.row))
                if (better) {
                    best = cell
                    bestDistance = distance
                }
            }
            return best
        }

        fun firstFree(span: Span): Cell? {
            for (row in firstRow until rows) for (col in 0 until columns) {
                if (fits(Cell(col, row), span)) return Cell(col, row)
            }
            return null
        }
    }
}
