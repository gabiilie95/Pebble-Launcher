package com.ilieinc.harborlauncher.allapps

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.android.launcher3.ExtendedEditText

/**
 * [Harbor] Shows the keyboard for the drawer search field, reliably.
 *
 * A single showSoftInput() right after requestFocus() is often ignored: the input method has not connected
 * to the field yet, or the drawer is still settling after being pulled up. So after asking once, this checks
 * again on the next frame and a moment later, and asks the window to show the keyboard if it is still hidden.
 */
object SearchKeyboard {

    private const val RETRY_DELAY_MS = 250L

    fun show(input: ExtendedEditText) {
        input.showKeyboard()
        input.post { ensureShown(input) }
        input.postDelayed({ ensureShown(input) }, RETRY_DELAY_MS)
    }

    private fun ensureShown(input: ExtendedEditText) {
        if (!input.isAttachedToWindow || !input.hasFocus()) return
        val imeVisible = ViewCompat.getRootWindowInsets(input)?.isVisible(WindowInsetsCompat.Type.ime()) == true
        if (imeVisible) return
        val window = input.context.findActivity()?.window
        if (window != null) {
            WindowCompat.getInsetsController(window, input).show(WindowInsetsCompat.Type.ime())
        } else {
            input.showKeyboard()
        }
    }

    private tailrec fun Context.findActivity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }
}
