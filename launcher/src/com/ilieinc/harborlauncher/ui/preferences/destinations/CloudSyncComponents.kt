package com.ilieinc.harborlauncher.ui.preferences.destinations

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.text.format.DateUtils
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.DevicesFold
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.SyncProblem
import androidx.compose.material.icons.rounded.TabletAndroid
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.android.launcher3.R
import com.ilieinc.harborlauncher.sync.AuthManager
import com.ilieinc.harborlauncher.sync.CloudSyncManager
import com.ilieinc.harborlauncher.sync.SyncUiState
import com.ilieinc.harborlauncher.sync.core.AccountState
import com.ilieinc.harborlauncher.sync.core.FormFactor
import com.ilieinc.harborlauncher.sync.core.GroupAdvice
import com.ilieinc.harborlauncher.sync.core.SyncGroup
import com.ilieinc.harborlauncher.sync.core.SyncStatus
import com.ilieinc.harborlauncher.ui.preferences.components.controls.ClickablePreference
import com.ilieinc.harborlauncher.ui.preferences.components.layout.PreferenceTemplate
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Pieces shared by the Cloud sync screen, the group page and the first-run setup.

// ---------------------------------------------------------------------------------------------- time

/** The current time, refreshed every 30 seconds so "synced 2 min ago" stays true while the screen is open. */
@Composable
internal fun rememberNow(): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            now = System.currentTimeMillis()
        }
    }
    return now
}

@Composable
internal fun relativeTime(timeMs: Long, now: Long): String = if (now - timeMs < DateUtils.MINUTE_IN_MILLIS) {
    stringResource(R.string.cloud_sync_just_now)
} else {
    DateUtils.getRelativeTimeSpanString(timeMs, now, DateUtils.MINUTE_IN_MILLIS).toString()
}

// ---------------------------------------------------------------------------------------------- form factors

@Composable
internal fun formFactorLabel(formFactor: FormFactor): String = stringResource(
    when (formFactor) {
        FormFactor.PHONE -> R.string.cloud_sync_form_factor_phone
        FormFactor.FOLDABLE -> R.string.cloud_sync_form_factor_foldable
        FormFactor.TABLET -> R.string.cloud_sync_form_factor_tablet
        FormFactor.TV -> R.string.cloud_sync_form_factor_tv
        FormFactor.UNKNOWN -> R.string.cloud_sync_form_factor_unknown
    },
)

@Composable
private fun formFactorPlural(formFactor: FormFactor): String = when (formFactor) {
    FormFactor.PHONE -> stringResource(R.string.cloud_sync_form_factor_phones)
    FormFactor.FOLDABLE -> stringResource(R.string.cloud_sync_form_factor_foldables)
    FormFactor.TABLET -> stringResource(R.string.cloud_sync_form_factor_tablets)
    FormFactor.TV -> stringResource(R.string.cloud_sync_form_factor_tvs)
    FormFactor.UNKNOWN -> ""
}

/** "phones", "phones and foldables", ... */
@Composable
internal fun formFactorList(formFactors: Collection<FormFactor>): String {
    val names = formFactors.filter { it != FormFactor.UNKNOWN }.sortedBy { it.ordinal }.map { formFactorPlural(it) }
    return when (names.size) {
        0 -> ""
        1 -> names[0]
        else -> stringResource(R.string.cloud_sync_and, names.dropLast(1).joinToString(", "), names.last())
    }
}

internal fun formFactorIcon(formFactor: FormFactor): ImageVector = when (formFactor) {
    FormFactor.PHONE -> Icons.Rounded.Smartphone
    FormFactor.FOLDABLE -> Icons.Rounded.DevicesFold
    FormFactor.TABLET -> Icons.Rounded.TabletAndroid
    FormFactor.TV -> Icons.Rounded.Tv
    FormFactor.UNKNOWN -> Icons.Rounded.Devices
}

// ---------------------------------------------------------------------------------------------- status header

/**
 * The card at the top of the Cloud sync screen: one icon, one line of status and at most two
 * actions, like the backup status on a Pixel.
 */
@Composable
internal fun SyncStatusCard(state: SyncUiState, manager: CloudSyncManager, modifier: Modifier = Modifier) {
    val now = rememberNow()
    val status = state.status
    val group = state.currentGroup
    val error = status == SyncStatus.ERROR

    val icon = when (status) {
        SyncStatus.UP_TO_DATE -> Icons.Rounded.CloudDone
        SyncStatus.SYNCING, SyncStatus.LOADING -> Icons.Rounded.CloudSync
        SyncStatus.UPDATE_READY, SyncStatus.NEEDS_CHOICE -> Icons.Rounded.CloudDownload
        SyncStatus.ERROR -> Icons.Rounded.SyncProblem
        SyncStatus.PAUSED -> Icons.Rounded.PauseCircle
        SyncStatus.NO_GROUP -> Icons.Rounded.Groups
        SyncStatus.NOT_SYNCED_YET -> Icons.Rounded.CloudQueue
        SyncStatus.SIGNED_OUT, SyncStatus.NOT_CONFIGURED -> Icons.Rounded.CloudOff
    }
    val title = stringResource(
        when (status) {
            SyncStatus.UP_TO_DATE -> R.string.cloud_sync_status_up_to_date
            SyncStatus.SYNCING -> R.string.cloud_sync_status_syncing
            SyncStatus.LOADING -> R.string.cloud_sync_status_loading
            SyncStatus.UPDATE_READY -> R.string.cloud_sync_status_update_ready
            SyncStatus.NEEDS_CHOICE -> R.string.cloud_sync_status_choice
            SyncStatus.ERROR -> R.string.cloud_sync_status_error
            SyncStatus.PAUSED -> R.string.cloud_sync_status_paused
            SyncStatus.NO_GROUP -> R.string.cloud_sync_status_no_group
            SyncStatus.NOT_SYNCED_YET -> R.string.cloud_sync_status_ready
            SyncStatus.SIGNED_OUT -> R.string.cloud_sync_status_signed_out
            SyncStatus.NOT_CONFIGURED -> R.string.cloud_sync_not_configured_title
        },
    )
    val groupLine = group?.let {
        if (state.lastSyncedAtMs > 0) {
            stringResource(R.string.cloud_sync_status_group_synced, it.name, relativeTime(state.lastSyncedAtMs, now))
        } else {
            stringResource(R.string.cloud_sync_status_group_not_synced, it.name)
        }
    }
    val body: String? = when (status) {
        SyncStatus.UP_TO_DATE, SyncStatus.SYNCING, SyncStatus.NOT_SYNCED_YET ->
            listOfNotNull(groupLine, stringResource(R.string.cloud_sync_status_auto)).joinToString("\n")

        SyncStatus.UPDATE_READY -> stringResource(
            R.string.cloud_sync_status_update_from,
            state.pendingRemote?.deviceName?.ifBlank { null } ?: stringResource(R.string.cloud_sync_another_device),
        )

        SyncStatus.NEEDS_CHOICE -> stringResource(R.string.cloud_sync_status_choice_body, group?.name.orEmpty())

        SyncStatus.ERROR -> state.message

        SyncStatus.PAUSED -> stringResource(R.string.cloud_sync_status_paused_body, group?.name.orEmpty())

        SyncStatus.NO_GROUP -> stringResource(R.string.cloud_sync_status_no_group_body)

        SyncStatus.SIGNED_OUT -> stringResource(R.string.cloud_sync_status_signed_out_body)

        SyncStatus.NOT_CONFIGURED -> stringResource(R.string.cloud_sync_not_configured_body)

        SyncStatus.LOADING -> null
    }
    // A notice that is not an error (e.g. "Backup saved.") still deserves a line.
    val notice = state.message?.takeIf { !error }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        shape = MaterialTheme.shapes.extraLarge,
        color = if (error) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    icon,
                    contentDescription = null,
                    modifier = Modifier.size(36.dp),
                    tint = if (error) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleLarge)
                    body?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (error) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                    notice?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                if (state.message != null) {
                    TextButton(onClick = manager::dismissMessage) { Text(stringResource(R.string.cloud_sync_dismiss_short)) }
                }
                when (status) {
                    SyncStatus.UP_TO_DATE, SyncStatus.NOT_SYNCED_YET -> FilledTonalButton(onClick = manager::syncNow) {
                        Text(stringResource(R.string.cloud_sync_sync_now))
                    }

                    SyncStatus.ERROR -> if (state.account != null) {
                        FilledTonalButton(onClick = manager::syncNow) { Text(stringResource(R.string.cloud_sync_try_again)) }
                    }

                    SyncStatus.UPDATE_READY -> FilledTonalButton(onClick = manager::syncNow) {
                        Text(stringResource(R.string.cloud_sync_apply_now))
                    }

                    SyncStatus.PAUSED -> FilledTonalButton(onClick = { manager.setEnabled(true) }) {
                        Text(stringResource(R.string.cloud_sync_turn_on))
                    }

                    else -> Unit
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------- sign in

/** Google first; email and password behind "Other ways to sign in". */
@Composable
internal fun SignInPanel(state: SyncUiState, manager: CloudSyncManager, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var email by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var info by rememberSaveable { mutableStateOf<String?>(null) }
    var working by rememberSaveable { mutableStateOf(false) }
    var showEmail by rememberSaveable { mutableStateOf(!state.googleSignInAvailable) }
    val resetSentText = stringResource(R.string.cloud_sync_reset_sent)

    fun run(action: suspend () -> Result<Unit>, onSuccess: () -> Unit = {}) {
        scope.launch {
            working = true
            error = null
            info = null
            action().onSuccess { onSuccess() }.onFailure { error = AuthManager.describe(it) }
            working = false
        }
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (state.googleSignInAvailable) {
            Button(
                enabled = !working,
                onClick = {
                    val activity = context.findActivity() ?: return@Button
                    run({ manager.auth.signInWithGoogle(activity) })
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.cloud_sync_google)) }
        } else {
            Text(
                stringResource(R.string.cloud_sync_google_unavailable),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (state.googleSignInAvailable && !showEmail) {
            TextButton(onClick = { showEmail = true }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.cloud_sync_other_sign_in))
            }
        }
        AnimatedVisibility(visible = showEmail) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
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
            }
        }
        (error ?: info)?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodyMedium,
                color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------- choosing a group

/**
 * Joins [group], first warning when its members are another kind of device than this one. Returns
 * the function to call; the warning dialog is part of the composition that called this.
 */
@Composable
internal fun rememberJoinGroup(state: SyncUiState, manager: CloudSyncManager): (SyncGroup) -> Unit {
    var warnGroupId by rememberSaveable { mutableStateOf<String?>(null) }
    val account = state.account
    warnGroupId?.let { id ->
        val target = account?.group(id)
        if (target == null) {
            warnGroupId = null
        } else {
            val mismatch = GroupAdvice.mismatchedFormFactors(account, id, state.deviceId, state.formFactor)
            val suggested = GroupAdvice.suggestName(account, state.formFactor)
            AlertDialog(
                onDismissRequest = { warnGroupId = null },
                title = { Text(stringResource(R.string.cloud_sync_mismatch_title)) },
                text = {
                    Text(
                        stringResource(
                            R.string.cloud_sync_mismatch_body,
                            formFactorLabel(state.formFactor).lowercase(),
                            target.name,
                            formFactorList(mismatch),
                        ),
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        manager.joinGroup(id)
                        warnGroupId = null
                    }) { Text(stringResource(R.string.cloud_sync_mismatch_join)) }
                },
                dismissButton = {
                    TextButton(onClick = {
                        manager.createGroup(suggested)
                        warnGroupId = null
                    }) { Text(stringResource(R.string.cloud_sync_mismatch_create, suggested)) }
                },
            )
        }
    }
    return { group ->
        val mismatch = account?.let { GroupAdvice.mismatchedFormFactors(it, group.id, state.deviceId, state.formFactor) }.orEmpty()
        if (mismatch.isEmpty()) manager.joinGroup(group.id) else warnGroupId = group.id
    }
}

/**
 * The rows for a device that is in no group: join one of the existing groups (the best match for
 * this kind of device first) or create a new one with a suggested name.
 */
@Composable
internal fun GroupChoices(state: SyncUiState, manager: CloudSyncManager) {
    val account = state.account ?: return
    val now = rememberNow()
    val join = rememberJoinGroup(state, manager)
    var creating by rememberSaveable { mutableStateOf(false) }
    val recommended = GroupAdvice.bestGroupFor(account, state.deviceId, state.formFactor)
    val suggested = GroupAdvice.suggestName(account, state.formFactor)
    val groups = account.groups.sortedWith(compareBy<SyncGroup> { it.id != recommended?.id }.thenBy { it.name.lowercase() })

    for (group in groups) {
        val members = account.membersOf(group.id).filter { it.id != state.deviceId }
        val summary = groupSummary(members.size, state.groupStatus[group.id]?.updatedAtMs, now)
        val subtitle = if (group.id == recommended?.id) {
            summary + "\n" + stringResource(R.string.cloud_sync_recommended, formFactorLabel(state.formFactor).lowercase())
        } else {
            summary
        }
        PreferenceTemplate(
            title = { Text(stringResource(R.string.cloud_sync_join_group, group.name)) },
            description = { Text(subtitle) },
            startWidget = { Icon(groupIcon(account, group.id), contentDescription = null) },
            onClick = { join(group) },
        )
    }
    ClickablePreference(
        label = stringResource(R.string.cloud_sync_create_new_group),
        subtitle = stringResource(R.string.cloud_sync_create_new_group_description, suggested),
        onClick = { creating = true },
    )
    if (creating) {
        TextInputDialog(
            title = stringResource(R.string.cloud_sync_create_group),
            label = stringResource(R.string.cloud_sync_group_name),
            initial = suggested,
            onConfirm = {
                manager.createGroup(it)
                creating = false
            },
            onDismiss = { creating = false },
        )
    }
}

/** "2 devices · synced 5 minutes ago" */
@Composable
internal fun groupSummary(deviceCount: Int, lastSyncMs: Long?, now: Long): String {
    val devices = pluralStringResource(R.plurals.cloud_sync_device_count, deviceCount, deviceCount)
    val synced = if (lastSyncMs != null && lastSyncMs > 0) {
        stringResource(R.string.cloud_sync_group_synced, relativeTime(lastSyncMs, now))
    } else {
        stringResource(R.string.cloud_sync_group_never_synced)
    }
    return stringResource(R.string.cloud_sync_group_devices_synced, devices, synced)
}

/** The icon of the kind of device a group holds, or a generic one when it is mixed or empty. */
internal fun groupIcon(account: AccountState, groupId: String): ImageVector {
    val kinds = account.membersOf(groupId).map { it.formFactor }.filter { it != FormFactor.UNKNOWN }.toSet()
    return if (kinds.size == 1) formFactorIcon(kinds.first()) else Icons.Rounded.Devices
}

// ---------------------------------------------------------------------------------------------- dialogs

/** The first-sync question, as a dialog that cannot be dismissed: sync waits for an answer, and either is safe. */
@Composable
internal fun FirstSyncChoiceDialog(state: SyncUiState, manager: CloudSyncManager) {
    val choice = state.pendingChoice ?: return
    AlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(R.string.cloud_sync_choice_title, choice.groupName)) },
        text = {
            Text(
                stringResource(
                    R.string.cloud_sync_choice_body,
                    choice.remote.deviceName.ifBlank { stringResource(R.string.cloud_sync_another_device) },
                ),
            )
        },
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

@Composable
internal fun TextInputDialog(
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
internal fun ConfirmDialog(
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

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
