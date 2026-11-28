package com.ilieinc.harborlauncher.ui.preferences.destinations

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.android.launcher3.R
import com.ilieinc.harborlauncher.sync.CloudSyncManager
import com.ilieinc.harborlauncher.sync.SyncUiState
import com.ilieinc.harborlauncher.sync.core.BackupKind
import com.ilieinc.harborlauncher.sync.core.BackupMeta
import com.ilieinc.harborlauncher.sync.core.BackupRules
import com.ilieinc.harborlauncher.ui.preferences.components.controls.ClickablePreference
import com.ilieinc.harborlauncher.ui.preferences.components.controls.SwitchPreference
import com.ilieinc.harborlauncher.ui.preferences.components.layout.PreferenceGroup

/**
 * Cloud backups (restore points) on the Cloud sync screen: back up now, the list of backups with
 * their device and date, restore and delete, and the automatic backup switch.
 */
@Composable
fun CloudBackupSection(state: SyncUiState, manager: CloudSyncManager) {
    LaunchedEffect(Unit) { manager.refreshBackups() }

    var naming by rememberSaveable { mutableStateOf(false) }
    var openBackupId by rememberSaveable { mutableStateOf<String?>(null) }
    var restoringId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }
    val backups = state.backups

    PreferenceGroup(
        heading = stringResource(R.string.cloud_backup_heading),
        description = stringResource(R.string.cloud_backup_description, BackupRules.MAX_BACKUPS),
    ) {
        ClickablePreference(
            label = stringResource(R.string.cloud_backup_now),
            subtitle = stringResource(R.string.cloud_backup_now_description),
            onClick = { naming = true },
        )
        when {
            backups == null -> ClickablePreference(
                label = stringResource(R.string.cloud_backup_loading),
                onClick = manager::refreshBackups,
            )

            backups.isEmpty() -> ClickablePreference(
                label = stringResource(R.string.cloud_backup_none),
                onClick = {},
            )

            else -> {
                for (backup in backups) {
                    ClickablePreference(
                        label = backupTitle(backup),
                        subtitle = backupSubtitle(backup),
                        onClick = { openBackupId = backup.id },
                    )
                }
            }
        }
        SwitchPreference(
            checked = state.autoBackup,
            onCheckedChange = manager::setAutoBackup,
            label = stringResource(R.string.cloud_backup_auto),
            description = stringResource(R.string.cloud_backup_auto_description),
        )
    }

    if (naming) {
        BackupNameDialog(
            onConfirm = {
                manager.backUpNow(it)
                naming = false
            },
            onDismiss = { naming = false },
        )
    }
    openBackupId?.let { id ->
        val backup = backups?.firstOrNull { it.id == id }
        if (backup == null) {
            openBackupId = null
        } else {
            AlertDialog(
                onDismissRequest = { openBackupId = null },
                title = { Text(backupTitle(backup)) },
                text = {
                    Column {
                        Text(backupSubtitle(backup))
                        TextButton(onClick = {
                            restoringId = id
                            openBackupId = null
                        }) { Text(stringResource(R.string.cloud_backup_restore)) }
                        TextButton(onClick = {
                            deletingId = id
                            openBackupId = null
                        }) { Text(stringResource(R.string.cloud_backup_delete)) }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(onClick = { openBackupId = null }) { Text(stringResource(R.string.cloud_sync_cancel)) }
                },
            )
        }
    }
    restoringId?.let { id ->
        val title = backups?.firstOrNull { it.id == id }?.let { backupTitle(it) }.orEmpty()
        AlertDialog(
            onDismissRequest = { restoringId = null },
            title = { Text(stringResource(R.string.cloud_backup_restore_title, title)) },
            text = {
                Text(
                    stringResource(
                        if (state.autoBackup) R.string.cloud_backup_restore_confirm_auto else R.string.cloud_backup_restore_confirm,
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    manager.restoreBackup(id)
                    restoringId = null
                }) { Text(stringResource(R.string.cloud_backup_restore)) }
            },
            dismissButton = { TextButton(onClick = { restoringId = null }) { Text(stringResource(R.string.cloud_sync_cancel)) } },
        )
    }
    deletingId?.let { id ->
        val title = backups?.firstOrNull { it.id == id }?.let { backupTitle(it) }.orEmpty()
        AlertDialog(
            onDismissRequest = { deletingId = null },
            title = { Text(stringResource(R.string.cloud_backup_delete)) },
            text = { Text(stringResource(R.string.cloud_backup_delete_confirm, title)) },
            confirmButton = {
                TextButton(onClick = {
                    manager.deleteBackup(id)
                    deletingId = null
                }) { Text(stringResource(R.string.cloud_backup_delete)) }
            },
            dismissButton = { TextButton(onClick = { deletingId = null }) { Text(stringResource(R.string.cloud_sync_cancel)) } },
        )
    }
}

@Composable
private fun backupTitle(backup: BackupMeta): String = when {
    backup.name.isNotBlank() -> backup.name
    backup.kind == BackupKind.BEFORE_PULL -> stringResource(R.string.cloud_backup_kind_before_pull)
    backup.kind == BackupKind.BEFORE_RESTORE -> stringResource(R.string.cloud_backup_kind_before_restore)
    else -> stringResource(R.string.cloud_backup_kind_manual)
}

@Composable
private fun backupSubtitle(backup: BackupMeta): String {
    val context = LocalContext.current
    val date = DateUtils.formatDateTime(
        context,
        backup.createdAtMs,
        DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH,
    )
    val device = backup.deviceName.ifBlank { stringResource(R.string.cloud_backup_unknown_device) }
    return if (backup.groupName.isBlank()) {
        stringResource(R.string.cloud_backup_subtitle, device, date)
    } else {
        stringResource(R.string.cloud_backup_subtitle_group, device, date, backup.groupName)
    }
}

/** Like the other name dialogs on this screen, but the name may be left empty. */
@Composable
private fun BackupNameDialog(onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.cloud_backup_now)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(stringResource(R.string.cloud_backup_name_optional)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(
                enabled = text.length <= BackupRules.MAX_NAME_LENGTH,
                onClick = { onConfirm(text) },
            ) { Text(stringResource(R.string.cloud_backup_create)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cloud_sync_cancel)) } },
    )
}
