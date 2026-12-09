package com.ilieinc.harborlauncher

import android.app.Activity
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import com.android.systemui.plugins.shared.LauncherOverlayManager.LauncherOverlayTouchProxy

/**
 * The swipe-right fallback for when the Google app's feed overlay is not attached, as on a Play install without
 * Harbor Feed (the Google app only attaches its overlay to system, Google-signed or debuggable launchers).
 *
 * Swiping right from the first home screen page past [OPEN_THRESHOLD] opens the Google app, whose home screen is
 * Discover. Harbor does not move the workspace while the finger is down; the Google app slides in on release.
 */
class GoogleAppFeed(private val activity: Activity) : LauncherOverlayTouchProxy {

    private var progress = 0f

    override fun onFlingVelocity(velocity: Float) = Unit

    override fun onOverlayMotionEvent(ev: MotionEvent, scrollProgress: Float) {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> progress = 0f
            MotionEvent.ACTION_MOVE -> progress = maxOf(progress, scrollProgress)
            MotionEvent.ACTION_UP -> {
                if (maxOf(progress, scrollProgress) >= OPEN_THRESHOLD) open()
                progress = 0f
            }
            MotionEvent.ACTION_CANCEL -> progress = 0f
        }
    }

    private fun open() {
        val intent = launchIntent(activity) ?: return
        activity.window?.decorView?.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        try {
            val options = ActivityOptions.makeCustomAnimation(
                activity,
                android.R.anim.slide_in_left,
                android.R.anim.slide_out_right,
            )
            activity.startActivity(intent, options.toBundle())
        } catch (e: Exception) {
            Log.w(TAG, "Could not open the Google app", e)
        }
    }

    companion object {
        private const val TAG = "GoogleAppFeed"
        const val GOOGLE_APP = "com.google.android.googlequicksearchbox"

        /** Share of the screen width to swipe before the Google app opens. */
        private const val OPEN_THRESHOLD = 0.12f

        private fun launchIntent(context: Context): Intent? =
            context.packageManager.getLaunchIntentForPackage(GOOGLE_APP)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        /** True when the Google app is installed, enabled and can be opened. */
        fun isAvailable(context: Context): Boolean = launchIntent(context) != null
    }
}
