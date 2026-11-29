package com.ilieinc.harborlauncher.ui.preferences.destinations

import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.android.launcher3.R
import com.ilieinc.harborlauncher.sync.CloudSyncManager
import com.ilieinc.harborlauncher.sync.core.FormFactor
import com.ilieinc.harborlauncher.ui.preferences.LocalNavController
import com.ilieinc.harborlauncher.ui.preferences.components.controls.ClickablePreference
import com.ilieinc.harborlauncher.ui.preferences.components.layout.PreferenceGroup
import com.ilieinc.harborlauncher.ui.preferences.components.layout.PreferenceLayout
import com.ilieinc.harborlauncher.ui.preferences.components.layout.PreferenceTemplate

/** One sync group: when and from where it last synced, its devices, and rename / leave / delete. */
@Composable
fun CloudSyncGroupPreferences(groupId: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val navController = LocalNavController.current
    val manager = remember { CloudSyncManager.INSTANCE.get(context) }
    val state by manager.ui.collectAsState()
    val account = state.account
    val group = account?.group(groupId)
    val now = rememberNow()

    var renaming by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    var removingDeviceId by rememberSaveable { mutableStateOf<String?>(null) }

    // Deleted (here or on another device), or signed out: there is nothing left to show.
    LaunchedEffect(account != null, group == null) {
        if (account == null || group == null) navController.popBackStack()
    }
    if (group == null) return

    val isCurrent = state.currentGroup?.id == group.id
    val members = account.membersOf(group.id)
    val lastSync = state.groupStatus[group.id]
    val join = rememberJoinGroup(state, manager)

    PreferenceLayout(label = group.name, modifier = modifier) {
        PreferenceGroup {
            ClickablePreference(
                label = stringResource(R.string.cloud_sync_group_last_sync),
                subtitle = if (lastSync != null) {
                    stringResource(
                        R.string.cloud_sync_group_last_sync_value,
                        relativeTime(lastSync.updatedAtMs, now),
                        lastSync.deviceName.ifBlank { stringResource(R.string.cloud_sync_another_device) },
                    )
                } else {
                    stringResource(R.string.cloud_sync_group_nothing_synced)
                },
                onClick = manager::syncNow,
            )
            if (isCurrent) {
                ClickablePreference(
                    label = stringResource(R.string.cloud_sync_group_this_device_in),
                    subtitle = stringResource(R.string.cloud_sync_group_this_device_in_description),
                    onClick = {},
                )
            } else {
                ClickablePreference(
                    label = stringResource(
                        if (state.currentGroup == null) R.string.cloud_sync_join_group else R.string.cloud_sync_move_here,
                        group.name,
                    ),
                    subtitle = stringResource(
                        if (state.currentGroup == null) R.string.cloud_sync_group_join_description else R.string.cloud_sync_group_move_description,
                    ),
                    onClick = { join(group) },
                )
            }
        }

        val kinds = members.map { it.formFactor }.filter { it != FormFactor.UNKNOWN }.toSet()
        PreferenceGroup(
            heading = stringResource(R.string.cloud_sync_group_members_heading),
            description = if (kinds.size > 1) stringResource(R.string.cloud_sync_group_mixed, formFactorList(kinds)) else null,
        ) {
            if (members.isEmpty()) {
                ClickablePreference(label = stringResource(R.string.cloud_sync_group_no_members), onClick = {})
            }
            for (member in members) {
                val self = member.id == state.deviceId
                val lastSeen = if (member.lastSeenMs > 0) relativeTime(member.lastSeenMs, now) else "–"
                PreferenceTemplate(
                    title = { Text(if (self) stringResource(R.string.cloud_sync_group_member_this, member.name) else member.name) },
                    description = {
                        Text(
                            listOfNotNull(
                                stringResource(R.string.cloud_sync_group_member_subtitle, formFactorLabel(member.formFactor), lastSeen),
                                member.model.takeIf { it.isNotBlank() },
                            ).joinToString("\n"),
                        )
                    },
                    startWidget = { Icon(formFactorIcon(member.formFactor), contentDescription = null) },
                    onClick = if (self) null else ({ removingDeviceId = member.id }),
                )
            }
        }

        PreferenceGroup(heading = stringResource(R.string.cloud_sync_group_manage_heading)) {
            ClickablePreference(
                label = stringResource(R.string.cloud_sync_rename_group),
                onClick = { renaming = true },
            )
            if (isCurrent) {
                ClickablePreference(
                    label = stringResource(R.string.cloud_sync_leave_group),
                    subtitle = stringResource(R.string.cloud_sync_leave_group_description),
                    onClick = manager::leaveGroup,
                )
            }
            ClickablePreference(
                label = stringResource(R.string.cloud_sync_delete_group),
                subtitle = stringResource(R.string.cloud_sync_delete_group_description),
                onClick = { deleting = true },
            )
        }
    }

    FirstSyncChoiceDialog(state, manager)

    if (renaming) {
        TextInputDialog(
            title = stringResource(R.string.cloud_sync_rename_group),
            label = stringResource(R.string.cloud_sync_group_name),
            initial = group.name,
            onConfirm = {
                manager.renameGroup(group.id, it)
                renaming = false
            },
            onDismiss = { renaming = false },
        )
    }
    if (deleting) {
        ConfirmDialog(
            title = stringResource(R.string.cloud_sync_delete_group),
            text = stringResource(R.string.cloud_sync_delete_group_confirm, group.name),
            confirmLabel = stringResource(R.string.cloud_sync_delete_group),
            onConfirm = {
                manager.deleteGroup(group.id)
                deleting = false
            },
            onDismiss = { deleting = false },
        )
    }
    removingDeviceId?.let { id ->
        val name = account.device(id)?.name.orEmpty()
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
