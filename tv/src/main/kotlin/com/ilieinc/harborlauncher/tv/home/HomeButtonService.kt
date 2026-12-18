package com.ilieinc.harborlauncher.tv.home

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import com.ilieinc.harborlauncher.tv.ui.HomeActivity

/**
 * Google TV sends the remote's Home button to its own home screen even when another launcher is the default. This
 * optional accessibility service catches the Home key and opens Harbor instead. A long press is passed on as the
 * system's own panel, the closest thing an app can open to what Google TV does there. It reads no screen content.
 */
class HomeButtonService : AccessibilityService() {
    private var downAt = 0L

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_HOME) return false
        when (event.action) {
            KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) downAt = event.eventTime

            KeyEvent.ACTION_UP -> if (event.eventTime - downAt >= LONG_PRESS_MS) {
                performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
            } else {
                openHarbor()
            }
        }
        return true
    }

    private fun openHarbor() {
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_HOME)
            .setComponent(ComponentName(this, HomeActivity::class.java))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        runCatching { startActivity(intent) }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    companion object {
        private const val LONG_PRESS_MS = 600L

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
