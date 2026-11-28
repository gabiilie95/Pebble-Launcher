package app.lawnchair.ui.preferences.destinations

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.lawnchair.sync.AuthManager
import app.lawnchair.sync.AuthState
import app.lawnchair.sync.CloudSyncManager
import app.lawnchair.sync.OAuthSignIn
import app.lawnchair.sync.PendingLink
import app.lawnchair.sync.SyncUiState
import app.lawnchair.sync.core.DeviceRecord
import app.lawnchair.sync.core.SyncGroup
import app.lawnchair.ui.preferences.LocalIsExpandedScreen
import app.lawnchair.ui.preferences.components.controls.ClickablePreference
import app.lawnchair.ui.preferences.components.controls.SwitchPreference
import app.lawnchair.ui.preferences.components.layout.PreferenceGroup
import app.lawnchair.ui.preferences.components.layout.PreferenceLayout
import com.android.launcher3.R
import kotlinx.coroutines.launch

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
        when {
            !state.configured -> NotConfiguredSection()
            state.auth is AuthState.SignedIn -> SignedInSection(state, manager)
            else -> SignInSection(state, manager)
        }
    }

    state.pendingChoice?.let { choice ->
        // Not dismissable by tapping outside: sync waits for an answer, and either answer is safe.
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.cloud_sync_choice_title, choice.groupName)) },
            text = { Text(stringResource(R.string.cloud_sync_choice_body, choice.remote.deviceName.ifBlank { "another device" })) },
            confirmButton = {
                TextButton(onClick = { manager.resolveChoice(useCloud = true) }) {
                    Text(stringResource(R.string.cloud_sync_choice_use_cloud))
                }
            },
            dismissButton = {
                TextButton(onClick = { manager.resolveChoice(useCloud = false) }) {
                    Text(stringResource(R.string.cloud_sync_choice_keep))
                }
            },
        )
    }
}

// ---------------------------------------------------------------------------------------------- not set up

@Composable
private fun NotConfiguredSection() {
    PreferenceGroup {
        ClickablePreference(
            label = stringResource(R.string.cloud_sync_not_configured_title),
            subtitle = stringResource(R.string.cloud_sync_not_configured_body),
            onClick = {},
        )
    }
}

// ---------------------------------------------------------------------------------------------- signed out

@Composable
private fun SignInSection(state: SyncUiState, manager: CloudSyncManager) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var email by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var info by rememberSaveable { mutableStateOf<String?>(null) }
    var working by rememberSaveable { mutableStateOf(false) }
    val resetSentText = stringResource(R.string.cloud_sync_reset_sent)
    val pendingLink by manager.auth.pendingLink.collectAsState()

    // After a "this email already has an account" failure, prefill the email so signing in the old way is quick.
    LaunchedEffect(pendingLink) {
        pendingLink?.email?.let { if (email.isBlank()) email = it }
    }

    fun run(action: suspend () -> Result<Unit>, onSuccess: () -> Unit = {}) {
        scope.launch {
            working = true
            error = null
            info = null
            action().onSuccess { onSuccess() }.onFailure { error = AuthManager.describe(it) }
            working = false
        }
    }

    PreferenceGroup(
        heading = stringResource(R.string.cloud_sync_sign_in_heading),
        description = stringResource(R.string.cloud_sync_sign_in_description),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            pendingLink?.let { link ->
                Text(
                    text = if (link.email != null) {
                        stringResource(R.string.cloud_sync_link_needed, link.email, link.provider.label)
                    } else {
                        stringResource(R.string.cloud_sync_link_needed_no_email, link.provider.label)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                TextButton(onClick = manager.auth::dismissPendingLink) {
                    Text(stringResource(R.string.cloud_sync_link_cancel, link.provider.label))
                }
            }
            OutlinedTextField(
                value = email,
                onValueChange = { email = it },
                label = { Text(stringResource(R.string.cloud_sync_email)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text(stringResource(R.string.cloud_sync_password)) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )
            (error ?: info)?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = !working && email.isNotBlank() && password.isNotEmpty(),
                    onClick = { run({ manager.auth.signInWithEmail(email, password) }) },
                ) { Text(stringResource(R.string.cloud_sync_sign_in)) }
                OutlinedButton(
                    enabled = !working && email.isNotBlank() && password.isNotEmpty(),
                    onClick = { run({ manager.auth.createAccount(email, password) }) },
                ) { Text(stringResource(R.string.cloud_sync_create_account)) }
            }
            TextButton(
                enabled = !working && email.isNotBlank(),
                onClick = { run({ manager.auth.sendPasswordReset(email) }, onSuccess = { info = resetSentText }) },
            ) { Text(stringResource(R.string.cloud_sync_forgot_password)) }
            if (state.googleSignInAvailable) {
                OutlinedButton(
                    enabled = !working,
                    onClick = {
                        val activity = context.findActivity() ?: return@OutlinedButton
                        run({ manager.auth.signInWithGoogle(activity) })
                    },
                ) { Text(stringResource(R.string.cloud_sync_google)) }
            }
            for (provider in OAuthSignIn.entries) {
                OutlinedButton(
                    enabled = !working,
                    onClick = {
                        val activity = context.findActivity() ?: return@OutlinedButton
                        run({ manager.auth.signInWithProvider(activity, provider) })
                    },
                ) { Text(stringResource(R.string.cloud_sync_continue_with, provider.label)) }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------- signed in

@Composable
private fun SignedInSection(state: SyncUiState, manager: CloudSyncManager) {
    val signedIn = state.auth as AuthState.SignedIn
    val account = state.account
    val group = state.currentGroup
    val device = state.currentDevice

    var renamingDevice by rememberSaveable { mutableStateOf(false) }
    var creatingGroup by rememberSaveable { mutableStateOf(false) }
    var openGroupId by rememberSaveable { mutableStateOf<String?>(null) }
    var removingDeviceId by rememberSaveable { mutableStateOf<String?>(null) }
    var renamingGroupId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingGroupId by rememberSaveable { mutableStateOf<String?>(null) }
    val pendingLink by manager.auth.pendingLink.collectAsState()

    PreferenceGroup(heading = stringResource(R.string.cloud_sync_account_heading)) {
        ClickablePreference(
            label = signedIn.email ?: signedIn.displayName ?: signedIn.uid,
            subtitle = stringResource(R.string.cloud_sync_signed_in_as, signedIn.displayName ?: signedIn.email ?: ""),
            onClick = {},
        )
        ClickablePreference(
            label = stringResource(R.string.cloud_sync_sign_out),
            onClick = manager::signOut,
        )
    }

    PreferenceGroup {
        SwitchPreference(
            checked = state.enabled,
            onCheckedChange = manager::setEnabled,
            label = stringResource(R.string.cloud_sync_sync_this_device),
            description = stringResource(R.string.cloud_sync_sync_this_device_description),
            enabled = group != null,
        )
        ClickablePreference(
            label = stringResource(R.string.cloud_sync_sync_now),
            subtitle = syncStatusText(state),
            onClick = manager::syncNow,
        )
        state.pendingRemote?.let { remote ->
            ClickablePreference(
                label = stringResource(R.string.cloud_sync_update_ready, remote.deviceName.ifBlank { "another device" }),
                subtitle = stringResource(R.string.cloud_sync_update_ready_description),
                onClick = manager::syncNow,
            )
        }
        state.message?.let { message ->
            ClickablePreference(
                label = message,
                subtitle = stringResource(R.string.cloud_sync_dismiss),
                onClick = manager::dismissMessage,
            )
        }
        if (state.hasConflictBackup) {
            ClickablePreference(
                label = stringResource(R.string.cloud_sync_restore_previous),
                subtitle = stringResource(R.string.cloud_sync_restore_previous_description),
                confirmationText = stringResource(R.string.cloud_sync_restore_previous_confirm),
                onClick = manager::restoreConflictBackup,
            )
        }
    }

    PreferenceGroup(heading = stringResource(R.string.cloud_sync_this_device_heading)) {
        ClickablePreference(
            label = device?.name ?: "",
            subtitle = device?.model?.takeIf { it.isNotBlank() },
            onClick = { renamingDevice = true },
        )
    }

    PreferenceGroup(
        heading = stringResource(R.string.cloud_sync_groups_heading),
        description = stringResource(
            if (group == null) R.string.cloud_sync_no_group else R.string.cloud_sync_groups_description,
        ),
    ) {
        for (g in account?.groups.orEmpty().sortedBy { it.name.lowercase() }) {
            val members = account?.membersOf(g.id).orEmpty()
            val names = members.joinToString { it.name }.ifBlank { stringResource(R.string.cloud_sync_members_none) }
            ClickablePreference(
                label = g.name,
                subtitle = if (g.id == group?.id) stringResource(R.string.cloud_sync_group_this_device, names) else names,
                onClick = { openGroupId = g.id },
            )
        }
        ClickablePreference(
            label = stringResource(R.string.cloud_sync_create_group),
            subtitle = stringResource(R.string.cloud_sync_create_group_description),
            onClick = { creatingGroup = true },
        )
        if (group != null) {
            ClickablePreference(
                label = stringResource(R.string.cloud_sync_leave_group),
                onClick = manager::leaveGroup,
            )
        }
    }

    val others = account?.devices.orEmpty().filter { it.id != state.deviceId }.sortedBy { it.name.lowercase() }
    if (others.isNotEmpty()) {
        PreferenceGroup(heading = stringResource(R.string.cloud_sync_other_devices_heading)) {
            for (other in others) {
                ClickablePreference(
                    label = other.name,
                    subtitle = deviceSubtitle(other, account?.groupOf(other.id)),
                    onClick = { removingDeviceId = other.id },
                )
            }
        }
    }

    PreferenceGroup(heading = stringResource(R.string.cloud_sync_danger_heading)) {
        ClickablePreference(
            label = stringResource(R.string.cloud_sync_delete_data),
            confirmationText = stringResource(R.string.cloud_sync_delete_data_confirm),
            onClick = manager::deleteCloudData,
        )
    }

    // ---- dialogs

    pendingLink?.let { link ->
        LinkAccountDialog(link, accountName = signedIn.email ?: signedIn.displayName ?: signedIn.uid, manager = manager)
    }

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
            initial = "",
            onConfirm = {
                manager.createGroup(it)
                creatingGroup = false
            },
            onDismiss = { creatingGroup = false },
        )
    }
    openGroupId?.let { id ->
        val target = account?.group(id)
        if (target == null) {
            openGroupId = null
        } else {
            GroupActionsDialog(
                group = target,
                isCurrent = target.id == group?.id,
                onMoveHere = {
                    manager.joinGroup(target.id)
                    openGroupId = null
                },
                onRename = {
                    renamingGroupId = target.id
                    openGroupId = null
                },
                onDelete = {
                    deletingGroupId = target.id
                    openGroupId = null
                },
                onDismiss = { openGroupId = null },
            )
        }
    }
    renamingGroupId?.let { id ->
        TextInputDialog(
            title = stringResource(R.string.cloud_sync_rename),
            label = stringResource(R.string.cloud_sync_group_name),
            initial = account?.group(id)?.name.orEmpty(),
            onConfirm = {
                manager.renameGroup(id, it)
                renamingGroupId = null
            },
            onDismiss = { renamingGroupId = null },
        )
    }
    deletingGroupId?.let { id ->
        val name = account?.group(id)?.name.orEmpty()
        ConfirmDialog(
            title = stringResource(R.string.cloud_sync_delete_group),
            text = stringResource(R.string.cloud_sync_delete_group_confirm, name),
            confirmLabel = stringResource(R.string.cloud_sync_delete_group),
            onConfirm = {
                manager.deleteGroup(id)
                deletingGroupId = null
            },
            onDismiss = { deletingGroupId = null },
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

// ---------------------------------------------------------------------------------------------- pieces

@Composable
private fun syncStatusText(state: SyncUiState): String = when {
    state.busy -> stringResource(R.string.cloud_sync_syncing)

    state.lastSyncedAtMs == 0L -> stringResource(R.string.cloud_sync_never_synced)

    else -> stringResource(
        R.string.cloud_sync_last_synced,
        DateUtils.getRelativeTimeSpanString(state.lastSyncedAtMs, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS),
    )
}

@Composable
private fun deviceSubtitle(device: DeviceRecord, group: SyncGroup?): String {
    val groupName = group?.name ?: stringResource(R.string.cloud_sync_no_group_short)
    val lastSeen = if (device.lastSeenMs > 0) {
        DateUtils.getRelativeTimeSpanString(device.lastSeenMs, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
    } else {
        "–"
    }
    return "$groupName\n" + stringResource(R.string.cloud_sync_device_subtitle, device.model.ifBlank { "–" }, lastSeen)
}

/** Offers to add the provider whose sign-in hit an existing account to the account the user is now in. */
@Composable
private fun LinkAccountDialog(link: PendingLink, accountName: String, manager: CloudSyncManager) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!working) manager.auth.dismissPendingLink() },
        title = { Text(stringResource(R.string.cloud_sync_link_title, link.provider.label)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.cloud_sync_link_body, link.provider.label, accountName))
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !working,
                onClick = {
                    val activity = context.findActivity() ?: return@TextButton
                    scope.launch {
                        working = true
                        error = null
                        manager.auth.linkPending(activity).onFailure { error = AuthManager.describe(it) }
                        working = false
                    }
                },
            ) { Text(stringResource(R.string.cloud_sync_link)) }
        },
        dismissButton = {
            TextButton(enabled = !working, onClick = manager.auth::dismissPendingLink) {
                Text(stringResource(R.string.cloud_sync_not_now))
            }
        },
    )
}

@Composable
private fun TextInputDialog(
    title: String,
    initial: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    label: String? = null,
) {
    var text by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = label?.let { { Text(it) } },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(enabled = text.isNotBlank(), onClick = { onConfirm(text) }) {
                Text(stringResource(R.string.cloud_sync_save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cloud_sync_cancel)) } },
    )
}

@Composable
private fun ConfirmDialog(
    title: String,
    text: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirmLabel) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cloud_sync_cancel)) } },
    )
}

@Composable
private fun GroupActionsDialog(
    group: SyncGroup,
    isCurrent: Boolean,
    onMoveHere: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(group.name) },
        text = {
            Column {
                if (!isCurrent) {
                    TextButton(onClick = onMoveHere) { Text(stringResource(R.string.cloud_sync_move_here)) }
                }
                TextButton(onClick = onRename) { Text(stringResource(R.string.cloud_sync_rename)) }
                TextButton(onClick = onDelete) { Text(stringResource(R.string.cloud_sync_delete_group)) }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cloud_sync_cancel)) } },
    )
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
