package com.ilieinc.harborlauncher.ui.preferences.components

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.android.launcher3.R
import com.ilieinc.harborlauncher.HarborFeed
import com.ilieinc.harborlauncher.HarborLinks
import com.ilieinc.harborlauncher.ui.util.isPlayStoreFlavor
import com.ilieinc.harborlauncher.ui.preferences.components.controls.ClickablePreference

/**
 * [Harbor] Shows where the feed connection stands; tapping it opens Harbor Feed's status screen (or, on the Play build
 * without Harbor Feed, the feed section of Harbor's GitHub page).
 */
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
            // [Harbor] Play build without Harbor Feed: explain the feed on Harbor's GitHub page.
            if (isPlayStoreFlavor() && !HarborFeed.isInstalled(context)) {
                try {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse(HarborLinks.FEED_HELP)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                } catch (_: Exception) {
                    Toast.makeText(context, HarborLinks.FEED_HELP, Toast.LENGTH_LONG).show()
                }
            } else if (!HarborFeed.openStatus(context)) {
                Toast.makeText(context, R.string.harbor_feed_status_open_failed, Toast.LENGTH_LONG).show()
            }
        },
    )
}
