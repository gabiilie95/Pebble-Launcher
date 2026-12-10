package com.ilieinc.harborlauncher.layoutimport.core

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * One line as the OCR engine groups it, with its words. Engines put text on one baseline into one
 * line, so a widget's "Today 62°F / 40°F · Clear night" arrives whole and can be recognised as
 * widget text before it is split, while two neighbouring app labels are split apart again by the
 * wide gap between them.
 */
data class OcrLine(val text: String, val box: Box, val words: List<TextLine> = listOf(TextLine(text, box)))

/** An app label found on a home screen screenshot, with the grid cell it sits in. */
data class DetectedLabel(
    val text: String,
    val labelBox: Box,
    val cell: Cell,
    /** Where the icon above the label most likely is; refine it with icon matching. */
    val iconBox: Box,
    /**
     * A label centred between two columns: a large (2×2) folder or a widget. [cell] is the top-left
     * cell of the 2×2 block and [iconBox] covers the whole block.
     */
    val wide: Boolean = false,
)

/** The grid shared by every screenshot from one phone. Positions are in screenshot pixels. */
data class GridGeometry(
    val width: Int,
    val height: Int,
    val columns: Int,
    val columnPitch: Float,
    val rowPitch: Float,
    /** Vertical centre of the labels on the grid's top row. */
    val firstRowLabelY: Float,
    val labelHeight: Float,
) {
    val iconSize: Float get() = columnPitch * ICON_FRACTION
    val firstColumnX: Float get() = width / 2f - (columns - 1) / 2f * columnPitch

    fun columnCenterX(col: Int): Float = firstColumnX + col * columnPitch
    fun labelCenterY(row: Int): Float = firstRowLabelY + row * rowPitch

    /** Centre of the icon above a label whose box top is [labelTop]. */
    fun iconCenterY(labelTop: Float): Float = labelTop - labelHeight * LABEL_GAP - iconSize / 2f

    companion object {
        const val ICON_FRACTION = 0.62f
        const val LABEL_GAP = 0.3f
    }
}

/** What [GridDetector] read off one screenshot. */
data class DetectedGrid(val geometry: GridGeometry, val labels: List<DetectedLabel>) {
    val width: Int get() = geometry.width
    val height: Int get() = geometry.height
    val columns: Int get() = geometry.columns
    val columnPitch: Float get() = geometry.columnPitch
    val rowPitch: Float get() = geometry.rowPitch
    val iconSize: Float get() = geometry.iconSize
    val isEmpty: Boolean get() = labels.isEmpty()

    fun columnCenterX(col: Int): Float = geometry.columnCenterX(col)

    /** Rows down to the lowest label found (the source grid may have more). */
    val rowsUsed: Int get() = (labels.maxOfOrNull { it.cell.row + if (it.wide) 2 else 1 } ?: 0)

    /**
     * Where to look for the dock: dock icons have no labels, so the caller slides an icon-sized
     * window over this vertical range at each column centre and keeps the best icon matches.
     */
    fun dockSearchRange(): ClosedFloatingPointRange<Float> {
        val lowestLabel = labels.maxOfOrNull { it.labelBox.bottom } ?: (height * 0.6f)
        val top = (lowestLabel + iconSize * 0.5f).coerceAtMost(height * 0.95f)
        val bottom = height * 0.97f - iconSize / 2f
        return top..maxOf(top, bottom)
    }
}

/**
 * Turns OCR output from home screen screenshots into labels on a grid. It relies only on how
 * launchers lay out a page (a centred lattice of equal cells, a short one-line label under each
 * icon), not on any particular launcher's code.
 *
 * Widgets, At a Glance and clock text are what make this hard: their text is often label-sized.
 * Such text is dropped when it reads like a date, time, temperature or price, and otherwise when
 * it does not sit on the lattice the app labels form. The lattice is estimated from all pages
 * together, and rows are counted from the top of the grid, not from the first text found, so a
 * page whose top half is widgets still puts its apps in the right rows.
 */
object GridDetector {
    /** Status bar band at the top of the screenshot that never holds labels. */
    private const val STATUS_BAR_FRACTION = 0.05f
    private const val MAX_LABEL_LENGTH = 28
    private const val MAX_LABEL_WORDS = 4
    private const val DEFAULT_COLUMNS = 5

    /** How far off a column centre a label may sit, as a fraction of the column pitch. */
    private const val ON_COLUMN = 0.22f
    private const val ON_ROW = 0.3f

    private val widgetText = listOf(
        // A weekday followed by a comma, a number or nothing ("Sat, Nov 28", "Mon 6:30", "Saturday"),
        // not a cut-off app name ("Rocket Mon...").
        Regex("""\b(mon|tue|wed|thu|fri|sat|sun)(day|sday|nesday|rsday|urday)?(,|\s+\d|\s*$)""", RegexOption.IGNORE_CASE),
        Regex("""\b(today|tomorrow|tonight|yesterday)\b""", RegexOption.IGNORE_CASE),
        Regex("""-?\d+\s*°"""),
        Regex("""\d{1,2}[:.]\d{2}"""),
        Regex("""\b[ap]\.?m\b\.?""", RegexOption.IGNORE_CASE),
        Regex("""[$€£¥]\s?\d|\d\s?[$€£¥]"""),
        Regex("""\d+([.,]\d+)?\s?%"""),
        Regex("""^[+\-−]\s?\d"""),
    )

    /** Convenience for one screenshot. */
    fun detect(width: Int, height: Int, lines: List<OcrLine>, columnsHint: Int? = null): DetectedGrid =
        detectPages(width, height, listOf(lines), columnsHint).single()

    /** Screenshots of one phone share a grid, so it is estimated from all of them together. */
    fun detectPages(width: Int, height: Int, pages: List<List<OcrLine>>, columnsHint: Int? = null): List<DetectedGrid> {
        val candidates = pages.map { labelCandidates(height, it) }
        val geometry = estimate(width, height, candidates, columnsHint)
        return candidates.map { place(geometry, it) }
    }

    /** Label-like text: not status bar, not widget text, one short line split at wide gaps. */
    fun labelCandidates(height: Int, lines: List<OcrLine>): List<TextLine> {
        val segments = lines
            .filter { it.box.centerY >= height * STATUS_BAR_FRACTION }
            .filterNot { isWidgetText(it.text) }
            .flatMap { splitAtGaps(it.words) }
            .map { it.copy(text = it.text.trim()) }
            .filter { s -> s.text.count { it.isLetter() } >= 2 }
            .filter { it.text.length <= MAX_LABEL_LENGTH && it.text.split(' ').size <= MAX_LABEL_WORDS }
            .filterNot { isWidgetText(it.text) }
        val labelHeight = segments.map { it.box.height }.medianOrNull() ?: return emptyList()
        return segments.filter { it.box.height in (labelHeight * 0.7f)..(labelHeight * 1.4f) }
    }

    internal fun isWidgetText(text: String): Boolean = widgetText.any { it.containsMatchIn(text) }

    /** Splits an OCR line wherever the gap between words is wider than a word space. */
    fun splitAtGaps(words: List<TextLine>): List<TextLine> {
        val sorted = words.filter { it.text.isNotBlank() }.sortedBy { it.box.left }
        val out = mutableListOf<TextLine>()
        for (word in sorted) {
            val last = out.lastOrNull()
            val h = maxOf(word.box.height, last?.box?.height ?: 0f)
            if (last != null && word.box.left - last.box.right <= h * 0.8f) {
                out[out.lastIndex] = TextLine(
                    "${last.text} ${word.text}",
                    Box(
                        minOf(last.box.left, word.box.left),
                        minOf(last.box.top, word.box.top),
                        maxOf(last.box.right, word.box.right),
                        maxOf(last.box.bottom, word.box.bottom),
                    ),
                    listOfNotNull(last.brightness, word.brightness).maxOrNull(),
                )
            } else {
                out += word
            }
        }
        return out
    }

    internal fun estimate(width: Int, height: Int, pages: List<List<TextLine>>, columnsHint: Int?): GridGeometry {
        val all = pages.flatten()
        val labelHeight = all.map { it.box.height }.medianOrNull() ?: (height * 0.015f)
        val rowsPerPage = pages.map { clusterRows(it, labelHeight * 0.6f) }

        val columnGaps = rowsPerPage.flatten().flatMap { row ->
            row.map { it.box.centerX }.sorted().zipWithNext { a, b -> b - a }
        }
        val observedPitch = latticePitch(columnGaps, minPitch = labelHeight * 2.5f, maxPitch = width / 2f)
        val columns = (columnsHint ?: observedPitch?.let { pitch -> fitColumns(width, pitch, all) } ?: DEFAULT_COLUMNS).coerceIn(2, 10)
        val columnPitch = when {
            observedPitch == null -> width * 0.92f / columns
            columnsHint == null -> observedPitch
            observedPitch * columns <= width * 1.05f -> observedPitch
            else -> width * 0.92f / columns
        }
        val x0 = width / 2f - (columns - 1) / 2f * columnPitch

        // Rows are measured on text that sits on a column, which leaves out most widget text.
        val rowCenters = rowsPerPage.map { rows ->
            rows.mapNotNull { row ->
                val onColumn = row.filter { columnOffset(it.box.centerX, x0, columnPitch, columns) != null }
                if (onColumn.isEmpty()) null else onColumn.map { it.box.centerY }.average().toFloat() to onColumn.size
            }
        }
        val rowGaps = rowCenters.flatMap { rows -> rows.map { it.first }.zipWithNext { a, b -> b - a } }
        val rowPitch = latticePitch(rowGaps, minPitch = maxOf(labelHeight * 3f, columnPitch * 0.7f), maxPitch = height / 2f)
            ?.let { plausibleRowPitch(it, columnPitch) }
            ?: (columnPitch * TYPICAL_ROW_RATIO)

        val phase = rowPhase(rowCenters.flatten(), rowPitch)
        val iconSize = columnPitch * GridGeometry.ICON_FRACTION
        // The top row is the highest one whose icon still clears the status bar.
        var firstRow = phase ?: (height * 0.2f)
        while (firstRow - rowPitch - labelHeight * (0.5f + GridGeometry.LABEL_GAP) - iconSize >= height * STATUS_BAR_FRACTION * 0.8f) {
            firstRow -= rowPitch
        }
        while (firstRow - labelHeight * (0.5f + GridGeometry.LABEL_GAP) - iconSize < height * STATUS_BAR_FRACTION * 0.8f) {
            firstRow += rowPitch
        }
        return GridGeometry(width, height, columns, columnPitch, rowPitch, firstRow, labelHeight)
    }

    internal fun place(geometry: GridGeometry, candidates: List<TextLine>): DetectedGrid {
        val g = geometry
        val labels = candidates.mapNotNull { line ->
            val rowPos = (line.box.centerY - g.firstRowLabelY) / g.rowPitch
            val row = rowPos.roundToInt()
            if (row < 0 || abs(rowPos - row) > ON_ROW) return@mapNotNull null
            val colPos = (line.box.centerX - g.firstColumnX) / g.columnPitch
            val col = colPos.roundToInt()
            val offset = abs(colPos - col)
            when {
                col in 0 until g.columns && offset <= ON_COLUMN -> DetectedLabel(
                    text = line.text,
                    labelBox = line.box,
                    cell = Cell(col, row),
                    iconBox = Box.centered(line.box.centerX, g.iconCenterY(line.box.top), g.iconSize),
                )
                // Half way between two columns, below a 2×2 block: a large folder, or widget text.
                offset >= 0.5f - ON_COLUMN && row >= 1 && floor(colPos).toInt() in 0 until g.columns - 1 -> {
                    val size = g.iconSize + g.columnPitch
                    val centerY = line.box.top - g.labelHeight * GridGeometry.LABEL_GAP - g.iconSize / 2f - g.rowPitch / 2f
                    DetectedLabel(
                        text = line.text,
                        labelBox = line.box,
                        cell = Cell(floor(colPos).toInt(), row - 1),
                        iconBox = Box.centered(line.box.centerX, centerY, size),
                        wide = true,
                    )
                }
                else -> null
            }
        }
        // Two pieces of text in one cell: keep the one nearest the cell's label position.
        val unique = labels.groupBy { it.cell to it.wide }.values.map { same ->
            same.minBy { abs(it.labelBox.centerY - g.labelCenterY(it.cell.row + if (it.wide) 1 else 0)) }
        }
        return DetectedGrid(geometry, unique.sortedWith(compareBy({ it.cell.row }, { it.cell.col })))
    }

    /** The column a label is on, or null when it sits between columns. */
    private fun columnOffset(x: Float, x0: Float, pitch: Float, columns: Int): Int? {
        val pos = (x - x0) / pitch
        val col = pos.roundToInt()
        return col.takeIf { it in 0 until columns && abs(pos - it) <= ON_COLUMN }
    }

    /**
     * The spacing that the most gaps are whole multiples of. Gaps skip empty cells, and widget text
     * adds gaps that fit no lattice, so a plain minimum or median would be thrown off.
     */
    internal fun latticePitch(gaps: List<Float>, minPitch: Float, maxPitch: Float): Float? {
        val usable = gaps.filter { it >= minPitch }
        if (usable.isEmpty()) return null
        val candidates = usable.flatMap { g -> (1..4).map { g / it } }.filter { it in minPitch..maxPitch }
        fun fits(gap: Float, pitch: Float): Boolean {
            val multiple = (gap / pitch).roundToInt()
            return multiple in 1..4 && abs(gap / pitch - multiple) <= 0.06f * multiple.coerceAtMost(2)
        }
        // A gap of one pitch is strong evidence, a gap of four pitches weak: otherwise a third of
        // the true pitch would fit every gap as well as the pitch itself.
        fun support(pitch: Float) = usable.sumOf { if (fits(it, pitch)) 1.0 / (it / pitch).roundToInt() else 0.0 }
        val best = candidates
            .map { c -> c to support(c) }
            // More supporting gaps first; then the larger pitch, so half a pitch never wins a tie.
            .sortedWith(compareByDescending<Pair<Float, Double>> { it.second }.thenByDescending { it.first })
            .firstOrNull()?.first ?: return null
        return usable.filter { fits(it, best) }.map { it / (it / best).roundToInt() }.average().toFloat()
    }

    /**
     * Home grid cells are about as tall as they are wide. With few rows of labels (one row of apps
     * under a big widget, with one line of widget text on a column), the only gap can span several
     * rows: then it is split into the whole number of rows that gives the most usual cell shape.
     */
    internal fun plausibleRowPitch(pitch: Float, columnPitch: Float): Float {
        if (pitch <= columnPitch * MAX_ROW_RATIO) return pitch
        val rows = (1..6).minBy { abs(pitch / it - columnPitch * TYPICAL_ROW_RATIO) }
        return pitch / rows
    }

    /** Row pitch over column pitch: about 1.1 on phones; never this tall. */
    private const val TYPICAL_ROW_RATIO = 1.1f
    private const val MAX_ROW_RATIO = 1.8f

    /** Where the label rows sit, as one row centre; null with no rows. */
    private fun rowPhase(rows: List<Pair<Float, Int>>, pitch: Float): Float? {
        if (rows.isEmpty()) return null
        fun support(anchor: Float) = rows.sumOf { (y, weight) ->
            val pos = (y - anchor) / pitch
            if (abs(pos - pos.roundToInt()) <= 0.15f) weight else 0
        }
        val anchor = rows.maxWith(compareBy<Pair<Float, Int>>({ support(it.first) }, { it.second })).first
        // Average the supporting rows, each brought back to the anchor's row.
        return rows.filter { (y, _) ->
            val pos = (y - anchor) / pitch
            abs(pos - pos.roundToInt()) <= 0.15f
        }.map { (y, _) -> y - ((y - anchor) / pitch).roundToInt() * pitch }.average().toFloat()
    }

    /**
     * Launcher grids leave side margins smaller than a cell, so the screen holds a little more than
     * `columns` pitches: allow up to three quarters of a pitch of margin in total.
     */
    internal fun inferColumns(width: Int, pitch: Float): Int = floor(width / pitch + 0.25f).toInt()

    /**
     * The column count for [pitch], checked against where the labels are. Side margins vary (One
     * UI's unfolded screen leaves nearly a whole cell), so the count from the width alone can be one
     * too many. The grid is centred, so an even and an odd count put the columns half a pitch
     * apart: the count whose columns the labels sit on wins.
     */
    internal fun fitColumns(width: Int, pitch: Float, labels: List<TextLine>): Int {
        val widest = inferColumns(width, pitch)
        if (labels.isEmpty() || widest <= 2) return widest
        fun onColumns(columns: Int): Int {
            val x0 = width / 2f - (columns - 1) / 2f * pitch
            return labels.count { columnOffset(it.box.centerX, x0, pitch, columns) != null }
        }
        // The wider grid unless the narrower one clearly fits the labels better.
        return if (onColumns(widest - 1) > onColumns(widest) * 1.5f) widest - 1 else widest
    }

    private fun clusterRows(lines: List<TextLine>, tolerance: Float): List<List<TextLine>> {
        val rows = mutableListOf<MutableList<TextLine>>()
        for (line in lines.sortedBy { it.box.centerY }) {
            val row = rows.lastOrNull()
            if (row != null && line.box.centerY - row.map { it.box.centerY }.average() <= tolerance) {
                row += line
            } else {
                rows += mutableListOf(line)
            }
        }
        return rows
    }
}
