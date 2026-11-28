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

data class PlacedItem<T>(val page: Int, val cell: Cell, val item: T)

data class MappedLayout<T : Any>(val pages: List<List<PlacedItem<T>>>, val hotseat: List<Pair<Int, T>>) {
    val itemCount: Int get() = pages.sumOf { it.size } + hotseat.size
}

/**
 * Maps items read off screenshots onto this device's grid. Positions are kept where they fit;
 * a smaller target grid squeezes them proportionally, collisions move to the nearest free cell,
 * and whatever does not fit spills onto extra pages, so no item is ever dropped.
 */
object LayoutMapper {
    fun <T : Any> map(target: TargetGrid, pages: List<SourcePage<T>>, dock: SourceDock<T>? = null): MappedLayout<T> {
        val output = mutableListOf<MutableList<MutableList<T?>>>()
        val overflow = mutableListOf<T>()

        fun newPage(): MutableList<MutableList<T?>> = MutableList(target.rows) { MutableList<T?>(target.columns) { null } }
        fun reserved(page: Int) = if (page == 0) target.firstPageReservedRows else 0

        pages.forEachIndexed { pageIndex, source ->
            val grid = newPage()
            output += grid
            val firstRow = reserved(pageIndex)
            val lowest = (source.items.maxOfOrNull { it.first.row } ?: -1) + 1
            val sourceRows = maxOf(source.rows ?: 0, lowest)
            val ordered = source.items.sortedWith(compareBy({ it.first.row }, { it.first.col }))
            for ((cell, item) in ordered) {
                val col = squeeze(cell.col.coerceAtLeast(0), source.columns, target.columns)
                // Every page maps rows the same way, so pages stay aligned with each other. On the
                // first page the old launcher's own At a Glance row usually lines up with ours.
                val row = squeeze(cell.row.coerceAtLeast(0), sourceRows, target.rows).coerceAtLeast(firstRow)
                val free = nearestFree(grid, Cell(col, row), firstRow)
                if (free == null) overflow += item else grid[free.row][free.col] = item
            }
        }

        val hotseat = MutableList<T?>(target.hotseatSlots) { null }
        if (dock != null) {
            for ((index, item) in dock.items.sortedBy { it.first }) {
                if (target.hotseatSlots == 0) {
                    overflow += item
                    continue
                }
                val slot = squeeze(index.coerceAtLeast(0), dock.slots, target.hotseatSlots)
                val free = hotseat.indices.filter { hotseat[it] == null }.minByOrNull { abs(it - slot) }
                if (free == null) overflow += item else hotseat[free] = item
            }
        }

        // Spill-over fills extra pages in reading order.
        for (item in overflow) {
            var placed = false
            for ((pageIndex, grid) in output.withIndex()) {
                if (pageIndex < pages.size) continue
                val cell = firstFree(grid, reserved(pageIndex)) ?: continue
                grid[cell.row][cell.col] = item
                placed = true
                break
            }
            if (!placed) {
                val grid = newPage()
                output += grid
                val cell = firstFree(grid, reserved(output.lastIndex))!!
                grid[cell.row][cell.col] = item
            }
        }

        val mappedPages = output.mapIndexed { pageIndex, grid ->
            buildList {
                for (row in grid.indices) for (col in grid[row].indices) {
                    grid[row][col]?.let { add(PlacedItem(pageIndex, Cell(col, row), it)) }
                }
            }
        }
        return MappedLayout(mappedPages, hotseat.withIndex().mapNotNull { (i, item) -> item?.let { i to it } })
    }

    /** Keeps [index] when the target is at least as large, otherwise scales it into range. */
    internal fun squeeze(index: Int, sourceSize: Int, targetSize: Int): Int {
        if (targetSize <= 1) return 0
        if (sourceSize <= targetSize) return index.coerceAtMost(targetSize - 1)
        return (index * (targetSize - 1).toFloat() / (sourceSize - 1)).roundToInt().coerceIn(0, targetSize - 1)
    }

    private fun <T> nearestFree(grid: List<List<T?>>, want: Cell, firstRow: Int): Cell? {
        if (grid[want.row][want.col] == null) return want
        var best: Cell? = null
        var bestDistance = Int.MAX_VALUE
        for (row in firstRow until grid.size) for (col in grid[row].indices) {
            if (grid[row][col] != null) continue
            val distance = abs(row - want.row) + abs(col - want.col)
            // Ties prefer the same row, then later cells, so a pushed item keeps reading order.
            val better = distance < bestDistance ||
                (distance == bestDistance && best != null && (row == want.row && best.row != want.row))
            if (better) {
                best = Cell(col, row)
                bestDistance = distance
            }
        }
        return best
    }

    private fun <T> firstFree(grid: List<List<T?>>, firstRow: Int): Cell? {
        for (row in firstRow until grid.size) for (col in grid[row].indices) {
            if (grid[row][col] == null) return Cell(col, row)
        }
        return null
    }
}
