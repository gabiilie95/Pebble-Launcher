package com.ilieinc.harborlauncher.sync.core

/**
 * One row of a home screen layout (Launcher3's `favorites` table), with the columns that say what the
 * item is and where it sits. [id] and [container] are row ids of the database the row came from.
 */
data class LayoutItem(
    val id: Long,
    val itemType: Int,
    val container: Long,
    val screen: Int,
    val cellX: Int,
    val cellY: Int,
    val spanX: Int,
    val spanY: Int,
    val rank: Int,
    val title: String?,
    val intent: String?,
    val provider: String?,
) {
    val isContainer: Boolean get() = itemType == LayoutMerge.TYPE_FOLDER || itemType == LayoutMerge.TYPE_APP_PAIR
}

/** The grid of the device a merge is written for. */
data class LayoutGrid(
    val columns: Int,
    val rows: Int,
    val hotseat: Int,
    /** Rows at the top of the first page that hold the At a Glance / search bar, not icons. */
    val reservedTopRowsOnFirstPage: Int = 0,
)

/**
 * Merges home screen layouts item by item instead of letting one device's whole layout replace the
 * other's.
 *
 * Sync used to be "last writer wins" on the whole layout: a device that had not yet applied the
 * group's newest layout (updates wait until you leave the home screen) and then changed anything
 * uploaded its own, older layout over it, so icons another device had added vanished from every
 * device. A device also uploaded the items it could not show itself (another phone's pinned
 * shortcuts, widgets of apps it does not have, dock icons that did not fit its smaller dock) as
 * deleted.
 *
 * This is a three-way merge, like a version control merge. [base] is this device's layout at its
 * last sync, [local] its layout now, [remote] the group's layout in the cloud. The result is
 * written in this device's grid:
 *
 *  * Items are matched across devices by what they are (app, shortcut, widget provider, folder
 *    title), never by row id, which differs on every device.
 *  * An item stays unless one side removed it on purpose: it was in [base], the other side still
 *    has it unchanged, and this side removed it. An item missing from [base] but in [remote] is one
 *    this device never had (added elsewhere, or one it cannot show), so it is kept.
 *  * Moves made by the other device are taken over when this device left the item where it was, and
 *    the target is free. Positions only compare when both grids are the same; across grids only a
 *    change of folder or dock/home screen is taken over.
 *  * With no [base] (the first sync after an update) nothing is removed: the result is the union.
 */
object LayoutMerge {
    const val DESKTOP = -100L
    const val HOTSEAT = -101L

    const val TYPE_APPLICATION = 0
    const val TYPE_SHORTCUT = 1
    const val TYPE_FOLDER = 2
    const val TYPE_APPWIDGET = 4
    const val TYPE_CUSTOM_APPWIDGET = 5
    const val TYPE_DEEP_SHORTCUT = 6
    const val TYPE_APP_PAIR = 10

    sealed interface Container {
        data object Desktop : Container

        data object Hotseat : Container

        /** A folder (or app pair) row of the local layout. */
        data class LocalFolder(val id: Long) : Container

        /** A folder of the remote layout that the merge adds; its new row id is known only once inserted. */
        data class RemoteFolder(val id: Long) : Container
    }

    sealed interface Source {
        data class Local(val id: Long) : Source

        data class Remote(val id: Long) : Source
    }

    data class Placement(
        val container: Container,
        val screen: Int,
        val cellX: Int,
        val cellY: Int,
        val spanX: Int,
        val spanY: Int,
        val rank: Int,
    )

    data class MergedItem(val source: Source, val placement: Placement, val isContainer: Boolean)

    data class Result(
        /** Every item of the merged layout. Containers come before the items inside them. */
        val items: List<MergedItem>,
        /** Local rows the merge removes. */
        val deleted: Set<Long>,
        /** Local rows that move. */
        val moved: Set<Long>,
        /** Remote rows the merge adds. */
        val added: Set<Long>,
    ) {
        /** Whether the merged layout differs from the local one. */
        val changesLocal: Boolean get() = deleted.isNotEmpty() || moved.isNotEmpty() || added.isNotEmpty()
    }

    // ------------------------------------------------------------------ identity

    /** Where an item sits, in terms that mean the same on every device. */
    private data class Slot(val container: String, val screen: Int, val cellX: Int, val cellY: Int, val spanX: Int, val spanY: Int) {
        val inFolder: Boolean get() = container != DESKTOP_KEY && container != HOTSEAT_KEY
    }

    private const val DESKTOP_KEY = "d"
    private const val HOTSEAT_KEY = "h"

    /** A layout with every item's cross-device identity. */
    private class Keyed(val items: List<LayoutItem>) {
        val byId: Map<Long, LayoutItem> = items.associateBy { it.id }
        val keyOf: Map<Long, String> = keys(items)
        val byKey: Map<String, LayoutItem> = items.mapNotNull { item -> keyOf[item.id]?.let { it to item } }.toMap()

        fun containerKey(container: Long): String = when (container) {
            DESKTOP -> DESKTOP_KEY
            HOTSEAT -> HOTSEAT_KEY
            else -> keyOf[container] ?: "?$container"
        }

        fun slot(item: LayoutItem): Slot = when (item.container) {
            DESKTOP -> Slot(DESKTOP_KEY, item.screen, item.cellX, item.cellY, item.spanX, item.spanY)
            // The hotseat position is the screen column; cells do not matter there.
            HOTSEAT -> Slot(HOTSEAT_KEY, item.screen, 0, 0, 1, 1)
            // Inside a folder only the folder counts: ranks shift whenever anything in it changes.
            else -> Slot(containerKey(item.container), 0, 0, 0, 1, 1)
        }
    }

    /**
     * Cross-device identity of every item: what it is, plus a number for duplicates (the same app
     * twice), counted in reading order.
     *
     * A folder is identified by its contents (the first of its items), not by its title or its place:
     * places differ between grids, and several folders can share a title (or have none), which used
     * to make the phone and the Fold match up different folders and shuffle icons between them.
     */
    fun keys(items: List<LayoutItem>): Map<Long, String> {
        val result = HashMap<Long, String>()
        fun pad(n: Int) = (n.toLong() - Int.MIN_VALUE).toString().padStart(11, '0')
        fun order(item: LayoutItem): String {
            val where = when (item.container) {
                DESKTOP -> "0"
                HOTSEAT -> "1"
                else -> "2"
            }
            return listOf(where, pad(item.screen), pad(item.cellY), pad(item.cellX), pad(item.rank), item.id.toString().padStart(20, '0')).joinToString("|")
        }
        items.filter { !it.isContainer }
            .groupBy { identity(it) }
            .forEach { (base, group) ->
                group.sortedBy { order(it) }.forEachIndexed { n, item -> result[item.id] = "$base#$n" }
            }
        // App pairs hold apps; folders may hold app pairs too.
        for (type in listOf(TYPE_APP_PAIR, TYPE_FOLDER)) {
            val containers = items.filter { it.isContainer && it.itemType == type }
            val anchored = HashMap<Long, String>()
            for (container in containers) {
                val first = items.filter { it.container == container.id }.mapNotNull { result[it.id] }.minOrNull()
                if (first != null) anchored[container.id] = "c|$type|$first"
            }
            anchored.forEach { (id, key) -> result[id] = key }
            // Empty ones (rare): by title and place.
            containers.filter { it.id !in anchored }
                .groupBy { "c|$type|empty|${it.title.orEmpty()}" }
                .forEach { (base, group) -> group.sortedBy { order(it) }.forEachIndexed { n, item -> result[item.id] = "$base#$n" } }
        }
        return result
    }

    private fun identity(item: LayoutItem): String = when (item.itemType) {
        TYPE_APPWIDGET, TYPE_CUSTOM_APPWIDGET -> "w|${item.itemType}|${item.provider.orEmpty()}"
        else -> "i|${item.itemType}|${intentKey(item.intent)}"
    }

    /**
     * The parts of an intent URI that say what it opens. Launch flags and the like differ between
     * devices and Android versions for the same app.
     */
    fun intentKey(intent: String?): String {
        if (intent == null) return ""
        val start = intent.indexOf("#Intent;")
        if (start < 0) return intent
        val parts = intent.substring(start + "#Intent;".length).split(';')
            .filter { it.isNotEmpty() && it != "end" }
            .filter { part -> IGNORED_INTENT_PARTS.none { part.startsWith(it) } }
            .sorted()
        return intent.substring(0, start) + "#" + parts.joinToString(";")
    }

    private val IGNORED_INTENT_PARTS = listOf("launchFlags=", "sourceBounds=", "S.harbor.", "B.harbor.", "i.profile=", "l.profile=")

    /** The app package an item belongs to (for a widget, its provider's package), if it names one. */
    fun packageOf(item: LayoutItem): String? {
        if (item.itemType == TYPE_APPWIDGET || item.itemType == TYPE_CUSTOM_APPWIDGET) {
            return item.provider?.substringBefore('/')?.takeIf { it.isNotEmpty() }
        }
        val intent = item.intent ?: return null
        val parts = intent.substringAfter("#Intent;", "").split(';')
        parts.firstOrNull { it.startsWith("component=") }?.let { return it.removePrefix("component=").substringBefore('/').takeIf { p -> p.isNotEmpty() } }
        parts.firstOrNull { it.startsWith("package=") }?.let { return it.removePrefix("package=").takeIf { p -> p.isNotEmpty() } }
        return null
    }

    // ------------------------------------------------------------------ the merge

    fun merge(
        base: List<LayoutItem>?,
        local: List<LayoutItem>,
        remote: List<LayoutItem>,
        grid: LayoutGrid,
        sameGrid: Boolean,
    ): Result {
        val b = base?.let { Keyed(it) }
        val l = Keyed(local)
        val r = Keyed(remote)

        fun localChanged(key: String, item: LayoutItem): Boolean {
            val was = b?.byKey?.get(key) ?: return true
            return b.slot(was) != l.slot(item)
        }

        fun remoteChanged(key: String, item: LayoutItem): Boolean {
            val was = b?.byKey?.get(key) ?: return false
            val before = b.slot(was)
            val now = r.slot(item)
            return if (sameGrid) before != now else before.container != now.container
        }

        // 1. Local items the other side removed on purpose (and this side left alone).
        val deleted = HashSet<Long>()
        for (item in local) {
            val key = l.keyOf[item.id] ?: continue
            if (r.byKey.containsKey(key)) continue
            if (b != null && b.byKey.containsKey(key) && !localChanged(key, item)) deleted += item.id
        }

        // 2. Remote items this side never had. Ones this side removed on purpose stay removed.
        val toAdd = remote.filter { item ->
            val key = r.keyOf[item.id] ?: return@filter false
            !l.byKey.containsKey(key) && !(b != null && b.byKey.containsKey(key))
        }

        // 3. Remote moves of items this side did not move.
        val moves = HashMap<Long, LayoutItem>() // local id -> remote item to follow
        if (b != null) {
            for (item in local) {
                if (item.id in deleted) continue
                val key = l.keyOf[item.id] ?: continue
                val there = r.byKey[key] ?: continue
                if (!localChanged(key, item) && remoteChanged(key, there)) moves[item.id] = there
            }
        }

        // A folder stays while anything ends up inside it.
        fun incoming(folderKey: String): Boolean =
            local.any { it.id !in deleted && it.container != DESKTOP && it.container != HOTSEAT && l.containerKey(it.container) == folderKey && moves[it.id]?.let { m -> r.containerKey(m.container) == folderKey } != false } ||
                toAdd.any { r.containerKey(it.container) == folderKey } ||
                moves.values.any { r.containerKey(it.container) == folderKey }
        var changed = true
        while (changed) {
            changed = false
            for (id in deleted.toList()) {
                val item = l.byId[id] ?: continue
                if (item.isContainer && incoming(l.keyOf[id] ?: continue)) {
                    deleted -= id
                    changed = true
                }
            }
        }

        // Folders of the merged layout by identity.
        val localFolders = local.filter { it.isContainer && it.id !in deleted }.associateBy { l.keyOf[it.id] }
        val remoteFolders = toAdd.filter { it.isContainer }.associateBy { r.keyOf[it.id] }

        // A folder whose first item changed on one side has another identity there: match it by contents.
        fun childKeys(k: Keyed, folderId: Long): Set<String> = k.items.filter { it.container == folderId }.mapNotNull { k.keyOf[it.id] }.toSet()
        val localFolderChildren = localFolders.values.associate { it.id to childKeys(l, it.id) }

        fun resolve(folderKey: String): Container? {
            localFolders[folderKey]?.let { return Container.LocalFolder(it.id) }
            remoteFolders[folderKey]?.let { return Container.RemoteFolder(it.id) }
            val remoteFolder = r.byKey[folderKey] ?: return null
            val wanted = childKeys(r, remoteFolder.id)
            val best = localFolderChildren.entries
                .filter { (id, _) -> l.byId[id]?.itemType == remoteFolder.itemType }
                .map { (id, children) -> id to children.count { it in wanted } }
                .filter { it.second > 0 }
                .maxWithOrNull(compareBy({ it.second }, { -it.first }))
            return best?.let { Container.LocalFolder(it.first) }
        }

        // ------------------------------------------------------------------ placing

        val occupancy = Occupancy(grid)
        val folderRanks = HashMap<Container, Int>()
        val out = ArrayList<MergedItem>()
        val moved = HashSet<Long>()

        fun localPlacement(item: LayoutItem): Placement {
            val container = when (item.container) {
                DESKTOP -> Container.Desktop
                HOTSEAT -> Container.Hotseat
                else -> Container.LocalFolder(item.container)
            }
            return Placement(container, item.screen, item.cellX, item.cellY, item.spanX, item.spanY, item.rank)
        }

        // Items that stay where they are reserve their cells first.
        val staying = local.filter { it.id !in deleted && it.id !in moves }
        for (item in staying) {
            val p = localPlacement(item)
            occupancy.mark(p)
            if (p.container is Container.LocalFolder) folderRanks.merge(p.container, item.rank, ::maxOf)
        }

        /** Where [item] from the remote layout goes in the merged layout, or null to keep [fallback]. */
        fun place(item: LayoutItem, fallback: Placement?): Placement? {
            val spanX = item.spanX.coerceIn(1, grid.columns)
            val spanY = item.spanY.coerceIn(1, grid.rows)
            when (item.container) {
                HOTSEAT -> {
                    if (item.itemType == TYPE_APPWIDGET || item.itemType == TYPE_CUSTOM_APPWIDGET) return desktop(occupancy, item.screen, -1, -1, spanX, spanY)
                    occupancy.hotseat(item.screen)?.let { return it }
                    if (fallback != null) return null
                    return occupancy.freeHotseat() ?: desktop(occupancy, 0, -1, -1, 1, 1)
                }

                DESKTOP -> {
                    if (fallback != null && !sameGrid && fallback.container == Container.Desktop) return null
                    return desktop(occupancy, item.screen, item.cellX, item.cellY, spanX, spanY)
                }

                else -> {
                    val folder = resolve(r.containerKey(item.container))
                        ?: return if (fallback != null) null else desktop(occupancy, 0, -1, -1, 1, 1)
                    if (folder == fallback?.container) return null
                    val rank = (folderRanks[folder] ?: -1) + 1
                    folderRanks[folder] = rank
                    return Placement(folder, 0, rank % maxOf(grid.columns, 1), rank / maxOf(grid.columns, 1), 1, 1, rank)
                }
            }
        }

        // Folders being added come first, so their contents can refer to them.
        val (addedFolders, addedItems) = toAdd.partition { it.isContainer }
        val ordered = addedFolders.sortedWith(READING_ORDER) + addedItems.sortedWith(READING_ORDER)
        val addedPlacements = LinkedHashMap<Long, Placement>()
        for (item in ordered) {
            place(item, fallback = null)?.let { p ->
                occupancy.mark(p)
                addedPlacements[item.id] = p
            }
        }

        val movedPlacements = HashMap<Long, Placement>()
        for ((id, there) in moves.entries.sortedBy { it.key }) {
            val here = localPlacement(l.byId.getValue(id))
            val target = place(there, fallback = here)
            if (target != null && target != here) {
                movedPlacements[id] = target
                moved += id
                occupancy.mark(target)
            } else {
                occupancy.mark(here)
                if (here.container is Container.LocalFolder) folderRanks.merge(here.container, here.rank, ::maxOf)
            }
        }

        for (item in local) {
            if (item.id in deleted) continue
            out += MergedItem(Source.Local(item.id), movedPlacements[item.id] ?: localPlacement(item), item.isContainer)
        }
        for ((id, p) in addedPlacements) out += MergedItem(Source.Remote(id), p, r.byId.getValue(id).isContainer)

        // Containers before their contents.
        val sorted = out.sortedBy { if (it.isContainer) 0 else 1 }
        return Result(sorted, deleted, moved, addedPlacements.keys.toSet())
    }

    private val READING_ORDER = compareBy<LayoutItem>({ it.container != DESKTOP && it.container != HOTSEAT }, { it.container }, { it.screen }, { it.cellY }, { it.cellX }, { it.rank }, { it.id })

    /** Finds a home screen spot: the wanted cell if it fits and is free, else the first free one, else a new page. */
    private fun desktop(occupancy: Occupancy, screen: Int, cellX: Int, cellY: Int, spanX: Int, spanY: Int): Placement {
        val wanted = Placement(Container.Desktop, maxOf(screen, 0), cellX, cellY, spanX, spanY, 0)
        if (cellX >= 0 && cellY >= 0 && occupancy.fits(wanted)) return wanted
        val screens = (listOf(maxOf(screen, 0)) + occupancy.screens().sorted()).distinct()
        for (s in screens) occupancy.firstFree(s, spanX, spanY)?.let { return it }
        return occupancy.firstFree(occupancy.newScreen(), spanX, spanY)
            ?: Placement(Container.Desktop, occupancy.newScreen(), 0, 0, spanX, spanY, 0)
    }

    /** Cells taken on each home screen page, and dock positions. */
    private class Occupancy(private val grid: LayoutGrid) {
        private val pages = HashMap<Int, Array<BooleanArray>>()
        private val dock = HashSet<Int>()

        fun screens(): Set<Int> = pages.keys

        fun newScreen(): Int = (pages.keys.maxOrNull() ?: -1) + 1

        private fun page(screen: Int) = pages.getOrPut(screen) {
            Array(grid.columns) { BooleanArray(grid.rows) }.also { cells ->
                if (screen == 0) {
                    for (x in 0 until grid.columns) for (y in 0 until minOf(grid.reservedTopRowsOnFirstPage, grid.rows)) cells[x][y] = true
                }
            }
        }

        fun mark(p: Placement) {
            when (p.container) {
                Container.Hotseat -> dock += p.screen
                Container.Desktop -> {
                    val cells = page(p.screen)
                    for (x in p.cellX until p.cellX + p.spanX) {
                        for (y in p.cellY until p.cellY + p.spanY) {
                            if (x in 0 until grid.columns && y in 0 until grid.rows) cells[x][y] = true
                        }
                    }
                }

                else -> Unit
            }
        }

        fun fits(p: Placement): Boolean {
            if (p.cellX < 0 || p.cellY < 0 || p.cellX + p.spanX > grid.columns || p.cellY + p.spanY > grid.rows) return false
            val cells = page(p.screen)
            for (x in p.cellX until p.cellX + p.spanX) for (y in p.cellY until p.cellY + p.spanY) if (cells[x][y]) return false
            return true
        }

        fun firstFree(screen: Int, spanX: Int, spanY: Int): Placement? {
            for (y in 0..grid.rows - spanY) {
                for (x in 0..grid.columns - spanX) {
                    val p = Placement(Container.Desktop, screen, x, y, spanX, spanY, 0)
                    if (fits(p)) return p
                }
            }
            return null
        }

        fun hotseat(position: Int): Placement? =
            if (position in 0 until grid.hotseat && position !in dock) Placement(Container.Hotseat, position, position, 0, 1, 1, 0) else null

        fun freeHotseat(): Placement? = (0 until grid.hotseat).firstOrNull { it !in dock }?.let { hotseat(it) }
    }
}
