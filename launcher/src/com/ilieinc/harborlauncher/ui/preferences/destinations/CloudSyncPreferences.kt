package com.ilieinc.harborlauncher.ui.preferences.destinations

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.android.launcher3.R
import com.ilieinc.harborlauncher.sync.AuthState
import com.ilieinc.harborlauncher.sync.CloudSyncManager
import com.ilieinc.harborlauncher.sync.SyncUiState
import com.ilieinc.harborlauncher.sync.core.GroupAdvice
import com.ilieinc.harborlauncher.sync.core.SyncGroup
import com.ilieinc.harborlauncher.ui.preferences.LocalIsExpandedScreen
import com.ilieinc.harborlauncher.ui.preferences.LocalNavController
import com.ilieinc.harborlauncher.ui.preferences.components.controls.ClickablePreference
import com.ilieinc.harborlauncher.ui.preferences.components.controls.SwitchPreference
import com.ilieinc.harborlauncher.ui.preferences.components.layout.PreferenceGroup
import com.ilieinc.harborlauncher.ui.preferences.components.layout.PreferenceLayout
import com.ilieinc.harborlauncher.ui.preferences.components.layout.PreferenceTemplate
import com.ilieinc.harborlauncher.ui.preferences.navigation.CloudSyncGroupDetail
import com.ilieinc.harborlauncher.ui.preferences.navigation.HarborSetupRoute

/**
 * Settings › Cloud sync. From the top: the status card, choosing a group (only while this device
 * has none), this device, the groups (each opens its own page), the account, cloud backups and the
 * danger zone, and the backup file section that works without an account.
 */
@Composable
fun CloudSyncPreferences(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val manager = remember { CloudSyncManager.INSTANCE.get(context) }
    val state by manager.ui.collectAsState()

    PreferenceLayout(
        label = stringResource(R.string.cloud_sync_label),
        backArrowVisible = !LocalIsExpandedScreen.current,
        modifier = modifier,
    ) {
        CrashLoopNotice()
        SyncStatusCard(state, manager, Modifier.padding(bottom = 8.dp))
        when {
            !state.configured -> Unit

            state.auth is AuthState.SignedIn -> SignedInSection(state, manager)

            else -> PreferenceGroup(
                heading = stringResource(R.string.cloud_sync_sign_in_heading),
                description = stringResource(R.string.cloud_sync_sign_in_description),
            ) {
                SignInPanel(state, manager, Modifier.padding(16.dp))
            }
        }
        // [Harbor] Setup is useful for importing a layout even without an account.
        val navController = LocalNavController.current
        PreferenceGroup {
            ClickablePreference(
                label = stringResource(R.string.cloud_sync_run_setup),
                subtitle = stringResource(R.string.cloud_sync_run_setup_description),
                onClick = { navController.navigate(HarborSetupRoute) },
            )
        }
        LocalBackupSection()
    }

    FirstSyncChoiceDialog(state, manager)
}

@Composable
private fun SignedInSection(state: SyncUiState, manager: CloudSyncManager) {
    val navController = LocalNavController.current
    val signedIn = state.auth as AuthState.SignedIn
    val account = state.account
    val group = state.currentGroup
    val device = state.currentDevice
    val now = rememberNow()

    var renamingDevice by rememberSaveable { mutableStateOf(false) }
    var creatingGroup by rememberSaveable { mutableStateOf(false) }
    var removingDeviceId by rememberSaveable { mutableStateOf<String?>(null) }

    if (state.hasConflictBackup) {
        PreferenceGroup {
            ClickablePreference(
                label = stringResource(R.string.cloud_sync_restore_previous),
                subtitle = stringResource(R.string.cloud_sync_restore_previous_description),
                confirmationText = stringResource(R.string.cloud_sync_restore_previous_confirm),
                onClick = manager::restoreConflictBackup,
            )
        }
    }

    if (account != null && group == null) {
        PreferenceGroup(
            heading = stringResource(R.string.cloud_sync_choose_group_heading),
            description = stringResource(R.string.cloud_sync_choose_group_description),
        ) {
            GroupChoices(state, manager)
        }
    }

    PreferenceGroup(heading = stringResource(R.string.cloud_sync_this_device_heading)) {
        PreferenceTemplate(
            title = { Text(device?.name ?: state.currentDevice?.name.orEmpty()) },
            description = {
                Text(
                    listOfNotNull(formFactorLabel(state.formFactor), device?.model?.takeIf { it.isNotBlank() })
                        .joinToString(" · "),
                )
            },
            startWidget = { Icon(formFactorIcon(state.formFactor), contentDescription = null) },
            onClick = { if (device != null) renamingDevice = true },
        )
        SwitchPreference(
            checked = state.enabled,
            onCheckedChange = manager::setEnabled,
            label = stringResource(R.string.cloud_sync_auto_sync),
            description = stringResource(
                if (group == null) R.string.cloud_sync_auto_sync_no_group else R.string.cloud_sync_auto_sync_description,
            ),
            enabled = group != null,
        )
    }

    if (group != null) WallpaperSyncSection(syncEnabled = state.enabled)

    if (account != null && account.groups.isNotEmpty()) {
        PreferenceGroup(
            heading = stringResource(R.string.cloud_sync_groups_heading),
            description = stringResource(R.string.cloud_sync_groups_description),
        ) {
            val groups = account.groups.sortedWith(compareBy<SyncGroup> { it.id != group?.id }.thenBy { it.name.lowercase() })
            for (g in groups) {
                val summary = groupSummary(account.membersOf(g.id).size, state.groupStatus[g.id]?.updatedAtMs, now)
                PreferenceTemplate(
                    title = { Text(g.name) },
                    description = {
                        Text(if (g.id == group?.id) stringResource(R.string.cloud_sync_group_summary_current, summary) else summary)
                    },
                    startWidget = { Icon(groupIcon(account, g.id), contentDescription = null) },
                    onClick = { navController.navigate(CloudSyncGroupDetail(g.id)) },
                )
            }
            if (group != null) {
                ClickablePreference(
                    label = stringResource(R.string.cloud_sync_create_group),
                    subtitle = stringResource(R.string.cloud_sync_create_group_description),
                    onClick = { creatingGroup = true },
                )
            }
        }
    }

    val unassigned = account?.unassigned().orEmpty().filter { it.id != state.deviceId }.sortedBy { it.name.lowercase() }
    if (unassigned.isNotEmpty()) {
        PreferenceGroup(heading = stringResource(R.string.cloud_sync_unassigned_heading)) {
            for (other in unassigned) {
                PreferenceTemplate(
                    title = { Text(other.name) },
                    description = {
                        val lastSeen = if (other.lastSeenMs > 0) relativeTime(other.lastSeenMs, now) else "–"
                        Text(stringResource(R.string.cloud_sync_group_member_subtitle, formFactorLabel(other.formFactor), lastSeen))
                    },
                    startWidget = { Icon(formFactorIcon(other.formFactor), contentDescription = null) },
                    onClick = { removingDeviceId = other.id },
                )
            }
        }
    }

    PreferenceGroup(heading = stringResource(R.string.cloud_sync_account_heading)) {
        ClickablePreference(
            label = signedIn.email ?: signedIn.displayName ?: signedIn.uid,
            subtitle = signedIn.displayName?.takeIf { signedIn.email != null },
            onClick = {},
        )
        ClickablePreference(
            label = stringResource(R.string.cloud_sync_sign_out),
            onClick = manager::signOut,
        )
    }

    CloudBackupSection(state, manager)

    PreferenceGroup(heading = stringResource(R.string.cloud_sync_danger_heading)) {
        ClickablePreference(
            label = stringResource(R.string.cloud_sync_delete_data),
            confirmationText = stringResource(R.string.cloud_sync_delete_data_confirm),
            onClick = manager::deleteCloudData,
        )
        // [Harbor] Account deletion, which Google Play requires for apps with accounts.
        ClickablePreference(
            label = stringResource(R.string.cloud_sync_delete_account),
            confirmationText = stringResource(R.string.cloud_sync_delete_account_confirm),
            onClick = manager::deleteAccount,
        )
    }

    // ---- dialogs

    if (renamingDevice) {
        TextInputDialog(
            title = stringResource(R.string.cloud_sync_device_name),
            initial = device?.name.orEmpty(),
            onConfirm = {
                manager.renameThisDevice(it)
                renamingDevice = false
            },
            onDismiss = { renamingDevice = false },
        )
    }
    if (creatingGroup) {
        TextInputDialog(
            title = stringResource(R.string.cloud_sync_create_group),
            label = stringResource(R.string.cloud_sync_group_name),
            initial = account?.let { GroupAdvice.suggestName(it, state.formFactor) }.orEmpty(),
            onConfirm = {
                manager.createGroup(it)
                creatingGroup = false
            },
            onDismiss = { creatingGroup = false },
        )
    }
    removingDeviceId?.let { id ->
        val name = account?.device(id)?.name.orEmpty()
        ConfirmDialog(
            title = stringResource(R.string.cloud_sync_remove_device),
            text = stringResource(R.string.cloud_sync_remove_device_confirm, name),
            confirmLabel = stringResource(R.string.cloud_sync_remove),
            onConfirm = {
                manager.removeDevice(id)
                removingDeviceId = null
            },
            onDismiss = { removingDeviceId = null },
        )
    }
}
