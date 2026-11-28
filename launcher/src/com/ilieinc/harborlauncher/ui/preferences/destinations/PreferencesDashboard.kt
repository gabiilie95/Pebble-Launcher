/*
 * Copyright 2021, Lawnchair
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.ilieinc.harborlauncher.ui.preferences.destinations

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.os.Process
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.TipsAndUpdates
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.getSystemService
import com.android.launcher3.BuildConfig
import com.android.launcher3.R
import com.android.launcher3.util.MSDLPlayerWrapper
import com.google.android.msdl.data.model.MSDLToken
import com.ilieinc.harborlauncher.HarborApp
import com.ilieinc.harborlauncher.HarborLauncher
import com.ilieinc.harborlauncher.preferences.getAdapter
import com.ilieinc.harborlauncher.preferences.observeAsState
import com.ilieinc.harborlauncher.preferences.preferenceManager
import com.ilieinc.harborlauncher.preferences2.firstCached
import com.ilieinc.harborlauncher.preferences2.preferenceManager2
import com.ilieinc.harborlauncher.ui.OverflowMenuGrouped
import com.ilieinc.harborlauncher.ui.preferences.components.AnnouncementPreference
import com.ilieinc.harborlauncher.ui.preferences.components.controls.PreferenceCategory
import com.ilieinc.harborlauncher.ui.preferences.components.controls.WarningPreference
import com.ilieinc.harborlauncher.ui.preferences.components.layout.ClickableIcon
import com.ilieinc.harborlauncher.ui.preferences.components.layout.ExpandAndShrink
import com.ilieinc.harborlauncher.ui.preferences.components.layout.PreferenceGroup
import com.ilieinc.harborlauncher.ui.preferences.components.layout.PreferenceLayout
import com.ilieinc.harborlauncher.ui.preferences.components.layout.PreferenceTemplate
import com.ilieinc.harborlauncher.ui.preferences.components.layout.ProvideDescriptionTextStyle
import com.ilieinc.harborlauncher.ui.preferences.data.liveinfo.SyncLiveInformation
import com.ilieinc.harborlauncher.ui.preferences.navigation.About
import com.ilieinc.harborlauncher.ui.preferences.navigation.AppDrawer
import com.ilieinc.harborlauncher.ui.preferences.navigation.AppUpdates
import com.ilieinc.harborlauncher.ui.preferences.navigation.BackupAndRestore
import com.ilieinc.harborlauncher.ui.preferences.navigation.CloudSync
import com.ilieinc.harborlauncher.ui.preferences.navigation.DebugMenu
import com.ilieinc.harborlauncher.ui.preferences.navigation.Dock
import com.ilieinc.harborlauncher.ui.preferences.navigation.ExperimentalFeatures
import com.ilieinc.harborlauncher.ui.preferences.navigation.Folders
import com.ilieinc.harborlauncher.ui.preferences.navigation.General
import com.ilieinc.harborlauncher.ui.preferences.navigation.Gestures
import com.ilieinc.harborlauncher.ui.preferences.navigation.HomeScreen
import com.ilieinc.harborlauncher.ui.preferences.navigation.LayoutImport
import com.ilieinc.harborlauncher.ui.preferences.navigation.PreferenceRootRoute
import com.ilieinc.harborlauncher.ui.preferences.navigation.Quickstep
import com.ilieinc.harborlauncher.ui.preferences.navigation.Search
import com.ilieinc.harborlauncher.ui.preferences.navigation.Smartspace
import com.ilieinc.harborlauncher.ui.util.addIf
import com.ilieinc.harborlauncher.util.isDefaultLauncher
import com.ilieinc.harborlauncher.util.restartLauncher

@Composable
fun PreferencesDashboard(
    currentRoute: PreferenceRootRoute,
    onNavigate: (PreferenceRootRoute) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    SyncLiveInformation()
    val prefs = preferenceManager()
    val prefs2 = preferenceManager2()

    val aboutDescrption = if (prefs.hideVersionInfo.get()) {
        prefs.pseudonymVersion.get()
    } else {
        "${context.getString(R.string.derived_app_name)} ${BuildConfig.MAJOR_VERSION}"
    }

    PreferenceLayout(
        label = stringResource(id = R.string.settings),
        modifier = modifier,
        verticalArrangement = Arrangement.Top,
        backArrowVisible = false,
        actions = { PreferencesOverflowMenu(currentRoute = currentRoute, onNavigate = onNavigate) },
    ) {
        AnnouncementPreference()

        if (BuildConfig.APPLICATION_ID.contains("nightly") || BuildConfig.DEBUG) {
            PreferencesDebugWarning()
            Spacer(modifier = Modifier.height(8.dp))
        }

        if (!context.isDefaultLauncher()) {
            PreferencesSetDefaultLauncherWarning()
            Spacer(modifier = Modifier.height(8.dp))
        }

        val deckLayout = prefs2.deckLayout.getAdapter()
        PreferenceGroup {
            PreferenceCategory(
                label = stringResource(R.string.general_label),
                description = stringResource(R.string.general_description),
                iconResource = R.drawable.ic_general,
                onNavigate = { onNavigate(General) },
                isSelected = currentRoute is General,
            )

            PreferenceCategory(
                label = stringResource(R.string.home_screen_label),
                description = stringResource(R.string.home_screen_description),
                iconResource = R.drawable.ic_home_screen,
                onNavigate = { onNavigate(HomeScreen) },
                isSelected = currentRoute is HomeScreen,
            )

            val isSmartspaceEnabled = prefs2.enableSmartspace.firstCached()
            PreferenceCategory(
                label = stringResource(id = R.string.smartspace_widget),
                description = stringResource(R.string.smartspace_widget_description),
                iconResource = if (isSmartspaceEnabled) R.drawable.ic_smartspace else R.drawable.ic_smartspace_off,
                onNavigate = { onNavigate(Smartspace) },
                isSelected = currentRoute is Smartspace,
            )

            PreferenceCategory(
                label = stringResource(R.string.dock_label),
                description = stringResource(R.string.dock_description),
                iconResource = R.drawable.ic_dock,
                onNavigate = { onNavigate(Dock) },
                isSelected = currentRoute is Dock,
            )

            ExpandAndShrink(
                visible = !deckLayout.state.value,
            ) {
                PreferenceCategory(
                    label = stringResource(R.string.app_drawer_label),
                    description = stringResource(R.string.app_drawer_description),
                    iconResource = R.drawable.ic_apps,
                    onNavigate = { onNavigate(AppDrawer) },
                    isSelected = currentRoute is AppDrawer,
                )
            }

            PreferenceCategory(
                label = stringResource(R.string.search_bar_label),
                description = stringResource(R.string.drawer_search_description),
                iconResource = R.drawable.ic_search,
                onNavigate = { onNavigate(Search()) },
                isSelected = currentRoute is Search,
            )

            PreferenceCategory(
                label = stringResource(R.string.folders_label),
                description = stringResource(R.string.folders_description),
                iconResource = R.drawable.ic_folder,
                onNavigate = { onNavigate(Folders) },
                isSelected = currentRoute is Folders,
            )

            PreferenceCategory(
                label = stringResource(id = R.string.gestures_label),
                description = stringResource(R.string.gestures_description),
                iconResource = R.drawable.ic_gestures,
                onNavigate = { onNavigate(Gestures) },
                isSelected = currentRoute is Gestures,
            )

            ExpandAndShrink(
                visible = HarborApp.isRecentsEnabled || BuildConfig.DEBUG,
            ) {
                PreferenceCategory(
                    label = stringResource(id = R.string.quickstep_label),
                    description = stringResource(id = R.string.quickstep_description),
                    iconResource = R.drawable.ic_quickstep,
                    onNavigate = { onNavigate(Quickstep) },
                    isSelected = currentRoute is Quickstep,
                )
            }

            PreferenceCategory(
                label = stringResource(R.string.cloud_sync_label),
                description = stringResource(R.string.cloud_sync_description),
                iconResource = R.drawable.ic_cloud_sync,
                onNavigate = { onNavigate(CloudSync) },
                isSelected = currentRoute is CloudSync,
            )

            // [Harbor] Import a home screen from screenshots.
            PreferenceCategory(
                label = stringResource(R.string.layout_import_label),
                description = stringResource(R.string.layout_import_description),
                iconResource = R.drawable.ic_layout_import,
                onNavigate = { onNavigate(LayoutImport) },
                isSelected = currentRoute is LayoutImport,
            )

            PreferenceCategory(
                label = stringResource(R.string.backup_and_restore_label),
                description = stringResource(R.string.backup_and_restore_description),
                iconResource = R.drawable.backup_restore,
                onNavigate = { onNavigate(BackupAndRestore) },
                isSelected = currentRoute is BackupAndRestore,
            )

            // [Harbor] App updates.
            PreferenceCategory(
                label = stringResource(R.string.app_updates_label),
                description = stringResource(R.string.app_updates_description),
                iconResource = R.drawable.ic_harbor_update,
                onNavigate = { onNavigate(AppUpdates) },
                isSelected = currentRoute is AppUpdates,
            )

            PreferenceCategory(
                label = stringResource(R.string.about_label),
                description = aboutDescrption,
                iconResource = R.drawable.ic_about,
                onNavigate = { onNavigate(About) },
                isSelected = currentRoute is About,
            )
        }
    }
}

@Composable
fun RowScope.PreferencesOverflowMenu(
    currentRoute: PreferenceRootRoute,
    onNavigate: (PreferenceRootRoute) -> Unit,
    modifier: Modifier = Modifier,
) {
    val enableDebug by preferenceManager().enableDebugMenu.observeAsState()
    val highlightColor = MaterialTheme.colorScheme.surfaceColorAtElevation(4.dp)
    val highlightShape = MaterialTheme.shapes.large

    if (enableDebug) {
        ClickableIcon(
            imageVector = Icons.Rounded.Build,
            onClick = { onNavigate(DebugMenu) },
            modifier = Modifier.addIf(currentRoute == DebugMenu) {
                Modifier
                    .clip(highlightShape)
                    .background(highlightColor)
            },
        )
    }
    val context = LocalContext.current

    OverflowMenuGrouped(
        modifier = modifier.addIf(
            listOf(ExperimentalFeatures).any {
                currentRoute == it
            },
        ) {
            Modifier
                .clip(highlightShape)
                .background(highlightColor)
        },
    ) {
        DropdownMenuGroup(
            shapes = MenuDefaults.groupShape(0, 1),
        ) {
            DropdownMenuItem(
                leadingIcon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_about),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                onClick = {
                    openAppInfo(context)
                    hideMenu()
                },
                text = {
                    Text(text = stringResource(id = R.string.app_info_drop_target_label))
                },
            )
            DropdownMenuItem(
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                onClick = {
                    restartLauncher(context)
                    hideMenu()
                },
                text = {
                    Text(text = stringResource(id = R.string.debug_restart_launcher))
                },
            )
            DropdownMenuItem(
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Science,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                onClick = {
                    onNavigate(ExperimentalFeatures)
                    hideMenu()
                },
                text = {
                    Text(text = stringResource(id = R.string.experimental_features_label))
                },
            )
        }

        Spacer(Modifier.height(MenuDefaults.GroupSpacing))
    }
}

@Composable
fun PreferencesDebugWarning(
    modifier: Modifier = Modifier,
) {
    WarningPreference(
        // Don't move to strings.xml, no need to translate this warning
        text = "You are using a development build, which may contain bugs and broken features. Use at your own risk!",
        modifier = modifier.padding(horizontal = 16.dp),
        standalone = true,
        colors = ListItemDefaults.segmentedColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
        ),
    )
}

@Composable
fun PreferencesSetDefaultLauncherWarning(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val mMSDLPlayerWrapper = MSDLPlayerWrapper.INSTANCE.get(context)
    Surface(
        modifier = modifier.padding(horizontal = 16.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        PreferenceTemplate(
            modifier = Modifier,
            onClick = {
                mMSDLPlayerWrapper.playToken(MSDLToken.TAP_MEDIUM_EMPHASIS)
                Intent(Settings.ACTION_HOME_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .let { context.startActivity(it) }
                (context as? Activity)?.finish()
            },
            title = {
                ProvideDescriptionTextStyle {
                    Text(
                        text = stringResource(id = R.string.set_default_launcher_tip),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            startWidget = {
                Icon(
                    imageVector = Icons.Rounded.TipsAndUpdates,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    contentDescription = null,
                )
            },
        )
    }
}

fun openAppInfo(context: Context) {
    val launcherApps = context.getSystemService<LauncherApps>()
    val componentName = ComponentName(context, HarborLauncher::class.java)
    launcherApps?.startAppDetailsActivity(componentName, Process.myUserHandle(), null, null)
}
