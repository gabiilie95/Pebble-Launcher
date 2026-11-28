package com.ilieinc.harborlauncher.layoutimport.core

import kotlin.math.abs

/**
 * Picks the useful frames out of a screen recording of someone swiping through their home screen
 * pages (and opening folders): one frame per moment the screen held still, skipping holds that
 * look like a page already picked. Mid-swipe frames are blurred and half of two pages, so they are
 * never picked.
 *
 * Frames are small grayscale thumbnails of equal size (values 0..255), sampled at a steady rate.
 * Pages are told apart region by region, not over the whole frame: an opened folder, or the next
 * page of one, changes only part of the screen.
 */
object FrameSelector {
    /** [width] is the thumbnail's width in pixels; 0 compares the frame as a whole. */
    data class Frame(val timeMs: Long, val luma: IntArray, val width: Int = 0) {
        override fun equals(other: Any?) = other is Frame && other.timeMs == timeMs && other.width == width && other.luma.contentEquals(luma)
        override fun hashCode() = 31 * timeMs.hashCode() + luma.contentHashCode()
    }

    data class Options(
        /** Mean per-pixel change below which two neighbouring frames count as "still". */
        val stillThreshold: Float = 4f,
        /**
         * Mean per-pixel change, in the region that changed most, above which a still frame counts
         * as a different screen. The same page seen twice stays near 10 (a clock ticking); a
         * folder opening or paging changes a region by 40 or more.
         */
        val distinctThreshold: Float = 25f,
        /** Neighbouring still frames needed for a hold (filters out a swipe's turning point). */
        val minStillFrames: Int = 2,
        val maxFrames: Int = 30,
        /** Size of the regions compared, in thumbnail pixels. */
        val blockWidth: Int = 6,
        val blockHeight: Int = 8,
    )

    /** Mean absolute difference per pixel. */
    fun difference(a: IntArray, b: IntArray): Float {
        require(a.size == b.size) { "frames differ in size: ${a.size} vs ${b.size}" }
        if (a.isEmpty()) return 0f
        var sum = 0L
        for (i in a.indices) sum += abs(a[i] - b[i])
        return sum.toFloat() / a.size
    }

    /** Mean absolute difference per pixel in the block of the frames that differs most. */
    fun blockDifference(a: Frame, b: Frame, options: Options = Options()): Float {
        val w = a.width
        if (w <= 0 || a.luma.size % w != 0) return difference(a.luma, b.luma)
        require(a.luma.size == b.luma.size) { "frames differ in size: ${a.luma.size} vs ${b.luma.size}" }
        val h = a.luma.size / w
        var worst = 0f
        for (top in 0 until h step options.blockHeight) {
            for (left in 0 until w step options.blockWidth) {
                var sum = 0L
                var n = 0
                for (y in top until minOf(top + options.blockHeight, h)) {
                    for (x in left until minOf(left + options.blockWidth, w)) {
                        sum += abs(a.luma[y * w + x] - b.luma[y * w + x])
                        n++
                    }
                }
                worst = maxOf(worst, sum.toFloat() / n)
            }
        }
        return worst
    }

    /** Returns the picked frames in time order. */
    fun select(frames: List<Frame>, options: Options = Options()): List<Frame> {
        if (frames.isEmpty()) return emptyList()
        if (frames.size == 1) return frames

        // A hold is a run of frames where each one barely differs from the one before it. Frames
        // during a swipe change a lot from one sample to the next, so each is a run of one.
        val holds = mutableListOf<IntRange>()
        var start = 0
        for (i in 1..frames.size) {
            val breaks = i == frames.size || difference(frames[i - 1].luma, frames[i].luma) >= options.stillThreshold
            if (breaks) {
                if (i - start >= options.minStillFrames) holds += start until i
                start = i
            }
        }

        val picked = mutableListOf<Frame>()
        for (hold in holds) {
            val frame = frames[(hold.first + hold.last) / 2]
            // Swiping back to a page already seen gives no new information.
            val seen = picked.any { blockDifference(it, frame, options) < options.distinctThreshold }
            if (!seen) picked += frame
            if (picked.size >= options.maxFrames) break
        }
        return picked
    }
}
