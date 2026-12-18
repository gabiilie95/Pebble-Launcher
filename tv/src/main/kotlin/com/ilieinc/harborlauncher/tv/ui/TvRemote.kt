package com.ilieinc.harborlauncher.tv.ui

import android.view.KeyEvent
import android.view.ViewConfiguration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onPreviewKeyEvent
import com.ilieinc.harborlauncher.tv.core.TvSelect
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private fun KeyEvent.isSelect() = when (keyCode) {
    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> true
    else -> false
}

/** Own remote presses before the TV Surface. Keep its click semantics for touch and accessibility. */
@Composable
internal fun Modifier.tileSelect(open: () -> Unit, options: () -> Unit): Modifier {
    val press = remember { TvSelect() }
    val scope = rememberCoroutineScope()
    val menu = rememberUpdatedState(options)
    val timeout = ViewConfiguration.getLongPressTimeout().toLong()
    return onFocusChanged { if (!it.hasFocus) press.cancel() }.onPreviewKeyEvent { key ->
        val event = key.nativeKeyEvent
        if (!event.isSelect()) return@onPreviewKeyEvent false
        val start = event.downTime
        when (event.action) {
            KeyEvent.ACTION_DOWN -> if (press.start(start, event.repeatCount)) {
                scope.launch {
                    delay(timeout)
                    if (press.claim(start)) menu.value()
                }
            }

            KeyEvent.ACTION_UP -> if (press.claim(start) && !event.isCanceled) {
                if (event.eventTime - start >= timeout) menu.value() else open()
            }
        }
        true
    }
}

/** A dialog created mid-press can receive repeats and release without the original down. */
@Composable
internal fun Modifier.freshSelect(): Modifier {
    val press = remember { TvSelect() }
    return onPreviewKeyEvent { key ->
        val event = key.nativeKeyEvent
        if (!event.isSelect()) return@onPreviewKeyEvent false
        when (event.action) {
            KeyEvent.ACTION_DOWN -> !press.start(event.downTime, event.repeatCount)
            KeyEvent.ACTION_UP -> !press.claim(event.downTime) || event.isCanceled
            else -> true
        }
    }
}
