package com.ilieinc.harborlauncher.ui.preferences.components

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.android.launcher3.R
import com.ilieinc.harborlauncher.HarborFeed
import com.ilieinc.harborlauncher.ui.preferences.components.controls.ClickablePreference

/** [Harbor] Shows where the feed connection stands; tapping it opens Harbor Feed's status screen. */
@Composable
fun FeedStatusPreference(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val status = remember { HarborFeed.status(context) }
    ClickablePreference(
        label = stringResource(R.string.harbor_feed_status_label),
        subtitle = stringResource(status),
        modifier = modifier,
        onClick = {
            if (!HarborFeed.openStatus(context)) {
                Toast.makeText(context, R.string.harbor_feed_status_open_failed, Toast.LENGTH_LONG).show()
            }
        },
    )
}
