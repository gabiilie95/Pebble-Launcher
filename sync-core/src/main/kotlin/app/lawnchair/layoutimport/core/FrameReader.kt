package app.lawnchair.layoutimport.core

/** What one screenshot or recording frame shows. */
sealed interface FrameContent {
    /** A home screen page. */
    data class Home(val grid: DetectedGrid) : FrameContent

    /**
     * An opened folder (one page of it, for a big folder). [apps] are the labels inside the panel,
     * with their place in the panel's own grid as [DetectedLabel.cell].
     */
    data class OpenFolder(
        /** The folder's name, or "" for a folder without one. */
        val name: String,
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
    fun read(width: Int, height: Int, frames: List<List<OcrLine>>, columnsHint: Int? = null): List<FrameContent> {
        val candidates = frames.map { GridDetector.labelCandidates(height, it) }
        val rough = GridDetector.estimate(width, height, candidates, columnsHint)
        val placed = candidates.map { GridDetector.place(rough, it) }
        val onGrid = candidates.zip(placed).map { (lines, grid) -> onGridLines(lines, grid) }

        // A folder's name sits on the home grid on one frame and, once opened, below its panel on
        // another. Text that only ever shows at one place (a big folder's own label, seen on one
        // screenshot) is therefore not taken for an open folder's title.
        val names = placed.flatMap { grid -> grid.labels.map { it.text } }.distinct()
        val notTitles = candidates.indices.map { i ->
            FolderPanels.titles(candidates[i], onGrid[i], names).filter { (line, name) ->
                name.isNotEmpty() && placed.indices.none { j ->
                    j != i && placed[j].labels.any { label ->
                        NameMatcher.score(label.text, line.text) >= 0.9f &&
                            !FolderPanels.sameText(TextLine(label.text, label.labelBox), line, rough.rowPitch)
                    }
                }
            }.map { it.first }
        }
        val excluded = onGrid.zip(notTitles) { a, b -> a + b }
        val maybeOpen = candidates.indices.map { i -> FolderPanels.titles(candidates[i], excluded[i], names).isNotEmpty() }
        val background = candidates.filterIndexed { i, _ -> !maybeOpen[i] }
        val panels = candidates.indices.map { i ->
            if (maybeOpen[i]) FolderPanels.find(candidates[i], excluded[i], names, background, rough.rowPitch) else null
        }

        val homeCandidates = candidates.filterIndexed { i, _ -> panels[i] == null }
        val geometry = if (panels.any { it != null } && homeCandidates.isNotEmpty()) {
            GridDetector.estimate(width, height, homeCandidates, columnsHint)
        } else {
            rough
        }
        return candidates.indices.map { i ->
            val panel = panels[i] ?: return@map FrameContent.Home(GridDetector.place(geometry, candidates[i]))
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
            FrameContent.OpenFolder(panel.name, geometry, panel.rows.maxOf { it.size }, apps)
        }
    }

    /** The candidates placed as app labels (not wide ones: an open folder's title can sit between columns). */
    private fun onGridLines(lines: List<TextLine>, grid: DetectedGrid): List<TextLine> {
        val boxes = grid.labels.filterNot { it.wide }.map { it.labelBox }.toSet()
        return lines.filter { it.box in boxes }
    }
}
