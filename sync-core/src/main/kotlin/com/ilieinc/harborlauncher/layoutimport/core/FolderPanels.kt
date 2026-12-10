package com.ilieinc.harborlauncher.layoutimport.core

import kotlin.math.abs

/** An opened folder seen on a screenshot or recording frame. */
data class FolderPanel(
    /** The folder's name as shown, "" for a folder without a name, or null when no title was read. */
    val name: String?,
    val titleBox: Box?,
    /** The app labels inside the panel, row by row, each row left to right. */
    val rows: List<List<TextLine>>,
) {
    /** The app labels in reading order. */
    val labels: List<TextLine> get() = rows.flatten()
}

/**
 * Finds an opened folder on a frame. Pixel-style launchers draw an open folder as a panel over the
 * dimmed home screen, with the apps in a small grid and the folder's name below them ("Edit Name"
 * when it has none). Big folders page sideways inside the panel, so a recording yields one frame per
 * folder page.
 *
 * When text brightness is known ([TextLine.brightness]) the dimming decides: the home labels behind
 * the panel are drawn darker than everything else on the frame. Without it, the folder's title is
 * looked for, and the panel's labels are told apart from the home labels around it by comparing
 * with frames of the plain home screen.
 */
object FolderPanels {
    private val unnamedTitles = setOf("editname", "unnamedfolder", "foldername")

    /** Text darker than this share of the frame's brightest text is behind a dimming scrim. */
    const val DIMMED = 0.85f

    /** Dimmed labels on the home grid needed to call a frame an opened folder. */
    private const val MIN_DIMMED_LABELS = 3

    fun isUnnamedTitle(text: String): Boolean = NameMatcher.normalize(text).compact in unnamedTitles

    /**
     * Text on this frame that could be an open folder's title, with the folder's name: "" for an
     * unnamed folder's placeholder, else the text itself when it reads like one of [folderNames].
     */
    fun titles(candidates: List<TextLine>, onGrid: Collection<TextLine>, folderNames: Collection<String>): List<Pair<TextLine, String>> =
        candidates.filter { it !in onGrid }.mapNotNull { line ->
            when {
                isUnnamedTitle(line.text) -> line to ""
                folderNames.any { NameMatcher.score(line.text, it) >= 0.9f } -> line to line.text
                else -> null
            }
        }

    /**
     * Finds the panel by the dimmed home screen behind it.
     *
     * @param reference brightness of the frame's brightest text (the status bar is never dimmed).
     * @param onGrid the candidates that sit on the home grid as app labels.
     * @return null when the frame is not dimmed (a plain home screen).
     */
    fun findByDimming(
        candidates: List<TextLine>,
        onGrid: Collection<TextLine>,
        folderNames: Collection<String>,
        reference: Float,
        rowPitch: Float,
        columnPitch: Float,
    ): FolderPanel? {
        fun dimmed(line: TextLine) = line.brightness != null && line.brightness < reference * DIMMED
        if (onGrid.count(::dimmed) < MIN_DIMMED_LABELS) return null
        // "Edit Name" is a hint, drawn grey even on the panel.
        val inPanel = candidates.filter { !dimmed(it) || isUnnamedTitle(it.text) }
        // The title is below the apps: the lowest text that is a folder's name or the hint.
        val title = titles(inPanel, emptyList(), folderNames)
            .filter { (t, _) -> inPanel.any { it !== t && it.box.centerY < t.box.centerY - rowPitch * 0.25f } }
            .maxByOrNull { it.first.box.centerY }
        val apps = inPanel
            .filter { it !== title?.first && !isUnnamedTitle(it.text) }
            .filter { title == null || it.box.centerY in (title.first.box.centerY - rowPitch * 6f)..(title.first.box.centerY - rowPitch * 0.25f) }
        return FolderPanel(title?.second, title?.first?.box, rows(withoutIconText(apps, rowPitch, columnPitch), rowPitch * 0.3f))
    }

    /**
     * Finds the panel by its title, for frames without brightness.
     *
     * @param candidates label-like text on this frame ([GridDetector.labelCandidates]).
     * @param onGrid the candidates that sit on the home grid as app labels.
     * @param folderNames labels seen on plain home screen frames (any could be a folder's name).
     * @param background label-like text of plain home screen frames of the same size.
     */
    fun find(
        candidates: List<TextLine>,
        onGrid: Collection<TextLine>,
        folderNames: Collection<String>,
        background: List<List<TextLine>>,
        rowPitch: Float,
        columnPitch: Float = rowPitch,
    ): FolderPanel? {
        for ((title, name) in titles(candidates, onGrid, folderNames).sortedByDescending { it.first.box.centerY }) {
            val labels = candidates
                .filter { it !== title && it.box.centerY < title.box.centerY - rowPitch * 0.25f }
                .filter { it.box.centerY > title.box.centerY - rowPitch * 5f }
                .filterNot { line -> background.any { page -> page.any { sameText(it, line, rowPitch) } } }
            if (labels.isNotEmpty()) return FolderPanel(name, title.box, rows(withoutIconText(labels, rowPitch, columnPitch), rowPitch * 0.3f))
        }
        return null
    }

    /**
     * Finds a panel under a large title, the way Samsung's One UI opens a folder: the folder's name
     * in big type, centred near the top, over a panel of apps, with the home screen blurred behind
     * so none of its labels show.
     *
     * @param lines the frame's raw OCR lines (the title is too big to be a label candidate).
     * @param candidates label-like text on this frame ([GridDetector.labelCandidates]).
     */
    fun findByHeading(
        lines: List<OcrLine>,
        candidates: List<TextLine>,
        width: Int,
        height: Int,
        rowPitch: Float,
        columnPitch: Float,
    ): FolderPanel? {
        val labelHeight = candidates.map { it.box.height }.sorted().let { if (it.isEmpty()) return null else it[it.size / 2] }
        val heading = lines.asSequence()
            .flatMap { GridDetector.splitAtGaps(it.words) }
            .map { it.copy(text = it.text.trim()) }
            .filter { line -> line.text.count { it.isLetter() } >= 2 && !GridDetector.isWidgetText(line.text) }
            .filter { it.box.height >= labelHeight * HEADING_SIZE }
            .filter { abs(it.box.centerX - width / 2f) <= width * HEADING_CENTRED }
            .filter { it.box.centerY in (height * 0.05f)..(height * 0.5f) }
            .minByOrNull { it.box.top } ?: return null
        // Nothing label-like above the title: on a home page, big centred text has apps above it.
        if (candidates.any { it.box.centerY < heading.box.top }) return null
        val apps = candidates.filter { it.box.top > heading.box.bottom && it.box.centerY < heading.box.bottom + rowPitch * 7f }
        // The panel's rows are spaced its own way, not like the home grid's.
        val rowCenters = rows(apps, labelHeight).map { row -> row.map { it.box.centerY }.average().toFloat() }
        val panelPitch = rowCenters.zipWithNext { a, b -> b - a }.sorted().let { if (it.isEmpty()) rowPitch else it[it.size / 2] }
        val rows = rows(withoutIconText(apps, panelPitch, columnPitch), labelHeight)
        // A panel's first row is full unless the folder holds a single app.
        if (rows.isEmpty() || rows.first().size < 2) return null
        return FolderPanel(heading.text, heading.box, rows)
    }

    /** A title is at least this many times as tall as a label. */
    private const val HEADING_SIZE = 1.5f

    /** How far off the middle of the screen a title may be centred, as a share of the width. */
    private const val HEADING_CENTRED = 0.06f

    /**
     * Drops text drawn inside an icon ("HBO max", "prime video"): it sits just above another
     * label, closer than a row.
     */
    internal fun withoutIconText(lines: List<TextLine>, rowPitch: Float, columnPitch: Float): List<TextLine> {
        // From the bottom up, so the label under a logo's text keeps the label above that logo.
        val kept = mutableListOf<TextLine>()
        for (line in lines.sortedByDescending { it.box.centerY }) {
            val overLabel = kept.any { below ->
                abs(below.box.centerX - line.box.centerX) < columnPitch * 0.35f &&
                    below.box.centerY - line.box.centerY in (rowPitch * 0.15f)..(rowPitch * 0.7f)
            }
            if (!overLabel) kept += line
        }
        return lines.filter { it in kept }
    }

    private fun rows(lines: List<TextLine>, tolerance: Float): List<List<TextLine>> {
        val rows = mutableListOf<MutableList<TextLine>>()
        for (line in lines.sortedBy { it.box.centerY }) {
            val row = rows.lastOrNull()
            if (row != null && line.box.centerY - row.first().box.centerY <= tolerance) row += line else rows += mutableListOf(line)
        }
        return rows.map { row -> row.sortedBy { it.box.centerX } }
    }

    internal fun sameText(a: TextLine, b: TextLine, rowPitch: Float, minScore: Float = 0.85f): Boolean =
        abs(a.box.centerX - b.box.centerX) < rowPitch * 0.3f &&
            abs(a.box.centerY - b.box.centerY) < rowPitch * 0.3f &&
            NameMatcher.score(a.text, b.text) >= minScore
}
