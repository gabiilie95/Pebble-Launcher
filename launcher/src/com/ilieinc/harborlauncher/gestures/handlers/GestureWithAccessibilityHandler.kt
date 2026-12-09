package com.ilieinc.harborlauncher.gestures.handlers

import android.content.Intent
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.android.launcher3.R
import com.ilieinc.harborlauncher.HarborLauncher
import com.ilieinc.harborlauncher.harborApp
import com.ilieinc.harborlauncher.ui.ModalBottomSheetContent

object GestureWithAccessibilityHandler {

    fun onTrigger(launcher: HarborLauncher, stringAction: Int, action: Int) {
        val app = launcher.harborApp
        // [Harbor] Play's User Data policy: show the prominent disclosure and get Accept before opening
        // Accessibility settings (see AccessibilityDisclosure).
        if (!app.isAccessibilityServiceBound()) {
            AccessibilityDisclosure.show(launcher, stringAction)
            return
        }
        app.performGlobalAction(action)
    }
}

@Composable
fun ServiceWarningDialog(
    title: Int,
    action: Int,
    settingsIntent: Intent,
    modifier: Modifier = Modifier,
    handleClose: () -> Unit,
) {
    val context = LocalContext.current
    ModalBottomSheetContent(
        modifier = modifier.padding(top = 16.dp),
        title = { Text(text = stringResource(id = title)) },
        text = {
            // [Harbor] Only the device admin sleep method uses this sheet now, so it shows that method's own text
            // instead of the accessibility hint and disclaimer (accessibility has AccessibilityDisclosure).
            Text(text = stringResource(action))
        },
        buttons = {
            OutlinedButton(
                onClick = handleClose,
                shapes = ButtonDefaults.shapes(),
            ) {
                Text(text = stringResource(id = android.R.string.cancel))
            }
            Spacer(modifier = Modifier.requiredWidth(8.dp))
            Button(
                onClick = {
                    context.startActivity(settingsIntent)
                    handleClose()
                },
                shapes = ButtonDefaults.shapes(),
            ) {
                Text(text = stringResource(id = R.string.open_permission_settings))
            }
        },
    )
}
