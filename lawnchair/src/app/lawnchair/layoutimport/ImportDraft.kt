package app.lawnchair.layoutimport

import app.lawnchair.layoutimport.core.Cell
import app.lawnchair.layoutimport.core.LayoutMapper
import app.lawnchair.layoutimport.core.MappedLayout
import app.lawnchair.layoutimport.core.NameMatcher
import app.lawnchair.layoutimport.core.SourceDock
import app.lawnchair.layoutimport.core.SourcePage
import app.lawnchair.layoutimport.core.TargetGrid

/** Something read off a screenshot, as the user reviews it. */
sealed interface DraftEntry {
    /** The text OCR read under the icon ("" for dock icons, which have no label). */
    val label: String

    /** An app; [appKey] is null when nothing matched well enough and the user must pick or drop it. */
    data class App(override val label: String, val appKey: String?, val confidence: Float) : DraftEntry

    data class Folder(override val label: String, val name: String, val appKeys: List<String>) : DraftEntry
}

enum class PageRole { HOME, FOLDER_CONTENTS, SKIP }

data class DraftPage(
    val id: Int,
    val sourceIndex: Int,
    val frameTimeMs: Long?,
    val columns: Int,
    val items: List<Pair<Cell, DraftEntry>>,
    val role: PageRole = PageRole.HOME,
    /** With [PageRole.FOLDER_CONTENTS]: which folder (by name) this page's apps belong in. */
    val folderName: String? = null,
)

data class ImportDraft(
    val pages: List<DraftPage>,
    val dockSlots: Int,
    val dock: List<Pair<Int, DraftEntry.App>>,
) {
    val folderNames: List<String>
        get() = pages.filter { it.role == PageRole.HOME }
            .flatMap { page -> page.items.mapNotNull { (it.second as? DraftEntry.Folder)?.name } }
            .distinct()

    val unmatchedCount: Int
        get() = pages.filter { it.role == PageRole.HOME }.sumOf { page ->
            page.items.count { (_, e) -> e is DraftEntry.App && e.appKey == null }
        } + dock.count { it.second.appKey == null }

    /**
     * A screen recording that opens a folder shows the folder's name above its apps. Such a page is
     * marked as that folder's contents instead of being a home screen page of its own.
     */
    fun withFolderPagesDetected(): ImportDraft {
        val names = folderNames
        if (names.isEmpty()) return this
        return copy(
            pages = pages.map { page ->
                if (page.role != PageRole.HOME) return@map page
                val title = page.items.firstNotNullOfOrNull { (_, entry) ->
                    names.firstOrNull { name -> NameMatcher.score(entry.label, name) >= 0.9f }
                } ?: return@map page
                val hasFolderOfThatName = page.items.any { (_, e) -> e is DraftEntry.Folder && e.name == title }
                if (hasFolderOfThatName) page else page.copy(role = PageRole.FOLDER_CONTENTS, folderName = title)
            },
        )
    }

    /** What will actually be written: folders filled from folder pages, unmatched entries left out. */
    fun toLayout(target: TargetGrid): MappedLayout<ImportItem> {
        val extraFolderApps = pages
            .filter { it.role == PageRole.FOLDER_CONTENTS && it.folderName != null }
            .groupBy({ it.folderName!! }) { page ->
                page.items.mapNotNull { (_, e) ->
                    (e as? DraftEntry.App)?.takeIf { NameMatcher.score(e.label, page.folderName!!) < 0.9f }?.appKey
                }
            }
            .mapValues { (_, lists) -> lists.flatten() }

        val homePages = pages.filter { it.role == PageRole.HOME }.map { page ->
            SourcePage(
                page.columns,
                page.items.mapNotNull { (cell, entry) ->
                    when (entry) {
                        is DraftEntry.App -> entry.appKey?.let { cell to ImportItem.App(it) }

                        is DraftEntry.Folder -> {
                            val apps = (entry.appKeys + extraFolderApps[entry.name].orEmpty()).distinct()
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
}

/** An item to write to the home screen. */
sealed interface ImportItem {
    data class App(val key: String) : ImportItem
    data class Folder(val name: String, val keys: List<String>) : ImportItem
}
