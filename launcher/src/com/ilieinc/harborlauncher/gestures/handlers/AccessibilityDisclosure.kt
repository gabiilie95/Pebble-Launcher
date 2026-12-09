package com.ilieinc.harborlauncher.gestures.handlers

import android.content.Intent
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.android.launcher3.R
import com.ilieinc.harborlauncher.HarborLauncher
import com.ilieinc.harborlauncher.ui.ModalBottomSheetContent
import com.ilieinc.harborlauncher.views.ComposeBottomSheet

/**
 * [Harbor] Prominent disclosure for Harbor's accessibility service (Google Play User Data policy).
 *
 * Harbor is not an accessibility tool (isAccessibilityTool is deliberately unset), so before any path sends the user to
 * Android's Accessibility settings it must say what the service does, that it reads and collects nothing, and get an
 * affirmative Accept. Decline (or dismissing the sheet) closes it without opening settings or enabling anything.
 *
 * This is the only place in Harbor that opens Accessibility settings.
 */
object AccessibilityDisclosure {

    /** @param action what the gesture does, completing "To … with your gesture", e.g. R.string.sleep_a11y_hint. */
    fun show(launcher: HarborLauncher, @StringRes action: Int) {
        ComposeBottomSheet.show(launcher) {
            AccessibilityDisclosureSheet(
                action = action,
                onAccept = {
                    close(true)
                    launcher.startActivity(
                        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                },
                onDecline = { close(true) },
            )
        }
    }
}

@Composable
private fun AccessibilityDisclosureSheet(
    @StringRes action: Int,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
) {
    val maxTextHeight = (LocalConfiguration.current.screenHeightDp * 0.6f).dp
    ModalBottomSheetContent(
        modifier = Modifier.padding(top = 16.dp),
        title = { Text(text = stringResource(R.string.a11y_disclosure_title)) },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = maxTextHeight)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(text = stringResource(R.string.a11y_disclosure_why, stringResource(action)))
                Heading(R.string.a11y_disclosure_what_heading)
                Text(text = stringResource(R.string.a11y_disclosure_what))
                Heading(R.string.a11y_disclosure_data_heading)
                Text(text = stringResource(R.string.a11y_disclosure_data))
                Spacer(Modifier.padding(top = 12.dp))
                Text(text = stringResource(R.string.a11y_disclosure_optional))
                Spacer(Modifier.padding(top = 12.dp))
                Text(text = stringResource(R.string.a11y_disclosure_next))
            }
        },
        buttons = {
            OutlinedButton(onClick = onDecline, shapes = ButtonDefaults.shapes()) {
                Text(text = stringResource(R.string.a11y_disclosure_decline))
            }
            Spacer(modifier = Modifier.requiredWidth(8.dp))
            Button(onClick = onAccept, shapes = ButtonDefaults.shapes()) {
                Text(text = stringResource(R.string.a11y_disclosure_accept))
            }
        },
    )
}

@Composable
private fun Heading(@StringRes text: Int) {
    Text(
        text = stringResource(text),
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
    )
}
