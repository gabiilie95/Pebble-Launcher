package com.ilieinc.harborlauncher.tv.home

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import com.ilieinc.harborlauncher.tv.ui.HomeActivity

/**
 * Google TV sends the remote's Home button to its own home screen even when another launcher is the default. This
 * optional accessibility service watches the Home key without taking it, so holding Home still opens Google TV's
 * panel exactly as before. After a short press it brings Harbor back in front of Google TV's home screen. It reads
 * no screen content: only the Home key's timing and which app's window came to the front.
 */
class HomeButtonService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private var downAt = 0L

    /** Until when a stock home screen coming to the front is answered with Harbor. */
    private var reclaimUntil = 0L

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_HOME) return false
        when (event.action) {
            KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) downAt = event.eventTime

            KeyEvent.ACTION_UP -> if (!event.isCanceled && event.eventTime - downAt < LONG_PRESS_MS) {
                // A short press: the system opens its home screen; follow it with Harbor.
                reclaimUntil = SystemClock.uptimeMillis() + RECLAIM_WINDOW_MS
                handler.postDelayed(::openHarbor, FIRST_LAUNCH_DELAY_MS)
            }
        }
        // Never consume Home: holding it must still reach Google TV (its panel).
        return false
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        if (SystemClock.uptimeMillis() > reclaimUntil) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName) {
            reclaimUntil = 0
        } else if (pkg in STOCK_HOMES) {
            openHarbor()
        }
    }

    private fun openHarbor() {
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_HOME)
            .setComponent(ComponentName(this, HomeActivity::class.java))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        runCatching { startActivity(intent) }
    }

    override fun onInterrupt() = Unit

    companion object {
        private const val LONG_PRESS_MS = 500L
        private const val FIRST_LAUNCH_DELAY_MS = 150L
        private const val RECLAIM_WINDOW_MS = 2_000L

        /** Home screens that Google TV and Android TV open on Home. */
        private val STOCK_HOMES = setOf(
            "com.google.android.apps.tv.launcherx",
            "com.google.android.tvlauncher",
            "com.google.android.leanbacklauncher",
        )

        fun component(context: Context) = ComponentName(context, HomeButtonService::class.java)

        fun isOn(context: Context): Boolean {
            val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            val me = component(context)
            return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
        }

        /** For TVs whose settings hide accessibility services: the adb commands that switch it on. */
        fun adbCommand(context: Context): String {
            val name = component(context).flattenToShortString()
            return "adb shell settings put secure enabled_accessibility_services $name && adb shell settings put secure accessibility_enabled 1"
        }
    }
}
