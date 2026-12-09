package com.ilieinc.harborlauncher.sync.core

/**
 * Keeps work profile items (for example a work copy of Teams) when a layout moves between the devices
 * of a sync group.
 *
 * A layout row stores its profile as a user serial number that only means something on the device
 * that wrote it. Launcher3's restore keeps the main profile and only those other profiles that
 * Android's own backup can map, which a synced layout never has, so work profile items used to be
 * deleted on every other device. Instead, before the restore runs, those rows are moved to the main
 * profile and remembered as "work" markers. After the restore, a device that has a work profile
 * puts them back in it; a device without one shows the personal copy of the app, or a placeholder
 * if it is not installed. The markers travel with the layout, so the item goes back to the work
 * profile when the layout returns to a phone that has one.
 */
object WorkProfileItems {

    /** A layout row. [pkg] is the app's package (for a widget, its provider's package), if known. */
    data class Row(val id: Long, val pkg: String?, val profileId: Long)

    /** A row that belongs in the work profile, wherever a work profile exists. */
    data class Marker(val itemId: Long, val pkg: String)

    /**
     * The work markers for a layout about to be restored: every row outside the layout's main
     * profile ([defaultProfileId]), plus the markers the layout already carried ([saved]) that still
     * point at a row with the same package. Rows without a package are left out.
     */
    fun collect(rows: List<Row>, defaultProfileId: Long, saved: List<Marker>): List<Marker> {
        val fresh = rows.filter { it.profileId != defaultProfileId && it.pkg != null }.map { Marker(it.id, it.pkg!!) }
        val freshIds = fresh.mapTo(HashSet()) { it.itemId }
        val byId = rows.associateBy { it.id }
        val kept = saved.filter { it.itemId !in freshIds && byId[it.itemId]?.pkg == it.pkg }
        return (fresh + kept).distinctBy { it.itemId }
    }

    /** The rows to move from [defaultProfileId] to the main profile before the restore. */
    fun rowsToMove(rows: List<Row>, defaultProfileId: Long): List<Long> =
        rows.filter { it.profileId != defaultProfileId }.map { it.id }

    /**
     * After the restore: the markers that still match a row (same id and package). Rows the restore
     * deleted, or replaced with another app, are dropped.
     */
    fun stillPresent(markers: List<Marker>, rows: List<Row>): List<Marker> {
        val byId = rows.associateBy { it.id }
        return markers.filter { byId[it.itemId]?.pkg == it.pkg }
    }
}
