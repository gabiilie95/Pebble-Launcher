package app.lawnchair.layoutimport.core

import kotlin.math.abs

/** An opened folder seen on a screenshot or recording frame. */
data class FolderPanel(
    /** The folder's name as shown, or "" for a folder without a name. */
    val name: String,
    val titleBox: Box,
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
 * The panel's labels are told apart from the home screen labels still visible around it by
 * comparing with frames of the plain home screen: text that is there at the same place belongs to
 * the background.
 */
object FolderPanels {
    private val unnamedTitles = setOf("editname", "unnamedfolder", "foldername")

    /**
     * Text on this frame that could be an open folder's title, with the folder's name: "" for an
     * unnamed folder's placeholder, else the text itself when it reads like one of [folderNames].
     */
    fun titles(candidates: List<TextLine>, onGrid: Collection<TextLine>, folderNames: Collection<String>): List<Pair<TextLine, String>> =
        candidates.filter { it !in onGrid }.mapNotNull { line ->
            when {
                NameMatcher.normalize(line.text).compact in unnamedTitles -> line to ""
                folderNames.any { NameMatcher.score(line.text, it) >= 0.9f } -> line to line.text
                else -> null
            }
        }

    /**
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
    ): FolderPanel? {
        for ((title, name) in titles(candidates, onGrid, folderNames).sortedByDescending { it.first.box.centerY }) {
            val labels = candidates
                .filter { it !== title && it.box.centerY < title.box.centerY - rowPitch * 0.25f }
                .filter { it.box.centerY > title.box.centerY - rowPitch * 5f }
                .filterNot { line -> background.any { page -> page.any { sameText(it, line, rowPitch) } } }
            if (labels.isNotEmpty()) return FolderPanel(name, title.box, rows(labels, rowPitch * 0.3f))
        }
        return null
    }

    private fun rows(lines: List<TextLine>, tolerance: Float): List<List<TextLine>> {
        val rows = mutableListOf<MutableList<TextLine>>()
        for (line in lines.sortedBy { it.box.centerY }) {
            val row = rows.lastOrNull()
            if (row != null && line.box.centerY - row.first().box.centerY <= tolerance) row += line else rows += mutableListOf(line)
        }
        return rows.map { row -> row.sortedBy { it.box.centerX } }
    }

    internal fun sameText(a: TextLine, b: TextLine, rowPitch: Float): Boolean =
        abs(a.box.centerX - b.box.centerX) < rowPitch * 0.3f &&
            abs(a.box.centerY - b.box.centerY) < rowPitch * 0.3f &&
            NameMatcher.score(a.text, b.text) >= 0.85f
}
