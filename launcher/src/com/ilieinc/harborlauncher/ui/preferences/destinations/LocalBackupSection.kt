package com.ilieinc.harborlauncher.ui.preferences.destinations

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.android.launcher3.R
import com.ilieinc.harborlauncher.backup.ui.restoreBackupOpener
import com.ilieinc.harborlauncher.backup.ui.restoreNovaBackupOpener
import com.ilieinc.harborlauncher.ui.preferences.components.NavigationActionPreference
import com.ilieinc.harborlauncher.ui.preferences.components.controls.ClickablePreference
import com.ilieinc.harborlauncher.ui.preferences.components.layout.PreferenceGroup
import com.ilieinc.harborlauncher.ui.preferences.navigation.CreateBackup

/**
 * File backups on the Cloud sync screen (formerly the separate "Backup and restore" page): save a
 * backup file, restore one, or import a Nova Launcher backup. Shown whether or not the user is signed in.
 */
@Composable
fun LocalBackupSection() {
    PreferenceGroup(
        heading = stringResource(R.string.local_backup_heading),
        description = stringResource(R.string.local_backup_description),
    ) {
        NavigationActionPreference(
            label = stringResource(R.string.create_backup),
            subtitle = stringResource(R.string.create_backup_description),
            destination = CreateBackup,
        )
        ClickablePreference(
            label = stringResource(R.string.restore_backup),
            subtitle = stringResource(R.string.restore_backup_description),
            onClick = restoreBackupOpener(),
        )
        ClickablePreference(
            label = stringResource(R.string.restore_nova_backup),
            subtitle = stringResource(R.string.restore_nova_backup_description),
            onClick = restoreNovaBackupOpener(),
        )
    }
}
