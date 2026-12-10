package com.ilieinc.harborlauncher.layoutimport.core

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A screenshot scaled down for layout analysis: [pixels] are 0xRRGGBB, row by row, and [scale] is
 * raster pixels per screenshot pixel.
 */
class Raster(val width: Int, val height: Int, val pixels: IntArray, val scale: Float) {
    init {
        require(pixels.size == width * height) { "pixels do not match ${width}x$height" }
    }

    operator fun get(x: Int, y: Int): Int = pixels[y * width + x]
}

/** A widget found on a home screen page: its top-left [cell], its size in cells and where it is drawn. */
data class WidgetRegion(
    val cell: Cell,
    val spanX: Int,
    val spanY: Int,
    /** The widget's cells, in screenshot pixels. */
    val box: Box,
    /** Text read inside it, top to bottom. */
    val text: List<String>,
)

/**
 * Finds widgets on a home screen page. Launchers since Android 12 draw a widget on a rounded
 * container, whose straight edges run across a whole cell or more; app icons and wallpaper art
 * rarely make lines that long and that straight. Cells that hold no app and show such edges or
 * text belong to a widget. A block of such cells is cut into the rectangles that container edges
 * frame best, so two widgets side by side come out as two.
 *
 * The page's At a Glance (date and weather at the top, with no container) is not a widget.
 */
object WidgetRegions {
    /** Where [cell] is on the screenshot: from above its icon to below its label, a column wide. */
    fun cellBox(geometry: GridGeometry, rows: Int, cell: Cell): Box = Cells(geometry, rows).box(cell)

    /** Channel difference across an edge, over 0..255. */
    private const val EDGE_CONTRAST = 30

    /** What At a Glance shows: the date, the weather. */
    private val glanceText = Regex("""\b(mon|tue|wed|thu|fri|sat|sun)[a-z]*,|°|\b(today|tonight|tomorrow)\b""", RegexOption.IGNORE_CASE)

    /** A straight edge must run at least this share of a cell. */
    private const val LONG_EDGE = 0.45f

    fun find(raster: Raster, geometry: GridGeometry, rows: Int, apps: Set<Cell>, allText: List<TextLine>): List<WidgetRegion> {
        if (rows <= 0) return emptyList()
        val edges = Edges.of(raster, (geometry.columnPitch * raster.scale * LONG_EDGE).roundToInt().coerceAtLeast(4))
        val cells = Cells(geometry, rows)

        val longEdge = geometry.columnPitch * raster.scale * LONG_EDGE
        // At a Glance: date and weather, left-aligned at the top of the page, on the wallpaper. Its
        // text says nothing about widgets.
        val topRow = cells.box(Cell(0, 0))
        val text = allText.filterNot {
            it.box.centerY in topRow.top..topRow.bottom && it.box.left < topRow.left + geometry.columnPitch * 0.5f && glanceText.containsMatchIn(it.text)
        }
        val busy = HashSet<Cell>()
        for (row in 0 until rows) {
            for (col in 0 until geometry.columns) {
                val cell = Cell(col, row)
                if (cell in apps) continue
                val box = cells.box(cell)
                val hasText = text.any { it.box.centerX in box.left..box.right && it.box.centerY in box.top..box.bottom }
                if (hasText || edges.longEdgePixels(raster.rect(box)) >= longEdge) busy += cell
            }
        }

        val found = mutableListOf<WidgetRegion>()
        for (component in components(busy)) {
            val c0 = component.minOf { it.col }
            val c1 = component.maxOf { it.col }
            val r0 = component.minOf { it.row }
            val r1 = component.maxOf { it.row }
            for (rect in Partition(edges, cells, raster, geometry, busy, apps, text).best(CellRect(c0, r0, c1, r1)).rects) {
                val cellsIn = rect.cells().filter { it in busy }
                if (cellsIn.isEmpty()) continue
                // Trim to the busy cells: a split can leave an empty row or column at a side.
                val tight = framed(CellRect(cellsIn.minOf { it.col }, cellsIn.minOf { it.row }, cellsIn.maxOf { it.col }, cellsIn.maxOf { it.row }), edges, cells, raster, geometry)
                if (tight.cells().any { it in apps }) continue
                val box = cells.box(tight)
                val inside = text.filter { it.box.centerX in box.left..box.right && it.box.centerY in box.top..box.bottom }
                    .sortedWith(compareBy({ it.box.top }, { it.box.left }))
                val sides = edges.containerSides(raster.rect(box), geometry, raster.scale)
                val area = tight.width * tight.height
                val isWidget = when {
                    // A lone cell framed on every side; a single cell of wallpaper art seldom is.
                    area == 1 -> sides >= 4
                    else -> sides >= 2 || (inside.size >= 2 && (sides >= 1 || edges.longEdgePixels(raster.rect(box)) >= longEdge))
                }
                if (isWidget) found += WidgetRegion(Cell(tight.left, tight.top), tight.width, tight.height, box, inside.map { it.text })
            }
        }
        return found.sortedWith(compareBy({ it.cell.row }, { it.cell.col }))
    }

    /** Cells as rectangles in screenshot pixels: a row runs from above its icon to below its label. */
    internal class Cells(private val g: GridGeometry, private val rows: Int) {
        private val contentHeight = g.labelHeight * (1f + GridGeometry.LABEL_GAP) + g.iconSize

        fun bottom(row: Int): Float = g.labelCenterY(row) + g.labelHeight / 2f + (g.rowPitch - contentHeight) / 2f
        fun top(row: Int): Float = bottom(row) - g.rowPitch
        fun left(col: Int): Float = g.columnCenterX(col) - g.columnPitch / 2f
        fun right(col: Int): Float = g.columnCenterX(col) + g.columnPitch / 2f

        fun box(cell: Cell) = Box(left(cell.col), top(cell.row), right(cell.col), bottom(cell.row))
        fun box(rect: CellRect) = Box(left(rect.left), top(rect.top), right(rect.right), bottom(rect.bottom))
    }

    /** Inclusive cell bounds. */
    /**
     * A rectangle open on a side (wallpaper art next to a widget made the cells there busy) shrunk
     * by a row or column at a time while that frames it on every side.
     */
    private fun framed(rect: CellRect, edges: Edges, cells: Cells, raster: Raster, geometry: GridGeometry): CellRect {
        fun sides(r: CellRect) = edges.containerSides(raster.rect(cells.box(r)), geometry, raster.scale)
        var current = rect
        while (sides(current) < 4) {
            val shrunk = listOfNotNull(
                current.copy(bottom = current.bottom - 1).takeIf { current.height > 1 },
                current.copy(top = current.top + 1).takeIf { current.height > 1 },
                current.copy(right = current.right - 1).takeIf { current.width > 1 },
                current.copy(left = current.left + 1).takeIf { current.width > 1 },
            ).firstOrNull { sides(it) == 4 } ?: break
            current = shrunk
        }
        return current
    }

    internal data class CellRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width get() = right - left + 1
        val height get() = bottom - top + 1
        fun cells() = (top..bottom).flatMap { row -> (left..right).map { Cell(it, row) } }
    }

    /**
     * Cuts a block of busy cells into widgets: of every way to cut it into rectangles along cell
     * boundaries, the one whose rectangles are best framed by container edges. Each extra piece
     * costs a little, so a widget's own divider lines do not cut it up, while two containers side
     * by side, each framed on all sides, beat one rectangle framed on two.
     */
    private class Partition(
        private val edges: Edges,
        private val cells: Cells,
        private val raster: Raster,
        private val geometry: GridGeometry,
        private val busy: Set<Cell>,
        private val apps: Set<Cell>,
        private val text: List<TextLine>,
    ) {
        class Result(val score: Float, val rects: List<CellRect>)

        private val memo = HashMap<CellRect, Result>()

        fun best(rect: CellRect): Result = memo.getOrPut(rect) {
            val busyCells = rect.cells().count { it in busy }
            // Leaving a block out (stray edges, not a widget) is always possible.
            val dropped = Result(0f, emptyList())
            if (busyCells == 0) return@getOrPut dropped
            val emptyCells = rect.width * rect.height - busyCells
            var best = if (rect.cells().any { it in apps }) {
                dropped
            } else {
                val sides = edges.containerSides(raster.rect(cells.box(rect)), geometry, raster.scale)
                val divided = (rect.left + 1..rect.right).any { dividesSideBySide(rect, it) || dividesAt(rect, it, horizontal = false) } ||
                    (rect.top + 1..rect.bottom).any { dividesAt(rect, it, horizontal = true) }
                val textCells = rect.cells().count { cell -> val b = cells.box(cell); textIn(rect).any { it.box.centerX in b.left..b.right && it.box.centerY in b.top..b.bottom } }
                val score = sides / 4f * busyCells + TEXT_CELL_VALUE * textCells - EMPTY_CELL_COST * emptyCells - PIECE_COST
                val whole = Result(score - if (divided) busyCells * 0.5f else 0f, listOf(rect))
                if (whole.score > dropped.score) whole else dropped
            }
            val splits = (rect.top + 1..rect.bottom).filterNot { textAcrossRow(rect, it) }
                .map { b -> CellRect(rect.left, rect.top, rect.right, b - 1) to CellRect(rect.left, b, rect.right, rect.bottom) } +
                (rect.left + 1..rect.right).filterNot { textAcrossColumn(rect, it) }
                    .map { b -> CellRect(rect.left, rect.top, b - 1, rect.bottom) to CellRect(b, rect.top, rect.right, rect.bottom) }
            for ((a, b) in splits) {
                val ra = best(a)
                val rb = best(b)
                val score = ra.score + rb.score
                if (score > best.score) best = Result(score, ra.rects + rb.rects)
            }
            best
        }

        private fun textIn(rect: CellRect): List<TextLine> {
            val box = cells.box(rect)
            return text.filter { it.box.centerX in box.left..box.right && it.box.centerY in box.top..box.bottom }
        }

        /**
         * Text that holds together across the top of row [row]: a line straddling it, or two lines
         * one above the other with only a line's gap between them ("07" over "22" on a clock).
         */
        private fun textAcrossRow(rect: CellRect, row: Int): Boolean {
            val y = cells.top(row)
            val inside = textIn(rect)
            if (inside.any { it.box.top < y && it.box.bottom > y }) return true
            val above = inside.filter { it.box.centerY < y }
            val below = inside.filter { it.box.centerY > y }
            return above.any { a ->
                below.any { b -> b.box.top - a.box.bottom < geometry.rowPitch * 0.25f && a.box.left < b.box.right && b.box.left < a.box.right }
            }
        }

        /** A line of text running across the left edge of column [col]. */
        private fun textAcrossColumn(rect: CellRect, col: Int): Boolean {
            val x = cells.left(col)
            return textIn(rect).any { it.box.left < x && it.box.right > x }
        }

        /**
         * Two containers meeting at a cell boundary: near it, one container's edge and the next
         * one's, parallel and a gap apart (a widget's own divider is one thin line).
         */
        private fun dividesAt(rect: CellRect, at: Int, horizontal: Boolean): Boolean {
            val box = raster.rect(cells.box(rect))
            val reach = ((if (horizontal) geometry.rowPitch else geometry.columnPitch) * raster.scale * 0.25f).roundToInt()
            val b = ((if (horizontal) cells.top(at) else cells.left(at)) * raster.scale).roundToInt()
            fun coverage(p: Int): Float = if (horizontal) {
                if (p in 0 until raster.height) edges.rowCoverage(p, box.left, box.right) else 0f
            } else {
                if (p in 0 until raster.width) edges.columnCoverage(p, box.top, box.bottom) else 0f
            }
            val lines = (b - reach..b + reach).filter { coverage(it) >= 0.4f }
            // A container's edge runs nearly the whole way: a widget's own row dividers (a forecast's
            // lines between days, two of them near a boundary) run only part of it.
            return lines.isNotEmpty() && lines.max() - lines.min() >= MIN_GAP && lines.any { coverage(it) >= CONTAINER_EDGE }
        }

        /**
         * Two widgets side by side: text on both sides of column boundary [col] and none across
         * it, either far apart or with a container's straight side close to the boundary.
         */
        private fun dividesSideBySide(rect: CellRect, col: Int): Boolean {
            val box = cells.box(rect)
            val x = cells.left(col)
            val inside = text.filter { it.box.centerX in box.left..box.right && it.box.centerY in box.top..box.bottom }
            if (inside.any { it.box.left < x && it.box.right > x }) return false
            val before = inside.filter { it.box.right <= x }.maxOfOrNull { it.box.right } ?: return false
            val after = inside.filter { it.box.left >= x }.minOfOrNull { it.box.left } ?: return false
            // Far apart, and several lines on each side: two widgets' text, not one widget's
            // row of names or days.
            fun lines(side: List<TextLine>) = side.map { it.box.centerY }.distinctBy { (it / geometry.labelHeight).roundToInt() }.size
            if (after - before >= geometry.columnPitch * 0.6f && lines(inside.filter { it.box.right <= x }) >= 2 && lines(inside.filter { it.box.left >= x }) >= 2) return true
            val reach = geometry.columnPitch * 0.35f
            val band = raster.rect(Box(x - reach, box.top, x + reach, box.bottom))
            return edges.bestColumnCoverage(band) >= 0.3f
        }
    }

    private const val PIECE_COST = 0.5f

    /** Text is evidence of a widget too, for widgets whose container edges are faint. */
    private const val TEXT_CELL_VALUE = 0.25f

    /** A widget's rectangle should not take in many cells that show nothing. */
    private const val EMPTY_CELL_COST = 0.25f

    /** Raster pixels between two containers' edges, more than a thin divider line spans. */
    private const val MIN_GAP = 5

    /** Share of a block one of two meeting containers' edges runs along. */
    private const val CONTAINER_EDGE = 0.6f

    /** Share of a side a container edge must run along (rounded corners take the rest). */
    private const val SIDE_COVERAGE = 0.45f

    private fun components(cells: Set<Cell>): List<Set<Cell>> {
        val left = cells.toMutableSet()
        val out = mutableListOf<Set<Cell>>()
        while (left.isNotEmpty()) {
            val start = left.first()
            val group = mutableSetOf(start)
            val queue = ArrayDeque(listOf(start))
            left -= start
            while (queue.isNotEmpty()) {
                val c = queue.removeFirst()
                for (n in listOf(Cell(c.col + 1, c.row), Cell(c.col - 1, c.row), Cell(c.col, c.row + 1), Cell(c.col, c.row - 1))) {
                    if (left.remove(n)) {
                        group += n
                        queue += n
                    }
                }
            }
            out += group
        }
        return out
    }

    internal data class PixelRect(val left: Int, val top: Int, val right: Int, val bottom: Int)

    private fun Raster.rect(box: Box) = PixelRect(
        (box.left * scale).roundToInt().coerceIn(0, width),
        (box.top * scale).roundToInt().coerceIn(0, height),
        (box.right * scale).roundToInt().coerceIn(0, width),
        (box.bottom * scale).roundToInt().coerceIn(0, height),
    )

    /** Long straight edges: [horizontal] marks pixels on a horizontal edge at least [minRun] long. */
    internal class Edges(val width: Int, val height: Int, val horizontal: BooleanArray, val vertical: BooleanArray) {
        fun h(x: Int, y: Int) = horizontal[y * width + x]
        fun v(x: Int, y: Int) = vertical[y * width + x]

        fun longEdgePixels(r: PixelRect): Int {
            var n = 0
            for (y in r.top until r.bottom) for (x in r.left until r.right) {
                if (h(x, y) || v(x, y)) n++
            }
            return n
        }

        /** How many sides of [r] have a long edge running along them, close to the border. */
        fun containerSides(r: PixelRect, g: GridGeometry, scale: Float): Int {
            val reachX = (g.columnPitch * scale * 0.5f).roundToInt()
            val reachY = (g.rowPitch * scale * 0.5f).roundToInt()
            fun rowCoverage(y0: Int, y1: Int): Float = bestRowCoverage(PixelRect(r.left, y0.coerceAtLeast(0), r.right, y1.coerceAtMost(height)))
            fun columnCoverage(x0: Int, x1: Int): Float = bestColumnCoverage(PixelRect(x0.coerceAtLeast(0), r.top, x1.coerceAtMost(width), r.bottom))
            return listOf(
                rowCoverage(r.top - reachY / 2, r.top + reachY),
                rowCoverage(r.bottom - reachY, r.bottom + reachY / 2),
                columnCoverage(r.left - reachX / 2, r.left + reachX),
                columnCoverage(r.right - reachX, r.right + reachX / 2),
            ).count { it >= SIDE_COVERAGE }
        }

        fun rowCoverage(y: Int, from: Int, to: Int): Float =
            if (to <= from) 0f else (from until to).count { h(it, y) }.toFloat() / (to - from)

        fun columnCoverage(x: Int, from: Int, to: Int): Float =
            if (to <= from) 0f else (from until to).count { v(x, it) }.toFloat() / (to - from)

        /** The best share of [r]'s height that one vertical edge (allowing a pixel of wobble) runs along. */
        fun bestColumnCoverage(r: PixelRect): Float {
            if (r.bottom <= r.top) return 0f
            var best = 0
            for (x in r.left until r.right) {
                var n = 0
                for (y in r.top until r.bottom) if (v(x, y) || (x + 1 < width && v(x + 1, y))) n++
                best = maxOf(best, n)
            }
            return best.toFloat() / (r.bottom - r.top)
        }

        /** The best share of [r]'s width that one horizontal edge (allowing a pixel of wobble) runs along. */
        fun bestRowCoverage(r: PixelRect): Float {
            if (r.right <= r.left) return 0f
            var best = 0
            for (y in r.top until r.bottom) {
                var n = 0
                for (x in r.left until r.right) if (h(x, y) || (y + 1 < height && h(x, y + 1))) n++
                best = maxOf(best, n)
            }
            return best.toFloat() / (r.right - r.left)
        }

        companion object {
            fun of(raster: Raster, minRun: Int): Edges {
                val w = raster.width
                val h = raster.height
                fun diff(a: Int, b: Int): Int = maxOf(
                    abs((a shr 16 and 0xFF) - (b shr 16 and 0xFF)),
                    abs((a shr 8 and 0xFF) - (b shr 8 and 0xFF)),
                    abs((a and 0xFF) - (b and 0xFF)),
                )
                val hEdge = BooleanArray(w * h)
                val vEdge = BooleanArray(w * h)
                for (y in 1 until h - 1) for (x in 0 until w) {
                    hEdge[y * w + x] = diff(raster[x, y - 1], raster[x, y + 1]) > EDGE_CONTRAST
                }
                for (y in 0 until h) for (x in 1 until w - 1) {
                    vEdge[y * w + x] = diff(raster[x - 1, y], raster[x + 1, y]) > EDGE_CONTRAST
                }
                val hLong = BooleanArray(w * h)
                val vLong = BooleanArray(w * h)
                for (y in 0 until h) {
                    var run = 0
                    for (x in 0..w) {
                        if (x < w && hEdge[y * w + x]) {
                            run++
                        } else {
                            if (run >= minRun) for (i in x - run until x) hLong[y * w + i] = true
                            run = 0
                        }
                    }
                }
                for (x in 0 until w) {
                    var run = 0
                    for (y in 0..h) {
                        if (y < h && vEdge[y * w + x]) {
                            run++
                        } else {
                            if (run >= minRun) for (i in y - run until y) vLong[i * w + x] = true
                            run = 0
                        }
                    }
                }
                return Edges(w, h, hLong, vLong)
            }
        }
    }
}
