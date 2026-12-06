package com.ilieinc.harborlauncher.sync.core

import com.ilieinc.harborlauncher.sync.core.LayoutMerge.Container
import com.ilieinc.harborlauncher.sync.core.LayoutMerge.Source
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LayoutMergeTest {
    private val grid = LayoutGrid(columns = 4, rows = 5, hotseat = 4)

    private fun app(id: Long, pkg: String, screen: Int = 0, x: Int = 0, y: Int = 0, container: Long = LayoutMerge.DESKTOP, rank: Int = 0) =
        LayoutItem(
            id, LayoutMerge.TYPE_APPLICATION, container, screen, x, y, 1, 1, rank, pkg,
            "#Intent;action=android.intent.action.MAIN;category=android.intent.category.LAUNCHER;launchFlags=0x10200000;component=$pkg/.Main;end",
            null,
        )

    private fun dock(id: Long, pkg: String, position: Int) = app(id, pkg, screen = position, x = position, container = LayoutMerge.HOTSEAT)

    private fun folder(id: Long, title: String, screen: Int = 0, x: Int = 0, y: Int = 0) =
        LayoutItem(id, LayoutMerge.TYPE_FOLDER, LayoutMerge.DESKTOP, screen, x, y, 1, 1, 0, title, null, null)

    private fun widget(id: Long, provider: String, x: Int = 0, y: Int = 0, w: Int = 4, h: Int = 2) =
        LayoutItem(id, LayoutMerge.TYPE_APPWIDGET, LayoutMerge.DESKTOP, 0, x, y, w, h, 0, null, null, provider)

    private fun LayoutMerge.Result.packages(local: List<LayoutItem>, remote: List<LayoutItem>): Set<String?> = items.map { merged ->
        when (val s = merged.source) {
            is Source.Local -> local.first { it.id == s.id }.title ?: local.first { it.id == s.id }.provider
            is Source.Remote -> remote.first { it.id == s.id }.title ?: remote.first { it.id == s.id }.provider
        }
    }.toSet()

    @Test
    fun `an icon added on the other device survives an edit made here before pulling it`() {
        // The phone added Maps; the fold, not yet updated, moved Chrome. Before, the fold's upload erased Maps.
        val base = listOf(app(1, "chrome", x = 0), app(2, "gmail", x = 1))
        val local = listOf(app(1, "chrome", x = 3), app(2, "gmail", x = 1))
        val remote = listOf(app(11, "chrome", x = 0), app(12, "gmail", x = 1), app(13, "maps", x = 2))
        val result = LayoutMerge.merge(base, local, remote, grid, sameGrid = true)
        assertEquals(setOf("chrome", "gmail", "maps"), result.packages(local, remote))
        assertEquals(setOf(13L), result.added)
        assertTrue(result.deleted.isEmpty())
        // Chrome keeps the move made here.
        val chrome = result.items.first { it.source == Source.Local(1) }.placement
        assertEquals(3, chrome.cellX)
    }

    @Test
    fun `an icon removed on the other device goes, unless it was moved here`() {
        val base = listOf(app(1, "chrome", x = 0), app(2, "gmail", x = 1))
        val remote = listOf(app(11, "chrome", x = 0))
        assertEquals(setOf(2L), LayoutMerge.merge(base, base, remote, grid, sameGrid = true).deleted)
        val movedHere = listOf(app(1, "chrome", x = 0), app(2, "gmail", x = 3))
        assertTrue(LayoutMerge.merge(base, movedHere, remote, grid, sameGrid = true).deleted.isEmpty())
    }

    @Test
    fun `an icon removed here is not brought back by the other device`() {
        val base = listOf(app(1, "chrome"), app(2, "gmail", x = 1))
        val local = listOf(app(1, "chrome"))
        val remote = listOf(app(11, "chrome"), app(12, "gmail", x = 1), app(13, "maps", x = 2))
        val result = LayoutMerge.merge(base, local, remote, grid, sameGrid = true)
        assertEquals(setOf("chrome", "maps"), result.packages(local, remote))
    }

    @Test
    fun `items this device could never show are kept for the group`() {
        // A pinned shortcut from the phone does not load on the fold, so it is not in the fold's base.
        val shortcut = LayoutItem(20, LayoutMerge.TYPE_DEEP_SHORTCUT, LayoutMerge.DESKTOP, 0, 2, 2, 1, 1, 0, "Call Mom", "#Intent;component=com.dialer/.X;S.shortcut_id=mom;end", null)
        val base = listOf(app(1, "chrome"))
        val local = listOf(app(1, "chrome"), app(2, "gmail", x = 1))
        val remote = listOf(app(11, "chrome"), shortcut)
        val result = LayoutMerge.merge(base, local, remote, grid, sameGrid = true)
        assertEquals(setOf("chrome", "gmail", "Call Mom"), result.packages(local, remote))
    }

    @Test
    fun `without a base nothing is removed`() {
        val local = listOf(app(1, "chrome"))
        val remote = listOf(app(11, "gmail"))
        val result = LayoutMerge.merge(null, local, remote, grid, sameGrid = true)
        assertEquals(setOf("chrome", "gmail"), result.packages(local, remote))
        // Same cell taken: the added one moves to the next free cell.
        val gmail = result.items.first { it.source == Source.Remote(11) }.placement
        assertEquals(1, gmail.cellX)
    }

    @Test
    fun `a move made on the other device is taken over when this side left the icon alone`() {
        val base = listOf(app(1, "chrome", x = 0), app(2, "gmail", x = 1))
        val remote = listOf(app(11, "chrome", screen = 1, x = 2, y = 3), app(12, "gmail", x = 1))
        val result = LayoutMerge.merge(base, base, remote, grid, sameGrid = true)
        val chrome = result.items.first { it.source == Source.Local(1) }.placement
        assertEquals(Triple(1, 2, 3), Triple(chrome.screen, chrome.cellX, chrome.cellY))
        assertEquals(setOf(1L), result.moved)
    }

    @Test
    fun `positions from a different grid are not copied, but folder changes are`() {
        val base = listOf(app(1, "chrome", x = 0), app(2, "gmail", x = 1), folder(3, "Work", x = 2), app(4, "docs", container = 3))
        val remote = listOf(app(11, "chrome", x = 5), folder(13, "Work", x = 4), app(14, "docs", container = 13), app(12, "gmail", container = 13, rank = 1))
        val result = LayoutMerge.merge(base, base, remote, grid, sameGrid = false)
        assertEquals(0, result.items.first { it.source == Source.Local(1) }.placement.cellX)
        assertEquals(Container.LocalFolder(3), result.items.first { it.source == Source.Local(2) }.placement.container)
    }

    @Test
    fun `an added folder comes with its contents`() {
        val base = listOf(app(1, "chrome"))
        val remote = listOf(app(11, "chrome"), folder(20, "Games", x = 1), app(21, "chess", container = 20), app(22, "go", container = 20, rank = 1))
        val result = LayoutMerge.merge(base, base, remote, grid, sameGrid = true)
        assertEquals(setOf(20L, 21L, 22L), result.added)
        assertTrue(result.items.first().isContainer)
        result.items.filter { it.source == Source.Remote(21) || it.source == Source.Remote(22) }
            .forEach { assertEquals(Container.RemoteFolder(20), it.placement.container) }
    }

    @Test
    fun `a folder removed elsewhere stays while something new is in it here`() {
        val base = listOf(folder(3, "Work"), app(4, "docs", container = 3))
        val local = listOf(folder(3, "Work"), app(4, "docs", container = 3), app(5, "slack", container = 3, rank = 1))
        val remote = listOf(app(14, "docs", x = 1))
        val result = LayoutMerge.merge(base, local, remote, grid, sameGrid = true)
        assertTrue(3L !in result.deleted)
    }

    @Test
    fun `dock icons that do not fit this dock go to the home screen`() {
        val local = listOf(dock(1, "phone", 0), dock(2, "messages", 1), dock(3, "chrome", 2), dock(4, "camera", 3))
        val remote = local.map { it.copy(id = it.id + 10) } + dock(15, "photos", 4)
        val result = LayoutMerge.merge(local, local, remote, grid, sameGrid = false)
        val photos = result.items.first { it.source == Source.Remote(15) }.placement
        assertEquals(Container.Desktop, photos.container)
    }

    @Test
    fun `added widgets keep their size and avoid the search bar row`() {
        val g = grid.copy(reservedTopRowsOnFirstPage = 1)
        val remote = listOf(widget(30, "com.weather/.Big", x = 0, y = 0))
        val result = LayoutMerge.merge(emptyList(), emptyList(), remote, g, sameGrid = true)
        val p = assertNotNull(result.items.singleOrNull()).placement
        assertEquals(listOf(0, 0, 1, 4, 2), listOf(p.screen, p.cellX, p.cellY, p.spanX, p.spanY))
    }

    @Test
    fun `a full page sends added icons to a new page`() {
        val full = (0 until 20).map { app(it.toLong(), "app$it", x = it % 4, y = it / 4) }
        val remote = full.map { it.copy(id = it.id + 100) } + app(200, "new", x = 0, y = 0)
        val result = LayoutMerge.merge(full, full, remote, grid, sameGrid = true)
        assertEquals(1, result.items.first { it.source == Source.Remote(200) }.placement.screen)
    }

    @Test
    fun `duplicates and launch flags do not confuse identity`() {
        val a = app(1, "chrome").copy(intent = "#Intent;component=chrome/.Main;launchFlags=0x1;end")
        val b = app(2, "chrome", x = 1).copy(intent = "#Intent;launchFlags=0x2;component=chrome/.Main;end")
        val keys = LayoutMerge.keys(listOf(a, b))
        assertEquals(2, keys.values.toSet().size)
        assertEquals(LayoutMerge.intentKey(a.intent), LayoutMerge.intentKey(b.intent))
        assertEquals("chrome", LayoutMerge.packageOf(a))
    }

    @Test
    fun `untitled folders are matched by their contents, not their place`() {
        // On the Fold the two untitled folders sit in the other order than on the phone.
        val base = listOf(folder(1, "", x = 0), app(2, "chess", container = 1), folder(3, "", x = 1), app(4, "docs", container = 3))
        val remote = listOf(folder(11, "", x = 3), app(12, "chess", container = 11), folder(13, "", x = 0), app(14, "docs", container = 13))
        val result = LayoutMerge.merge(base, base, remote, grid, sameGrid = false)
        assertTrue(result.deleted.isEmpty())
        assertTrue(result.moved.isEmpty())
        assertTrue(result.added.isEmpty())
    }

    @Test
    fun `an icon added to a folder elsewhere lands in the same folder here`() {
        val base = listOf(folder(1, "Work"), app(2, "docs", container = 1))
        // "calendar" sorts before "docs", so the folder's identity changes on the other device.
        val remote = listOf(folder(11, "Work"), app(12, "docs", container = 11), app(13, "calendar", container = 11, rank = 1))
        val local = base + app(5, "maps", x = 2)
        val result = LayoutMerge.merge(base, local, remote, grid, sameGrid = true)
        val calendar = result.items.first { it.source == Source.Remote(13) }.placement
        val docs = result.items.first { it.source == Source.Local(2) || it.source == Source.Remote(12) }.placement
        assertEquals(docs.container, calendar.container)
        assertEquals(setOf("Work", "docs", "calendar", "maps"), result.packages(local, remote))
    }

    @Test
    fun `snapshots round trip`() {
        val items = listOf(app(1, "chrome").copy(title = "Tab\there\nnewline \\ slash"), widget(2, "w/.P").copy(title = null))
        val snapshot = LayoutSnapshot("group", 7, "abc", items)
        assertEquals(snapshot, LayoutSnapshot.decode(snapshot.encode()))
        assertEquals(null, snapshot.takeIfFor("group", 8))
        assertEquals(snapshot, snapshot.takeIfFor("group", 7))
    }
}
