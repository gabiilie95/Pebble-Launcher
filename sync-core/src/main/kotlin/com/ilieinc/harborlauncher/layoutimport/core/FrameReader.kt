package com.ilieinc.harborlauncher.layoutimport.core

/** What one screenshot or recording frame shows. */
sealed interface FrameContent {
    /**
     * A home screen page. [duplicateOf] is the index of an earlier frame showing the same page
     * (a recording that swipes back, or a page seen again after closing a folder).
     */
    data class Home(val grid: DetectedGrid, val duplicateOf: Int? = null) : FrameContent

    /**
     * An opened folder (one page of it, for a big folder). [apps] are the labels inside the panel,
     * with their place in the panel's own grid as [DetectedLabel.cell].
     */
    data class OpenFolder(
        /** The folder's name, "" for a folder without one, or null when its title was not read. */
        val name: String?,
        val geometry: GridGeometry,
        val columns: Int,
        val apps: List<DetectedLabel>,
    ) : FrameContent
}

/**
 * Sorts frames of one phone (all the same size) into home screen pages and opened folders, then
 * reads the home grid from the home pages only, so a folder's panel does not skew it.
 */
object FrameReader {
    /** Share of a page's labels that must match an earlier page for it to be the same page. */
    private const val SAME_PAGE = 0.8f

    fun read(width: Int, height: Int, frames: List<List<OcrLine>>, columnsHint: Int? = null): List<FrameContent> {
        val candidates = frames.map { GridDetector.labelCandidates(height, it) }
        val rough = GridDetector.estimate(width, height, candidates, columnsHint)
        val placed = candidates.map { GridDetector.place(rough, it) }
        val onGrid = candidates.zip(placed).map { (lines, grid) -> onGridLines(lines, grid) }
        val names = placed.flatMap { grid -> grid.labels.map { it.text } }.distinct()

        val panels = MutableList<FolderPanel?>(frames.size) { null }
        val untitled = mutableListOf<Int>()
        for (i in frames.indices) {
            val reference = frames[i].flatMap { line -> line.words.mapNotNull { it.brightness } }.maxOrNull()
            if (reference != null) {
                panels[i] = FolderPanels.findByDimming(candidates[i], onGrid[i], names, reference, rough.rowPitch, rough.columnPitch)
            } else {
                untitled += i
            }
        }
        if (untitled.isNotEmpty()) findByTitle(untitled, candidates, placed, onGrid, names, rough).forEach { (i, panel) -> panels[i] = panel }
        // One UI: no dimmed home behind the panel, and the title is above it.
        for (i in frames.indices) {
            if (panels[i] == null) panels[i] = FolderPanels.findByHeading(frames[i], candidates[i], width, height, rough.rowPitch, rough.columnPitch)
        }

        val homeCandidates = candidates.filterIndexed { i, _ -> panels[i] == null }
        val geometry = if (panels.any { it != null } && homeCandidates.isNotEmpty()) {
            GridDetector.estimate(width, height, homeCandidates, columnsHint)
        } else {
            rough
        }
        val grids = HashMap<Int, DetectedGrid>()
        return candidates.indices.map { i ->
            val panel = panels[i]
            if (panel == null) {
                val grid = GridDetector.place(geometry, candidates[i]).also { grids[i] = it }
                val same = grids.keys.filter { it < i }.firstOrNull { samePage(grid, grids.getValue(it)) }
                return@map FrameContent.Home(grid, duplicateOf = same)
            }
            val apps = panel.rows.flatMapIndexed { row, lines ->
                lines.mapIndexed { col, line ->
                    DetectedLabel(
                        text = line.text,
                        labelBox = line.box,
                        cell = Cell(col, row),
                        iconBox = Box.centered(line.box.centerX, geometry.iconCenterY(line.box.top), geometry.iconSize),
                    )
                }
            }
            FrameContent.OpenFolder(panel.name, geometry, panel.rows.maxOfOrNull { it.size } ?: 0, apps)
        }
    }

    /** Most of [page]'s labels sit at the same place in [earlier]. */
    private fun samePage(page: DetectedGrid, earlier: DetectedGrid): Boolean {
        if (page.labels.isEmpty()) return earlier.labels.isEmpty()
        val matched = page.labels.count { label ->
            earlier.labels.any { it.cell == label.cell && NameMatcher.score(it.text, label.text) >= 0.7f }
        }
        return matched >= page.labels.size * SAME_PAGE
    }

    /**
     * Frames without brightness: an opened folder is found by its title. A folder's name sits on the
     * home grid on one frame and, once opened, below its panel on another. Text that only ever shows
     * at one place (a big folder's own label, seen on one screenshot) is therefore not taken for an
     * open folder's title.
     */
    private fun findByTitle(
        frames: List<Int>,
        candidates: List<List<TextLine>>,
        placed: List<DetectedGrid>,
        onGrid: List<List<TextLine>>,
        names: List<String>,
        rough: GridGeometry,
    ): Map<Int, FolderPanel> {
        val excluded = frames.associateWith { i ->
            val notTitles = FolderPanels.titles(candidates[i], onGrid[i], names).filter { (line, name) ->
                name.isNotEmpty() && placed.indices.none { j ->
                    j != i && placed[j].labels.any { label ->
                        NameMatcher.score(label.text, line.text) >= 0.9f &&
                            !FolderPanels.sameText(TextLine(label.text, label.labelBox), line, rough.rowPitch)
                    }
                }
            }.map { it.first }
            onGrid[i] + notTitles
        }
        val maybeOpen = frames.filter { i -> FolderPanels.titles(candidates[i], excluded.getValue(i), names).isNotEmpty() }
        val background = frames.filter { it !in maybeOpen }.map { candidates[it] }
        return maybeOpen.mapNotNull { i ->
            FolderPanels.find(candidates[i], excluded.getValue(i), names, background, rough.rowPitch, rough.columnPitch)?.let { i to it }
        }.toMap()
    }

    /** The candidates placed as app labels (not wide ones: an open folder's title can sit between columns). */
    private fun onGridLines(lines: List<TextLine>, grid: DetectedGrid): List<TextLine> {
        val boxes = grid.labels.filterNot { it.wide }.map { it.labelBox }.toSet()
        return lines.filter { it.box in boxes }
    }
}
