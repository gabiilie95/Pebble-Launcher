package com.ilieinc.harborlauncher.ui.preferences.destinations

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.android.launcher3.R
import com.ilieinc.harborlauncher.sync.WallpaperSyncManager
import com.ilieinc.harborlauncher.ui.preferences.components.WallpaperAccessPermissionDialog
import com.ilieinc.harborlauncher.ui.preferences.components.controls.ClickablePreference
import com.ilieinc.harborlauncher.ui.preferences.components.controls.SwitchPreference
import com.ilieinc.harborlauncher.ui.preferences.components.layout.PreferenceGroup
import com.ilieinc.harborlauncher.ui.preferences.components.layout.PreferenceTemplate
import com.ilieinc.harborlauncher.ui.util.isPlayStoreFlavor
import com.ilieinc.harborlauncher.util.FileAccessManager
import com.ilieinc.harborlauncher.util.FileAccessState

/**
 * Settings › Cloud sync › Wallpaper: share one wallpaper across the group. Shown while this device
 * is in a group.
 */
@Composable
internal fun WallpaperSyncSection(syncEnabled: Boolean) {
    val context = LocalContext.current
    val manager = remember { WallpaperSyncManager.INSTANCE.get(context) }
    val state by manager.ui.collectAsState()
    val fileAccess = remember { FileAccessManager.getInstance(context) }
    val allFilesState by fileAccess.allFilesAccessState.collectAsState()
    var askingAccess by rememberSaveable { mutableStateOf(false) }
    val now = rememberNow()

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) manager.shareImage(uri)
    }

    LifecycleResumeEffect(Unit) {
        askingAccess = false
        manager.refreshAccess()
        onPauseOrDispose { }
    }

    val active = syncEnabled && state.enabled
    PreferenceGroup(
        heading = stringResource(R.string.wallpaper_sync_heading),
        description = stringResource(R.string.wallpaper_sync_description),
    ) {
        SwitchPreference(
            checked = state.enabled,
            onCheckedChange = manager::setEnabled,
            label = stringResource(R.string.wallpaper_sync_switch),
            description = when {
                !state.enabled -> stringResource(R.string.wallpaper_sync_off)

                state.lastSyncedAtMs > 0 && state.lastFromDevice != null ->
                    stringResource(R.string.wallpaper_sync_last, state.lastFromDevice!!, relativeTime(state.lastSyncedAtMs, now))

                state.canRead -> stringResource(R.string.wallpaper_sync_automatic)

                else -> stringResource(R.string.wallpaper_sync_manual)
            },
            enabled = syncEnabled,
        )
        state.pendingLive?.let { live ->
            ClickablePreference(
                label = stringResource(R.string.wallpaper_sync_live_title, live.label.ifBlank { live.component.substringBefore('/') }),
                subtitle = stringResource(R.string.wallpaper_sync_live_description),
                onClick = { manager.openPendingLive(context) },
            )
        }
        if (active && !state.canRead && !isPlayStoreFlavor()) {
            ClickablePreference(
                label = stringResource(R.string.wallpaper_sync_allow_access),
                subtitle = stringResource(
                    if (state.changedButUnreadable) R.string.wallpaper_sync_changed_unreadable else R.string.wallpaper_sync_allow_access_description,
                ),
                onClick = { askingAccess = true },
            )
        }
        if (active) {
            ClickablePreference(
                label = stringResource(R.string.wallpaper_sync_pick),
                subtitle = stringResource(R.string.wallpaper_sync_pick_description),
                onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            )
            ClickablePreference(
                label = stringResource(R.string.wallpaper_sync_now),
                onClick = { manager.syncNow() },
            )
        }
        state.message?.let { message ->
            PreferenceTemplate(
                title = { Text(message) },
                onClick = manager::dismissMessage,
            )
        }
    }

    if (askingAccess) {
        WallpaperAccessPermissionDialog(
            managedFilesChecked = allFilesState != FileAccessState.Denied,
            onDismiss = { askingAccess = false },
            onPermissionRequest = { manager.refreshAccess() },
        )
    }
}
