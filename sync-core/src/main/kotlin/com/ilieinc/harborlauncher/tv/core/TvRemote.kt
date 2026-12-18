package com.ilieinc.harborlauncher.tv.core

/** A select gesture belongs to the tile where it started, even if a dialog takes focus. */
class TvSelect {
    private var pressed: Long? = null

    fun start(downTime: Long, repeat: Int): Boolean {
        if (repeat != 0 || pressed == downTime) return false
        pressed = downTime
        return true
    }

    /** Exactly one of the long-press timer and key release can claim this gesture. */
    fun claim(downTime: Long): Boolean {
        if (pressed != downTime) return false
        pressed = null
        return true
    }

    fun cancel() {
        pressed = null
    }
}

object TvGrid {
    /** Allow room for the title and focus border, but never scroll a whole screen for one row. */
    fun reveal(offset: Float, size: Float, viewport: Float): Float {
        val room = (viewport - size).coerceAtLeast(0f)
        val margin = minOf(viewport * 0.11f, room / 2)
        return offset - offset.coerceIn(margin, room - margin)
    }

    /** One row at a time, clamping the column on a short last row. */
    fun adjacent(index: Int, count: Int, columns: Int, down: Boolean): Int? {
        if (index !in 0 until count || columns < 1) return null
        val nextRow = index / columns + if (down) 1 else -1
        if (nextRow < 0 || nextRow * columns >= count) return null
        return minOf(nextRow * columns + index % columns, count - 1)
    }
}
