package app.lawnchair.layoutimport.core

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/** An app label found on a home screen screenshot, with the grid cell it sits in. */
data class DetectedLabel(
    val text: String,
    val labelBox: Box,
    val cell: Cell,
    /** Where the icon above the label most likely is; refine it with icon matching. */
    val iconBox: Box,
)

/** What [GridDetector] read off one screenshot. */
data class DetectedGrid(
    val width: Int,
    val height: Int,
    /** Columns of the launcher grid in the screenshot. */
    val columns: Int,
    val columnPitch: Float,
    val rowPitch: Float,
    val iconSize: Float,
    val labels: List<DetectedLabel>,
) {
    /** Horizontal centre of [col] (the grid is centred on the screen). */
    fun columnCenterX(col: Int): Float = width / 2f - (columns - 1) / 2f * columnPitch + col * columnPitch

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

    val isEmpty: Boolean get() = labels.isEmpty()
}

/**
 * Turns OCR output from a home screen screenshot into labels on a grid. It relies only on how
 * launchers lay out a page (a centred lattice of equally sized cells, a short one-line label under
 * each icon), not on any particular launcher's code.
 */
object GridDetector {
    /** Status bar band at the top of the screenshot that never holds labels. */
    private const val STATUS_BAR_FRACTION = 0.06f
    private const val MAX_LABEL_LENGTH = 28
    private const val DEFAULT_COLUMNS = 5

    private val weekday = Regex("""^(mon|tue|wed|thu|fri|sat|sun)[a-z]*[,.]?\s""", RegexOption.IGNORE_CASE)
    private val temperature = Regex("""-?\d+\s*°""")
    private val clock = Regex("""^\d{1,2}[:.]\d{2}(\s?[ap]m)?$""", RegexOption.IGNORE_CASE)

    /**
     * @param columnsHint the number of grid columns if the user set it; otherwise it is inferred
     *   from the label spacing.
     */
    fun detect(width: Int, height: Int, lines: List<TextLine>, columnsHint: Int? = null): DetectedGrid {
        val candidates = lines
            .map { it.copy(text = it.text.trim()) }
            .filter { it.text.isNotEmpty() && it.text.length <= MAX_LABEL_LENGTH }
            .filter { it.box.top >= height * STATUS_BAR_FRACTION }
            .filterNot { isGlanceText(it.text) }
        val medianHeight = candidates.map { it.box.height }.medianOrNull()
            ?: return empty(width, height, columnsHint)
        // Labels share one font size; At a Glance and clock text is larger, notification text smaller.
        val labels = candidates.filter { it.box.height in (medianHeight * 0.6f)..(medianHeight * 1.5f) }
        if (labels.isEmpty()) return empty(width, height, columnsHint)

        val rows = clusterRows(labels, tolerance = medianHeight * 0.8f)

        val columnGaps = rows.flatMap { row ->
            row.map { it.box.centerX }.sorted().zipWithNext { a, b -> b - a }
        }
        val observedPitch = estimatePitch(columnGaps, minGap = medianHeight)
        val columns = (columnsHint ?: observedPitch?.let { inferColumns(width, it) } ?: DEFAULT_COLUMNS)
            .coerceIn(2, 12)
        // With a known column count the pitch follows from the observed positions; without any
        // observed gap, assume the grid spans most of the width.
        val columnPitch = when {
            observedPitch != null && columnsHint == null -> observedPitch
            observedPitch != null -> fitPitchForColumns(width, columns, observedPitch)
            else -> width * 0.92f / columns
        }

        val rowCenters = rows.map { row -> row.map { it.box.centerY }.average().toFloat() }
        val rowPitch = estimatePitch(rowCenters.zipWithNext { a, b -> b - a }, minGap = medianHeight * 2f)
            ?: (columnPitch * 1.25f)
        val iconSize = columnPitch * 0.62f
        val firstRowY = rowCenters.first()

        val x0 = width / 2f - (columns - 1) / 2f * columnPitch
        val detected = rows.flatMapIndexed { index, row ->
            val rowIndex = ((rowCenters[index] - firstRowY) / rowPitch).roundToInt()
            row.map { line ->
                val col = ((line.box.centerX - x0) / columnPitch).roundToInt().coerceIn(0, columns - 1)
                val iconCenterY = line.box.top - medianHeight * 0.35f - iconSize / 2f
                DetectedLabel(
                    text = line.text,
                    labelBox = line.box,
                    cell = Cell(col, rowIndex),
                    iconBox = Box.centered(line.box.centerX, iconCenterY, iconSize),
                )
            }
        }
        return DetectedGrid(width, height, columns, columnPitch, rowPitch, iconSize, detected)
    }

    /**
     * OCR engines sometimes join neighbouring labels of one row into a single line ("Photos Gmail").
     * Feed this the recognizer's words instead: words on the same baseline merge into one label only
     * when the gap between them is about a normal word space, never a gap between grid cells.
     */
    fun mergeWords(words: List<TextLine>): List<TextLine> {
        val sorted = words.filter { it.text.isNotBlank() }.sortedWith(compareBy({ it.box.centerY }, { it.box.left }))
        val merged = mutableListOf<TextLine>()
        for (word in sorted) {
            val index = merged.indexOfLast { line ->
                val h = maxOf(line.box.height, word.box.height)
                abs(line.box.centerY - word.box.centerY) < h * 0.5f &&
                    word.box.left - line.box.right in (-h * 0.3f)..(h * 0.8f)
            }
            if (index < 0) {
                merged += word
            } else {
                val line = merged[index]
                merged[index] = TextLine(
                    "${line.text} ${word.text}",
                    Box(
                        minOf(line.box.left, word.box.left),
                        minOf(line.box.top, word.box.top),
                        maxOf(line.box.right, word.box.right),
                        maxOf(line.box.bottom, word.box.bottom),
                    ),
                )
            }
        }
        return merged
    }

    /**
     * Launcher grids leave side margins smaller than a cell, so the screen holds a little more than
     * `columns` pitches: allow up to three quarters of a pitch of margin in total.
     */
    internal fun inferColumns(width: Int, pitch: Float): Int = floor(width / pitch + 0.25f).toInt()

    private fun fitPitchForColumns(width: Int, columns: Int, observed: Float): Float {
        // The observed pitch is trustworthy; only fall back to the width if it cannot fit.
        val maxPitch = width.toFloat() / columns
        return if (observed <= maxPitch * 1.05f) observed else maxPitch * 0.92f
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
        return rows.map { row -> row.sortedBy { it.box.centerX } }
    }

    internal fun isGlanceText(text: String): Boolean =
        weekday.containsMatchIn(text) || temperature.containsMatchIn(text) || clock.matches(text)

    private fun empty(width: Int, height: Int, columnsHint: Int?): DetectedGrid {
        val columns = columnsHint ?: DEFAULT_COLUMNS
        val pitch = width * 0.92f / columns
        return DetectedGrid(width, height, columns, pitch, pitch * 1.25f, pitch * 0.62f, emptyList())
    }
}
