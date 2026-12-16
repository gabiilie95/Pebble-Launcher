package com.ilieinc.harborlauncher.ui.preferences.destinations

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.android.launcher3.R
import com.ilieinc.harborlauncher.crash.CrashLoopGuard
import com.ilieinc.harborlauncher.ui.preferences.components.controls.ClickablePreference
import com.ilieinc.harborlauncher.ui.preferences.components.layout.PreferenceGroup

/** Shown at the top of Settings › Cloud sync after crash-loop safe mode ran, until dismissed. */
@Composable
fun CrashLoopNotice(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var safeMode by remember { mutableStateOf(CrashLoopGuard.safeMode(context)) }
    val mode = safeMode ?: return
    val copiedText = stringResource(R.string.crash_loop_copied)

    PreferenceGroup(
        modifier = modifier,
        heading = stringResource(R.string.crash_loop_heading),
        description = stringResource(if (mode.restoredLayout) R.string.crash_loop_body_restored else R.string.crash_loop_body),
    ) {
        mode.report?.let { report ->
            ClickablePreference(
                label = stringResource(R.string.crash_loop_copy),
                subtitle = stringResource(R.string.crash_loop_copy_description),
                onClick = {
                    val clipboard = context.getSystemService(ClipboardManager::class.java)
                    clipboard?.setPrimaryClip(ClipData.newPlainText("Harbor crash", report))
                    Toast.makeText(context, copiedText, Toast.LENGTH_SHORT).show()
                },
            )
        }
        ClickablePreference(
            label = stringResource(R.string.crash_loop_dismiss),
            onClick = {
                CrashLoopGuard.dismissSafeMode(context)
                safeMode = null
            },
        )
    }
}
