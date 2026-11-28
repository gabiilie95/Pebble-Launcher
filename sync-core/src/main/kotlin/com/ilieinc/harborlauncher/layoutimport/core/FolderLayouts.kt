package com.ilieinc.harborlauncher.layoutimport.core

/**
 * Where a folder icon draws its preview icons, as offsets from the folder icon's centre in
 * fractions of the icon size. Measured on Pixel-style folder icons: two apps sit side by side,
 * three as one on top and two below, four in a 2×2 grid. A large (2×2 cell) folder uses the same
 * 2×2 arrangement scaled to its larger icon.
 */
object FolderLayouts {
    data class Slot(val dx: Float, val dy: Float)

    /** Size of one preview icon, as a fraction of the folder icon. */
    const val PREVIEW_SIZE = 0.42f

    val TWO = listOf(Slot(-0.29f, 0f), Slot(0.29f, 0f))
    val THREE = listOf(Slot(0f, -0.29f), Slot(-0.29f, 0.18f), Slot(0.29f, 0.18f))
    val FOUR = listOf(Slot(-0.23f, -0.23f), Slot(0.23f, -0.23f), Slot(-0.23f, 0.23f), Slot(0.23f, 0.23f))

    val ALL = listOf(TWO, THREE, FOUR)

    /** Slots for preview icons, in [box] pixels: centre x, centre y and side. */
    fun slots(box: Box, layout: List<Slot>, previewSize: Float = PREVIEW_SIZE): List<Box> =
        layout.map { Box.centered(box.centerX + it.dx * box.width, box.centerY + it.dy * box.height, box.width * previewSize) }

    /**
     * Picks the layout whose slots matched best. [matches] holds, per layout, the score of the best
     * app in each slot (null where nothing matched). A layout needs at least two matched slots,
     * and more matched slots win over a higher average.
     */
    fun <T> best(matches: List<List<Pair<T, Float>?>>, minScore: Float): List<T>? =
        matches
            .map { slots -> slots.filterNotNull().filter { it.second >= minScore } }
            .filter { it.map { m -> m.first }.distinct().size >= 2 }
            .maxWithOrNull(compareBy<List<Pair<T, Float>>>({ it.size }, { it.map { m -> m.second }.average() }))
            ?.map { it.first }?.distinct()
}
