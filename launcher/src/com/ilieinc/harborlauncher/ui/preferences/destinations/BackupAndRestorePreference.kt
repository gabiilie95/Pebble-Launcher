package com.ilieinc.harborlauncher.ui.preferences.destinations

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.android.launcher3.R
import com.ilieinc.harborlauncher.backup.ui.restoreBackupOpener
import com.ilieinc.harborlauncher.backup.ui.restoreNovaBackupOpener
import com.ilieinc.harborlauncher.ui.preferences.LocalIsExpandedScreen
import com.ilieinc.harborlauncher.ui.preferences.components.NavigationActionPreference
import com.ilieinc.harborlauncher.ui.preferences.components.controls.ClickablePreference
import com.ilieinc.harborlauncher.ui.preferences.components.layout.PreferenceGroup
import com.ilieinc.harborlauncher.ui.preferences.components.layout.PreferenceLayout
import com.ilieinc.harborlauncher.ui.preferences.navigation.CreateBackup

@Composable
fun BackupAndRestorePreference(
    modifier: Modifier = Modifier,
) {
    PreferenceLayout(
        label = stringResource(R.string.backup_and_restore_label),
        backArrowVisible = !LocalIsExpandedScreen.current,
        modifier = modifier,
    ) {
        PreferenceGroup {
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
        }
        PreferenceGroup {
            ClickablePreference(
                label = stringResource(R.string.restore_nova_backup),
                subtitle = stringResource(R.string.restore_nova_backup_description),
                onClick = restoreNovaBackupOpener(),
            )
        }
    }
}
