package app.lawnchair.layoutimport

import android.graphics.Bitmap
import android.graphics.Rect
import app.lawnchair.layoutimport.core.Box
import app.lawnchair.layoutimport.core.DetectedGrid
import app.lawnchair.layoutimport.core.GridDetector
import app.lawnchair.layoutimport.core.IconDescriptor
import app.lawnchair.layoutimport.core.MatchResolver
import app.lawnchair.layoutimport.core.NameMatcher
import app.lawnchair.layoutimport.core.TextLine
import app.lawnchair.sync.await
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

/**
 * Reads home screen screenshots: on-device OCR (ML Kit's bundled Latin model, so no image leaves the
 * phone) finds the labels, [GridDetector] puts them on a grid, and each label is matched to an
 * installed app by name and by the icon above it. Dock icons have no labels and are found by icon
 * alone; folder icons are recognised by the small app icons inside them.
 */
class ScreenshotAnalyzer(private val apps: InstalledAppIndex) {
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    /** OCR output for one image; cached by the caller so changing the column count is instant. */
    class Recognized(val image: SourceImage, val words: List<TextLine>)

    suspend fun recognize(image: SourceImage): Recognized {
        val result = recognizer.process(InputImage.fromBitmap(image.bitmap, 0)).await()
        val words = result.textBlocks.flatMap { block ->
            block.lines.flatMap { line -> line.elements.mapNotNull { e -> e.boundingBox?.let { TextLine(e.text, it.toBox()) } } }
        }
        return Recognized(image, words)
    }

    fun close() = recognizer.close()

    /** Builds the draft from recognized images. Runs on a background thread (icon matching is CPU work). */
    fun buildDraft(recognized: List<Recognized>, columnsHint: Int?): ImportDraft {
        var dock: List<Pair<Int, DraftEntry.App>> = emptyList()
        var dockSlots = 0
        val pages = recognized.mapIndexed { id, r ->
            val bitmap = r.image.bitmap
            val grid = GridDetector.detect(bitmap.width, bitmap.height, GridDetector.mergeWords(r.words), columnsHint)
            if (dock.isEmpty()) {
                findDock(bitmap, grid).takeIf { it.isNotEmpty() }?.let {
                    dock = it
                    dockSlots = grid.columns
                }
            }
            DraftPage(
                id = id,
                sourceIndex = r.image.sourceIndex,
                frameTimeMs = r.image.frameTimeMs,
                columns = grid.columns,
                items = grid.labels.map { label -> label.cell to resolve(bitmap, label.text, label.iconBox) },
            )
        }
        return ImportDraft(pages, dockSlots, dock).withFolderPagesDetected()
    }

    private fun resolve(bitmap: Bitmap, text: String, iconBox: Box): DraftEntry {
        val names = NameMatcher.rank(text, apps.candidates, minScore = 0.6f).associate { it.app.key to it.score }
        val icons = bestIconScores(bitmap, iconBox)
        val best = MatchResolver.resolve(names, icons).firstOrNull()
        if (best != null && (best.nameScore ?: 0f) >= NameMatcher.DEFAULT_MIN_SCORE) {
            return DraftEntry.App(text, best.key, best.combined)
        }
        // A label that is not an app name with an icon made of small app icons is a folder.
        val folderApps = folderContents(bitmap, iconBox)
        if (folderApps.size >= 2) return DraftEntry.Folder(text, text, folderApps)
        return if (best != null) DraftEntry.App(text, best.key, best.combined) else DraftEntry.App(text, null, 0f)
    }

    /** Best icon similarity per app, trying small vertical offsets because the icon position is estimated. */
    private fun bestIconScores(bitmap: Bitmap, box: Box): Map<String, Float> {
        val scores = HashMap<String, Float>()
        for (shift in floatArrayOf(-0.12f, 0f, 0.12f)) {
            val query = descriptorAt(bitmap, box.centerX, box.centerY + shift * box.height, box.width) ?: continue
            for (app in apps.apps) {
                val s = query.similarity(app.descriptor)
                if (s > (scores[app.key] ?: 0f)) scores[app.key] = s
            }
        }
        // Only strong icon evidence is worth passing on.
        return scores.filterValues { it >= 0.7f }
    }

    /** Folder icons show up to four apps in a 2×2 preview. */
    private fun folderContents(bitmap: Bitmap, box: Box): List<String> {
        val mini = box.width * 0.36f
        val offset = box.width * 0.2f
        return listOf(-1 to -1, 1 to -1, -1 to 1, 1 to 1).mapNotNull { (dx, dy) ->
            val query = descriptorAt(bitmap, box.centerX + dx * offset, box.centerY + dy * offset, mini) ?: return@mapNotNull null
            val best = apps.apps.maxByOrNull { query.similarity(it.descriptor) } ?: return@mapNotNull null
            best.key.takeIf { query.similarity(best.descriptor) >= 0.78f }
        }.distinct()
    }

    /**
     * Dock icons are unlabelled: slide an icon-sized window down the band below the grid at every
     * column centre, keep the height where the icons match installed apps best, then keep the
     * columns that matched convincingly.
     */
    private fun findDock(bitmap: Bitmap, grid: DetectedGrid): List<Pair<Int, DraftEntry.App>> {
        val range = grid.dockSearchRange()
        val step = grid.iconSize * 0.1f
        var bestY = -1f
        var bestTotal = 0f
        var bestRow: List<Pair<String, Float>?> = emptyList()
        var y = range.start
        while (y <= range.endInclusive) {
            val row = (0 until grid.columns).map { col ->
                val query = descriptorAt(bitmap, grid.columnCenterX(col), y, grid.iconSize) ?: return@map null
                apps.apps.map { it.key to query.similarity(it.descriptor) }.maxByOrNull { it.second }
            }
            val total = row.sumOf { (it?.second ?: 0f).toDouble() }.toFloat()
            if (total > bestTotal) {
                bestTotal = total
                bestY = y
                bestRow = row
            }
            y += step
        }
        if (bestY < 0) return emptyList()
        return bestRow.mapIndexedNotNull { col, match ->
            match?.takeIf { it.second >= MatchResolver.ICON_ONLY_MIN }?.let { col to DraftEntry.App("", it.first, it.second) }
        }
    }

    private fun descriptorAt(bitmap: Bitmap, cx: Float, cy: Float, size: Float): IconDescriptor? {
        val left = (cx - size / 2).toInt()
        val top = (cy - size / 2).toInt()
        val side = size.toInt()
        if (side < 8 || left < 0 || top < 0 || left + side > bitmap.width || top + side > bitmap.height) return null
        val crop = Bitmap.createBitmap(bitmap, left, top, side, side)
        return try {
            IconDescriptor.of(crop.descriptorPixels())
        } finally {
            if (crop !== bitmap) crop.recycle()
        }
    }

    private fun Rect.toBox() = Box(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())
}
