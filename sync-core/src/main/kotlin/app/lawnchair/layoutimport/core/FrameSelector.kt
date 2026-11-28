package app.lawnchair.layoutimport.core

import kotlin.math.abs

/**
 * Picks the useful frames out of a screen recording of someone swiping through their home screen
 * pages (and opening folders): one frame per moment the screen held still, skipping holds that
 * look like a page already picked. Mid-swipe frames are blurred and half of two pages, so they are
 * never picked.
 *
 * Frames are small grayscale thumbnails of equal size (values 0..255), sampled at a steady rate.
 */
object FrameSelector {
    data class Frame(val timeMs: Long, val luma: IntArray) {
        override fun equals(other: Any?) = other is Frame && other.timeMs == timeMs && other.luma.contentEquals(luma)
        override fun hashCode() = 31 * timeMs.hashCode() + luma.contentHashCode()
    }

    data class Options(
        /** Mean per-pixel change below which two neighbouring frames count as "still". */
        val stillThreshold: Float = 3f,
        /** Mean per-pixel change above which a still frame counts as a different screen. */
        val distinctThreshold: Float = 10f,
        /** Neighbouring still frames needed for a hold (filters out a swipe's turning point). */
        val minStillFrames: Int = 2,
        val maxFrames: Int = 12,
    )

    /** Mean absolute difference per pixel. */
    fun difference(a: IntArray, b: IntArray): Float {
        require(a.size == b.size) { "frames differ in size: ${a.size} vs ${b.size}" }
        if (a.isEmpty()) return 0f
        var sum = 0L
        for (i in a.indices) sum += abs(a[i] - b[i])
        return sum.toFloat() / a.size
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
            val seen = picked.any { difference(it.luma, frame.luma) < options.distinctThreshold }
            if (!seen) picked += frame
            if (picked.size >= options.maxFrames) break
        }
        return picked
    }
}
