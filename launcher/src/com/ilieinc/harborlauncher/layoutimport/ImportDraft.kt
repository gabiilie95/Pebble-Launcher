package com.ilieinc.harborlauncher.layoutimport

import com.ilieinc.harborlauncher.layoutimport.core.Cell
import com.ilieinc.harborlauncher.layoutimport.core.LayoutMapper
import com.ilieinc.harborlauncher.layoutimport.core.MappedLayout
import com.ilieinc.harborlauncher.layoutimport.core.NameMatcher
import com.ilieinc.harborlauncher.layoutimport.core.SourceDock
import com.ilieinc.harborlauncher.layoutimport.core.SourcePage
import com.ilieinc.harborlauncher.layoutimport.core.TargetGrid

/** Something read off a screenshot, as the user reviews it. */
sealed interface DraftEntry {
    /** The text OCR read under the icon ("" for dock icons, which have no label). */
    val label: String

    /** An app; [appKey] is null when nothing matched well enough and the user must pick or drop it. */
    data class App(override val label: String, val appKey: String?, val confidence: Float) : DraftEntry

    /**
     * A folder; [name] is "" for a folder without one. [id] stays the same when the user renames
     * it, so pages of the folder's contents stay linked to it.
     */
    data class Folder(
        override val label: String,
        val name: String,
        val appKeys: List<String>,
        val id: String = name,
        /** The user set the contents by hand: [appKeys] is the whole folder. */
        val edited: Boolean = false,
    ) : DraftEntry
}

enum class PageRole { HOME, FOLDER_CONTENTS, SKIP }

data class DraftPage(
    val id: Int,
    val sourceIndex: Int,
    val frameTimeMs: Long?,
    val columns: Int,
    val items: List<Pair<Cell, DraftEntry>>,
    /** Rows of the source grid (the same for every page of one phone). */
    val rows: Int = 0,
    val role: PageRole = PageRole.HOME,
    /** With [PageRole.FOLDER_CONTENTS]: which folder ([DraftEntry.Folder.id]) this page's apps belong in. */
    val folderId: String? = null,
)

data class ImportDraft(
    val pages: List<DraftPage>,
    val dockSlots: Int,
    val dock: List<Pair<Int, DraftEntry.App>>,
    /** Text that sat on the grid but matched no installed app (widget text, apps not installed). */
    val ignored: List<String> = emptyList(),
) {
    /** The folders on the home pages, which folder content pages can belong to. */
    val folders: List<DraftEntry.Folder>
        get() = pages.filter { it.role == PageRole.HOME }
            .flatMap { page -> page.items.mapNotNull { it.second as? DraftEntry.Folder } }
            .distinctBy { it.id }

    val unmatchedCount: Int
        get() = pages.filter { it.role == PageRole.HOME }.sumOf { page ->
            page.items.count { (_, e) -> e is DraftEntry.App && e.appKey == null }
        } + dock.count { it.second.appKey == null }

    /** Apps from the opened-folder pages, by the folder they belong to. */
    private val folderPageApps: Map<String, List<String>>
        get() {
            val names = folders.associate { it.id to it.name }
            return pages
                .filter { it.role == PageRole.FOLDER_CONTENTS && it.folderId in names }
                .groupBy({ it.folderId!! }) { page -> page.items.mapNotNull { (_, e) -> (e as? DraftEntry.App)?.takeUnless { isTitleOf(it, names[page.folderId]) }?.appKey } }
                .mapValues { (_, lists) -> lists.flatten() }
        }

    /**
     * Everything that will go in [folder]: the apps of its opened pages, in their order, then any of
     * its preview's apps those pages did not show.
     */
    fun appsIn(folder: DraftEntry.Folder): List<String> = appsIn(folder, folderPageApps)

    private fun appsIn(folder: DraftEntry.Folder, pageApps: Map<String, List<String>>): List<String> = if (folder.edited) folder.appKeys else (pageApps[folder.id].orEmpty() + folder.appKeys).distinct()

    /** What will actually be written: folders filled from folder pages, unmatched entries left out. */
    fun toLayout(target: TargetGrid): MappedLayout<ImportItem> {
        val pageApps = folderPageApps
        val homePages = pages.filter { it.role == PageRole.HOME }.map { page ->
            SourcePage(
                columns = page.columns,
                rows = page.rows.takeIf { it > 0 },
                items =
                page.items.mapNotNull { (cell, entry) ->
                    when (entry) {
                        is DraftEntry.App -> entry.appKey?.let { cell to ImportItem.App(it) }

                        is DraftEntry.Folder -> {
                            val apps = appsIn(entry, pageApps)
                            when (apps.size) {
                                0 -> null
                                1 -> cell to ImportItem.App(apps.single())
                                else -> cell to ImportItem.Folder(entry.name, apps)
                            }
                        }
                    }
                },
            )
        }
        val dockItems = SourceDock<ImportItem>(dockSlots, dock.mapNotNull { (slot, e) -> e.appKey?.let { slot to ImportItem.App(it) } })
        return LayoutMapper.map(target, homePages, dockItems)
    }

    companion object {
        /** On a screenshot of an opened folder, the folder's own name is not one of its apps. */
        fun isTitleOf(entry: DraftEntry, folderName: String?): Boolean = !folderName.isNullOrEmpty() && NameMatcher.score(entry.label, folderName) >= 0.9f
    }
}

/** An item to write to the home screen. */
sealed interface ImportItem {
    data class App(val key: String) : ImportItem
    data class Folder(val name: String, val keys: List<String>) : ImportItem
}
