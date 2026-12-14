package com.ilieinc.harborlauncher.sync.core

/**
 * When Harbor is crashing over and over, and what its safe mode puts right.
 *
 * Harbor is a launcher: Android starts it again right after a crash, so a crash that happens on every
 * start (for example one caused by a layout or setting that just came from the cloud) locks the person
 * out of their home screen. Each crash soon after the process started is recorded. Enough of them close
 * together are a crash loop, and the next start runs in safe mode: sync is paused and, when a layout from
 * the cloud was applied just before the crashes began, the layout from before it is put back.
 */
object CrashLoopRules {

    /** A crash this soon after the process started counts toward a loop. Later crashes are ordinary ones. */
    const val EARLY_CRASH_MS = 60_000L

    /** Early crashes this close together count as one loop. */
    const val LOOP_WINDOW_MS = 10 * 60_000L

    /** How many early crashes within [LOOP_WINDOW_MS] make a loop. */
    const val LOOP_CRASHES = 3

    /**
     * Applying a layout from the cloud restarts Harbor. This many applies within [LOOP_WINDOW_MS] means sync is
     * stuck restarting Harbor over and over, which looks like a crash loop without being a crash.
     */
    const val APPLY_LOOP_COUNT = 5

    /** A cloud layout applied at most this long before the loop's first crash is taken as its cause. */
    const val SUSPECT_LAYOUT_MS = 30 * 60_000L

    /**
     * The crash history after a crash at [crashAtMs] in a process that had been running for [uptimeMs].
     * Only early crashes are kept, and only those within [LOOP_WINDOW_MS] of this one.
     */
    fun recordCrash(history: List<Long>, crashAtMs: Long, uptimeMs: Long): List<Long> {
        val recent = history.filter { crashAtMs - it in 0..LOOP_WINDOW_MS }
        return if (uptimeMs in 0..EARLY_CRASH_MS) recent + crashAtMs else recent
    }

    /**
     * True when [history] holds a crash loop. The loop does not have to be recent: someone who switched to
     * another home app to get out of it and comes back later still gets safe mode on that start.
     */
    fun isLoop(history: List<Long>, count: Int = LOOP_CRASHES): Boolean {
        val last = history.maxOrNull() ?: return false
        return history.count { last - it in 0..LOOP_WINDOW_MS } >= count
    }

    /**
     * Whether safe mode should put back the layout saved before the last cloud layout was applied, at
     * [layoutAppliedAtMs] (0 when never). True when that happened shortly before the loop began.
     */
    fun shouldRestorePreviousLayout(history: List<Long>, layoutAppliedAtMs: Long, hasPreviousLayout: Boolean): Boolean {
        if (!hasPreviousLayout || layoutAppliedAtMs <= 0) return false
        val last = history.maxOrNull() ?: return false
        val firstOfLoop = history.filter { last - it in 0..LOOP_WINDOW_MS }.minOrNull() ?: return false
        return firstOfLoop - layoutAppliedAtMs in 0..SUSPECT_LAYOUT_MS
    }

    fun encode(history: List<Long>): String = history.joinToString(",")

    fun decode(text: String?): List<Long> = text.orEmpty().split(',').mapNotNull { it.trim().toLongOrNull() }
}
