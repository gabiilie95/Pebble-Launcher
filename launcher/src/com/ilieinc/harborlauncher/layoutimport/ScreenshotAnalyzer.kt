package com.ilieinc.harborlauncher.layoutimport

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.ilieinc.harborlauncher.layoutimport.core.Box
import com.ilieinc.harborlauncher.layoutimport.core.Cell
import com.ilieinc.harborlauncher.layoutimport.core.DetectedGrid
import com.ilieinc.harborlauncher.layoutimport.core.DetectedLabel
import com.ilieinc.harborlauncher.layoutimport.core.FolderLayouts
import com.ilieinc.harborlauncher.layoutimport.core.FrameContent
import com.ilieinc.harborlauncher.layoutimport.core.FrameReader
import com.ilieinc.harborlauncher.layoutimport.core.GridDetector
import com.ilieinc.harborlauncher.layoutimport.core.IconDescriptor
import com.ilieinc.harborlauncher.layoutimport.core.MatchResolver
import com.ilieinc.harborlauncher.layoutimport.core.NameMatcher
import com.ilieinc.harborlauncher.layoutimport.core.OcrLine
import com.ilieinc.harborlauncher.layoutimport.core.Raster
import com.ilieinc.harborlauncher.layoutimport.core.Span
import com.ilieinc.harborlauncher.layoutimport.core.TextLine
import com.ilieinc.harborlauncher.layoutimport.core.WidgetRegions
import com.ilieinc.harborlauncher.sync.await

/**
 * Reads home screen screenshots: on-device OCR (ML Kit's bundled Latin model, so no image leaves the
 * phone) finds the labels, [com.ilieinc.harborlauncher.layoutimport.core.GridDetector] puts them on a grid, and each label is matched to an
 * installed app by name and by the icon above it. Dock icons have no labels and are found by icon
 * alone; folder icons are recognised by the small app icons inside them. Frames that show an opened
 * folder ([FrameReader]) give that folder's full contents, page by page for a big folder.
 */
class ScreenshotAnalyzer(private val apps: InstalledAppIndex) {
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    /** OCR output for one image; cached by the caller so changing the column count is instant. */
    class Recognized(val image: SourceImage, val lines: List<OcrLine>)

    suspend fun recognize(image: SourceImage): Recognized {
        val result = recognizer.process(InputImage.fromBitmap(image.bitmap, 0)).await()
        val lines = result.textBlocks.flatMap { block ->
            block.lines.mapNotNull { line ->
                val box = line.boundingBox?.toBox() ?: return@mapNotNull null
                val words = line.elements.mapNotNull { e ->
                    e.boundingBox?.let { TextLine(e.text, it.toBox(), image.bitmap.textBrightness(it)) }
                }
                OcrLine(line.text, box, words.ifEmpty { listOf(TextLine(line.text, box, image.bitmap.textBrightness(line.boundingBox!!))) })
            }
        }
        return Recognized(image, lines)
    }

    fun close() = recognizer.close()

    /** Builds the draft from recognized images. Runs on a background thread (icon matching is CPU work). */
    fun buildDraft(recognized: List<Recognized>, columnsHint: Int?): ImportDraft {
        // Frames of one phone share a grid, so it is estimated from all of them together, and frames
        // that show an opened folder are told apart from home screen pages.
        val contents = HashMap<Recognized, FrameContent>()
        recognized.groupBy { it.image.bitmap.width to it.image.bitmap.height }.forEach { (size, group) ->
            val read = FrameReader.read(size.first, size.second, group.map { it.lines }, columnsHint)
            group.zip(read).forEach { (r, content) -> contents[r] = content }
        }
        val sourceRows = contents.values.maxOfOrNull { (it as? FrameContent.Home)?.grid?.rowsUsed ?: 0 } ?: 0

        var dock: List<Pair<Int, DraftEntry.App>> = emptyList()
        var dockSlots = 0
        var dockPageId: Int? = null
        var dockBoxes: Map<Int, Box> = emptyMap()
        val ignored = mutableListOf<String>()
        val ignoredLabels = mutableListOf<IgnoredLabel>()
        val panelNames = HashMap<Int, String?>()
        val pages = recognized.mapIndexedNotNull { id, r ->
            val bitmap = r.image.bitmap
            when (val content = contents.getValue(r)) {
                is FrameContent.Home -> {
                    // The same page again (swiping back, or after closing a folder) adds nothing.
                    if (content.duplicateOf != null) return@mapIndexedNotNull null
                    val grid = content.grid
                    // Until a page's dock matched an app for sure (a later page may show it better).
                    if (dock.none { it.second.appKey != null }) {
                        val (dockY, found) = findDock(bitmap, grid)
                        if (found.any { it.second.appKey != null } || (dock.isEmpty() && found.isNotEmpty()) || dockPageId == null) {
                            dock = found.map { it.first to it.second }
                            dockSlots = grid.columns
                            dockPageId = id
                            // Every slot gets a place, so the user can fill the ones no icon matched.
                            val y = found.map { it.third.centerY }.average().takeIf { found.isNotEmpty() }?.toFloat()
                                ?: dockY ?: grid.dockSearchRange().let { (it.start + it.endInclusive) / 2f }
                            val known = found.associate { it.first to it.third }
                            dockBoxes = (0 until grid.columns).associateWith { col ->
                                (known[col] ?: Box.centered(grid.columnCenterX(col), y, grid.iconSize)).relativeTo(bitmap)
                            }
                        }
                    }
                    val resolved = grid.labels.mapNotNull { label ->
                        val entry = resolve(bitmap, label)
                        if (entry == null) {
                            ignored += label.text
                            if (!label.wide) ignoredLabels += IgnoredLabel(id, label.cell, label.text)
                        }
                        entry?.let { label to it }
                    }
                    val items = resolved.map { (label, entry) -> label.cell to entry }
                    // Widgets take the cells no app or folder label holds.
                    val widgets = findWidgets(r, grid, sourceRows, resolved.map { it.first })
                    val widgetCells = widgets.flatMap { (cell, w, _) -> covered(cell, w.span) }.toSet()
                    val texts = widgets.flatMap { it.second.text }.toSet()
                    ignored.removeAll { it in texts }
                    val folders = unlabelledFolders(bitmap, grid, sourceRows, id).filterNot { it.first in widgetCells }
                    // Every label's place, matched or not: a label can still turn out to be a folder.
                    val boxes = grid.labels.associate { it.cell to itemBox(it, grid.columnPitch) } +
                        widgets.associate { it.first to it.third } + folders.associate { it.first to it.third }
                    // Cells nothing was read in, so the user can add what the matcher missed.
                    val taken = boxes.keys + widgetCells
                    val free = (0 until sourceRows).flatMap { row -> (0 until grid.columns).map { Cell(it, row) } }
                        .filter { it !in taken }
                        .associateWith { WidgetRegions.cellBox(grid.geometry, sourceRows, it) }
                        .filterValues { it.top >= 0f && it.bottom <= bitmap.height }
                    DraftPage(
                        id = id,
                        sourceIndex = r.image.sourceIndex,
                        frameTimeMs = r.image.frameTimeMs,
                        columns = grid.columns,
                        rows = sourceRows,
                        items = items + widgets.map { it.first to it.second } + folders.map { it.first to it.second },
                        preview = bitmap.preview(),
                        boxes = boxes.mapValues { it.value.relativeTo(bitmap) },
                        freeCells = free.mapValues { it.value.relativeTo(bitmap) },
                    )
                }

                is FrameContent.OpenFolder -> {
                    val items = content.apps.mapNotNull { label ->
                        val entry = resolve(bitmap, label, folders = false)
                        if (entry == null) ignored += label.text
                        entry?.let { label.cell to it }
                    }
                    // A folder frame whose labels could not be read has nothing to add.
                    if (items.isEmpty()) return@mapIndexedNotNull null
                    panelNames[id] = content.name
                    DraftPage(
                        id = id,
                        sourceIndex = r.image.sourceIndex,
                        frameTimeMs = r.image.frameTimeMs,
                        columns = content.columns,
                        rows = (content.apps.maxOfOrNull { it.cell.row } ?: -1) + 1,
                        items = items,
                        role = PageRole.FOLDER_CONTENTS,
                        preview = bitmap.preview(),
                        boxes = content.apps.associate { it.cell to itemBox(it, content.geometry.columnPitch).relativeTo(bitmap) },
                    )
                }
            }
        }
        val draft = linkFolderPages(ImportDraft(pages, dockSlots, dock, emptyList(), dockPageId, dockBoxes), panelNames, ignoredLabels)
        // Labels that became folders once their opened panel was seen are no longer ignored.
        val used = draft.folders.map { it.label }.toSet()
        return draft.copy(ignored = ignored.filterNot { it in used })
    }

    /**
     * Widgets on a home page ([WidgetRegions]), each with a crop of how it looks there. Which widget
     * it is gets decided later ([LayoutImportSession]), once the installed widgets are loaded.
     */
    private fun findWidgets(r: Recognized, grid: DetectedGrid, rows: Int, labels: List<DetectedLabel>): List<Triple<Cell, DraftEntry.Widget, Box>> {
        val bitmap = r.image.bitmap
        val occupied = labels.flatMap { if (it.wide) covered(it.cell, Span(2, 2)) else listOf(it.cell) }.toSet()
        val labelBoxes = labels.map { it.labelBox }.toSet()
        val statusBar = bitmap.height * 0.05f
        val text = r.lines.flatMap { GridDetector.splitAtGaps(it.words) }
            .map { it.copy(text = it.text.trim()) }
            .filter { it.text.isNotEmpty() && it.box.centerY > statusBar }
            .filterNot { line -> labelBoxes.any { line.box.centerX in it.left..it.right && line.box.centerY in it.top..it.bottom } }
        val raster = bitmap.raster(RASTER_WIDTH)
        return WidgetRegions.find(raster, grid.geometry, rows, occupied, text).map { region ->
            val crop = bitmap.crop(region.box)
            val label = region.text.firstOrNull { line -> line.count { it.isLetter() } >= 3 } ?: region.text.firstOrNull().orEmpty()
            Triple(region.cell, DraftEntry.Widget(label, null, Span(region.spanX, region.spanY), 0f, crop, region.text), region.box)
        }
    }

    /**
     * Folders without a name have no label, so the grid has nothing at their cell: empty cells are
     * checked for a folder icon's preview of small app icons.
     */
    private fun unlabelledFolders(bitmap: Bitmap, grid: DetectedGrid, rows: Int, pageId: Int): List<Triple<Cell, DraftEntry, Box>> {
        val g = grid.geometry
        val taken = grid.labels.flatMap { label ->
            if (label.wide) {
                listOf(label.cell, Cell(label.cell.col + 1, label.cell.row), Cell(label.cell.col, label.cell.row + 1), Cell(label.cell.col + 1, label.cell.row + 1))
            } else {
                listOf(label.cell)
            }
        }.toSet()
        val found = mutableListOf<Triple<Cell, DraftEntry, Box>>()
        for (row in 0 until rows) {
            for (col in 0 until g.columns) {
                val cell = Cell(col, row)
                if (cell in taken) continue
                val labelTop = g.labelCenterY(row) - g.labelHeight / 2f
                val box = Box.centered(g.columnCenterX(col), g.iconCenterY(labelTop), g.iconSize)
                val apps = folderContents(bitmap, box, FolderLayouts.ALL) ?: continue
                found += Triple(cell, DraftEntry.Folder("", "", apps, id = "unnamed-$pageId-$col-$row"), box)
            }
        }
        return found
    }

    /** A home label that matched no app, kept in case an opened folder shows it was a folder's name. */
    private data class IgnoredLabel(val pageId: Int, val cell: Cell, val text: String)

    /**
     * Links each opened-folder page to its folder on the home pages: by name, or for a folder
     * without one (or whose title was not read) by the apps its icon showed. The next page of a big
     * folder (swiped sideways in the panel) shows other apps, so it follows the page before it.
     */
    private fun linkFolderPages(draft: ImportDraft, panelNames: Map<Int, String?>, ignoredLabels: List<IgnoredLabel>): ImportDraft {
        var pages = draft.pages
        // The page just before: its id, its panel's name and the folder it was linked to.
        var previous: Triple<Int, String?, String>? = null
        val pageIds = pages.map { it.id }
        for (pageId in pageIds.filter { it in panelNames }) {
            val name = panelNames[pageId]
            val page = pages.first { it.id == pageId }
            val homePages = pages.filter { it.role == PageRole.HOME }
            val folders = homePages.flatMap { p -> p.items.mapNotNull { it.second as? DraftEntry.Folder } }
            val keys = page.items.mapNotNull { (it.second as? DraftEntry.App)?.appKey }.toSet()
            var folderId = if (!name.isNullOrEmpty()) {
                folders.firstOrNull { NameMatcher.score(it.name, name) >= 0.9f }?.id
            } else {
                folders.filter { name == null || it.name.isEmpty() }
                    .map { it to it.appKeys.count { key -> key in keys } }
                    .filter { it.second > 0 }
                    .maxByOrNull { it.second }?.first?.id
            }
            val before = previous
            // Ids are frame positions: a home frame in between (even a repeat that was dropped) means
            // the folder was closed.
            val follows = before != null && before.first == pageId - 1
            if (folderId == null && follows && (before!!.second == name || name == null)) folderId = before.third
            if (folderId == null && !name.isNullOrEmpty()) {
                // The folder's label was read as an app's (a folder named after an app) or matched
                // nothing: its opened panel shows it is a folder.
                val asApp = homePages.firstNotNullOfOrNull { p ->
                    p.items.firstOrNull { (_, e) -> e is DraftEntry.App && NameMatcher.score(e.label, name) >= 0.9f }?.let { p.id to it.first }
                }
                val home = asApp ?: ignoredLabels.firstOrNull { NameMatcher.score(it.text, name) >= 0.9f }
                    ?.takeIf { label -> homePages.any { it.id == label.pageId } }?.let { it.pageId to it.cell }
                if (home != null) {
                    val (homePageId, cell) = home
                    val label = homePages.first { it.id == homePageId }.items.firstOrNull { it.first == cell }?.second?.label
                        ?: ignoredLabels.first { it.pageId == homePageId && it.cell == cell }.text
                    val folder = DraftEntry.Folder(label, label, emptyList(), id = "named-$homePageId-${cell.col}-${cell.row}")
                    pages = pages.map { p ->
                        if (p.id != homePageId) p else p.copy(items = p.items.filterNot { it.first == cell } + (cell to folder))
                    }
                    folderId = folder.id
                }
            }
            if (folderId == null) {
                // Its folder was not recognised on any home page (an unnamed folder whose preview did
                // not match, for one): keep the apps in a folder on the page it was opened from,
                // in the first free cell, one where no label was read if there is one.
                val homePage = pages.take(pages.indexOfFirst { it.id == pageId }).lastOrNull { it.role == PageRole.HOME }
                val cell = homePage?.let { p ->
                    val taken = p.items.map { it.first }.toSet()
                    // A folder without a name sits where no label was read, so those cells come first.
                    val unlabelled = p.freeCells.keys.sortedWith(compareBy({ it.row }, { it.col })).firstOrNull { it !in taken }
                    unlabelled ?: (0 until maxOf(p.rows, 1) + 1).asSequence().flatMap { row -> (0 until p.columns).asSequence().map { Cell(it, row) } }
                        .firstOrNull { it !in taken }
                }
                if (homePage != null && cell != null) {
                    val folder = DraftEntry.Folder(name.orEmpty(), name.orEmpty(), emptyList(), id = "opened-$pageId")
                    pages = pages.map { p -> if (p.id == homePage.id) p.copy(items = p.items + (cell to folder)) else p }
                    folderId = folder.id
                }
            }
            pages = pages.map { if (it.id == pageId) it.copy(folderId = folderId) else it }
            previous = folderId?.let { Triple(pageId, name, it) }
        }
        return draft.copy(pages = pages)
    }

    /**
     * What a label is: an app, a folder, an app the user must pick (some evidence, not enough), or
     * null for text that is not an app at all (a widget's text, an app that is not installed).
     */
    private fun resolve(bitmap: Bitmap, label: DetectedLabel, folders: Boolean = true): DraftEntry? {
        val text = label.text
        if (label.wide && folders) {
            // Only a large folder has app icons inside a 2×2 block; widget text has none.
            val apps = folderContents(bitmap, label.iconBox, listOf(FolderLayouts.FOUR))
            return apps?.let { DraftEntry.Folder(text, text, it) }
        }
        val names = NameMatcher.rank(text, apps.candidates, minScore = 0.5f).associate { it.app.key to it.score }
        val icons = iconScores(bitmap, label.iconBox)
        val nameMatch = names.maxByOrNull { it.value }?.key
        val folderApps = if (folders) folderContents(bitmap, label.iconBox, FolderLayouts.ALL) else null
        // Folders are often named after an app they hold ("Photos", "YouTube"): the icon decides.
        if (folderApps != null && (nameMatch == null || (icons[nameMatch] ?: 0f) < FOLDER_NOT_APP_ICON)) {
            return DraftEntry.Folder(text, text, folderApps)
        }
        // Every app's icon score goes in, so an icon that is clearly not the named app's can veto it.
        val best = MatchResolver.resolve(names, icons).firstOrNull()
        // The likeliest apps whatever was accepted, for the user (or Gemini) to choose from.
        val suggestions = (names.keys + icons.keys).map { MatchResolver.Scored(it, names[it], icons[it]) }
            .sortedByDescending { it.combined }
            .take(SUGGESTIONS)
            .map { it.key }
        return when {
            best != null -> DraftEntry.App(text, best.key, best.combined, suggestions)

            // Ask only when there is real evidence; anything weaker is text that is not an app.
            names.values.any { it >= NameMatcher.DEFAULT_MIN_SCORE } || icons.values.any { it >= UNSURE_ICON } -> DraftEntry.App(text, null, 0f, suggestions)

            else -> null
        }
    }

    /** Icon similarity per app, trying small offsets because the icon position is estimated. */
    private fun iconScores(bitmap: Bitmap, box: Box): Map<String, Float> {
        val scores = HashMap<String, Float>()
        for (dy in floatArrayOf(-0.1f, 0f, 0.1f)) {
            val query = descriptorAt(bitmap, box.centerX, box.centerY + dy * box.height, box.width) ?: continue
            for (app in apps.apps) {
                val s = query.similarity(app.descriptor)
                if (s > (scores[app.key] ?: 0f)) scores[app.key] = s
            }
        }
        return scores
    }

    /** The apps shown in a folder icon's preview, or null when it does not look like a folder. */
    private fun folderContents(bitmap: Bitmap, box: Box, layouts: List<List<FolderLayouts.Slot>>): List<String>? {
        val perLayout = layouts.map { layout ->
            FolderLayouts.slots(box, layout).map { slot ->
                val query = descriptorAt(bitmap, slot.centerX, slot.centerY, slot.width) ?: return@map null
                apps.apps.map { it.key to query.similarity(it.descriptor) }.maxByOrNull { it.second }
            }
        }
        return FolderLayouts.best(perLayout, minScore = FOLDER_PREVIEW_MIN)
    }

    /**
     * Dock icons are unlabelled: slide an icon-sized window down the band below the grid at every
     * column centre, keep the height where the icons match installed apps best, then keep the
     * columns that matched convincingly, and ask about the ones that came close (icons drawn in
     * another launcher's shape, like One UI's). Returns that height (null when nothing was found
     * at all) with the slots.
     */
    private fun findDock(bitmap: Bitmap, grid: DetectedGrid): Pair<Float?, List<Triple<Int, DraftEntry.App, Box>>> {
        val range = grid.dockSearchRange()
        val step = grid.iconSize * 0.1f
        var bestY = -1f
        var bestTotal = 0f
        var bestRow: List<List<Pair<String, Float>>?> = emptyList()
        var y = range.start
        while (y <= range.endInclusive) {
            val row = (0 until grid.columns).map { col ->
                val query = descriptorAt(bitmap, grid.columnCenterX(col), y, grid.iconSize) ?: return@map null
                apps.apps.map { it.key to query.similarity(it.descriptor) }.sortedByDescending { it.second }.take(SUGGESTIONS)
            }
            val total = row.sumOf { (it?.firstOrNull()?.second ?: 0f).toDouble() }.toFloat()
            if (total > bestTotal) {
                bestTotal = total
                bestY = y
                bestRow = row
            }
            y += step
        }
        if (bestY < 0) return null to emptyList()
        return bestY to bestRow.mapIndexedNotNull { col, ranked ->
            val top = ranked?.firstOrNull() ?: return@mapIndexedNotNull null
            val box = Box.centered(grid.columnCenterX(col), bestY, grid.iconSize)
            val suggestions = ranked.map { r -> r.first }
            when {
                top.second >= MatchResolver.ICON_ONLY_MIN -> Triple(col, DraftEntry.App("", top.first, top.second, suggestions), box)
                top.second >= UNSURE_ICON -> Triple(col, DraftEntry.App("", null, 0f, suggestions), box)
                else -> null
            }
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

    private companion object {
        /** Width of the scaled-down copy widget detection works on. */
        const val RASTER_WIDTH = 320

        /** Likeliest apps kept per item, for the picker and the Gemini check. */
        const val SUGGESTIONS = 6

        /** Width of the screenshot copies the review screen draws its boxes on. */
        const val PREVIEW_WIDTH = 540

        /** A folder's preview icons must each match an installed app at least this well. */
        const val FOLDER_PREVIEW_MIN = 0.78f

        /** Below this, the icon above an app-named label is not that app's icon. */
        const val FOLDER_NOT_APP_ICON = 0.8f

        /** An icon this close to an app's is worth asking about, even with an unreadable name. */
        const val UNSURE_ICON = 0.75f
    }

    private fun Rect.toBox() = Box(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())

    /** An item's icon and label together, a cell wide. */
    private fun itemBox(label: DetectedLabel, columnPitch: Float): Box {
        val icon = label.iconBox
        val halfWidth = maxOf(icon.width, if (label.wide) columnPitch * 2f else columnPitch) * 0.46f
        return Box(icon.centerX - halfWidth, icon.top - icon.height * 0.08f, icon.centerX + halfWidth, label.labelBox.bottom + label.labelBox.height * 0.2f)
    }

    private fun Box.relativeTo(bitmap: Bitmap) = Box(left / bitmap.width, top / bitmap.height, right / bitmap.width, bottom / bitmap.height)

    /** A copy small enough to keep for every page of the review screen. */
    private fun Bitmap.preview(): Bitmap {
        val w = minOf(PREVIEW_WIDTH, width)
        return Bitmap.createScaledBitmap(this, w, (height.toLong() * w / width).toInt().coerceAtLeast(1), true)
    }

    private fun covered(cell: Cell, span: Span) = (0 until span.y).flatMap { dy -> (0 until span.x).map { dx -> Cell(cell.col + dx, cell.row + dy) } }

    private fun Bitmap.raster(targetWidth: Int): Raster {
        val w = minOf(targetWidth, width)
        val h = (height.toLong() * w / width).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(this, w, h, true)
        val pixels = IntArray(w * h)
        scaled.getPixels(pixels, 0, w, 0, 0, w, h)
        if (scaled !== this) scaled.recycle()
        for (i in pixels.indices) pixels[i] = pixels[i] and 0xFFFFFF
        return Raster(w, h, pixels, w.toFloat() / width)
    }

    private fun Bitmap.crop(box: Box): Bitmap? {
        val left = box.left.toInt().coerceIn(0, width - 1)
        val top = box.top.toInt().coerceIn(0, height - 1)
        val right = box.right.toInt().coerceIn(left + 1, width)
        val bottom = box.bottom.toInt().coerceIn(top + 1, height)
        val crop = Bitmap.createBitmap(this, left, top, right - left, bottom - top)
        // Small enough to keep for every widget in the review screen.
        val scale = minOf(1f, 480f / crop.width)
        return if (scale < 1f) Bitmap.createScaledBitmap(crop, (crop.width * scale).toInt(), (crop.height * scale).toInt(), true).also { if (it !== crop) crop.recycle() } else crop
    }

    /**
     * How bright text is drawn: the 95th percentile of luma in its box (the glyphs, not the
     * background around them). A launcher dims the home screen behind an opened folder.
     */
    private fun Bitmap.textBrightness(rect: Rect): Float? {
        val left = rect.left.coerceIn(0, width)
        val top = rect.top.coerceIn(0, height)
        val right = rect.right.coerceIn(0, width)
        val bottom = rect.bottom.coerceIn(0, height)
        if (right - left < 2 || bottom - top < 2) return null
        val stepX = maxOf(1, (right - left) / 24)
        val stepY = maxOf(1, (bottom - top) / 12)
        val histogram = IntArray(256)
        var n = 0
        for (y in top until bottom step stepY) {
            for (x in left until right step stepX) {
                val p = getPixel(x, y)
                histogram[((p shr 16 and 0xFF) * 299 + (p shr 8 and 0xFF) * 587 + (p and 0xFF) * 114) / 1000]++
                n++
            }
        }
        var seen = 0
        for (v in 255 downTo 0) {
            seen += histogram[v]
            if (seen >= n * 0.05f) return v.toFloat()
        }
        return null
    }
}
