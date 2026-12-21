package com.ilieinc.harborlauncher.onboarding

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.Collections
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.android.launcher3.R
import com.ilieinc.harborlauncher.layoutimport.onboarding.LayoutImportWelcomeStep
import com.ilieinc.harborlauncher.onboarding.core.SetupStep as Step
import com.ilieinc.harborlauncher.sync.CloudSyncManager
import com.ilieinc.harborlauncher.sync.SyncUiState
import com.ilieinc.harborlauncher.sync.core.SyncStatus
import com.ilieinc.harborlauncher.ui.preferences.LocalNavController
import com.ilieinc.harborlauncher.ui.preferences.destinations.GroupChoices
import com.ilieinc.harborlauncher.ui.preferences.destinations.SignInPanel
import com.ilieinc.harborlauncher.ui.preferences.destinations.findActivity
import com.ilieinc.harborlauncher.ui.preferences.destinations.formFactorIcon
import com.ilieinc.harborlauncher.ui.preferences.destinations.formFactorLabel
import com.ilieinc.harborlauncher.ui.preferences.navigation.HarborSetupRoute
import com.ilieinc.harborlauncher.ui.preferences.navigation.LayoutImport
import com.ilieinc.harborlauncher.util.BackHandler

/** [Harbor] A local layout, an import and cloud setup are independent starting points. */
@Composable
fun HarborSetupScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val navController = LocalNavController.current
    val manager = remember { CloudSyncManager.INSTANCE.get(context) }
    val state by manager.ui.collectAsState()

    // Reopened by the launcher after the home app step sent the person to the home screen: continue there.
    val resumeStep = remember {
        HarborSetup.takeResumeStep(context)?.let { name -> Step.entries.firstOrNull { it.name == name } }
    }
    var stepName by rememberSaveable { mutableStateOf((resumeStep ?: Step.WELCOME).name) }
    var history by rememberSaveable {
        mutableStateOf(if (resumeStep != null && resumeStep != Step.WELCOME) listOf(Step.WELCOME.name) else listOf())
    }
    val step = Step.valueOf(stepName)
    val isDefaultHome by rememberIsDefaultHome()
    // Back in setup with the answer: the launcher has nothing to reopen. When the system's home app settings
    // opened instead of the dialog, choosing Harbor there goes to the home screen, so the launcher still may.
    val requestDefaultHome = rememberSetDefaultHome(onResult = { _, openedSettings ->
        if (!openedSettings) HarborSetup.clearReturn(context)
    })
    val setDefaultHome = {
        HarborSetup.expectReturn(context, Step.DEFAULT_HOME.name)
        requestDefaultHome()
    }

    fun go(next: Step) {
        if (step.name != stepName || next == step) return
        // Setup is on screen and moving on, so the launcher must not reopen it.
        HarborSetup.clearReturn(context)
        history = history + step.name
        stepName = next.name
    }

    fun close() {
        HarborSetup.markDone(context)
        HarborSetup.clearReturn(context)
        if (navController.previousBackStackEntry == null) context.findActivity()?.finish() else navController.popBackStack()
    }

    fun back() {
        HarborSetup.clearReturn(context)
        val previous = history.indexOfLast {
            Step.valueOf(it).canRevisit(isDefaultHome, state.signedIn, state.currentGroup != null)
        }
        if (previous < 0) return close()
        stepName = history[previous]
        history = history.take(previous)
    }

    BackHandler { back() }
    LaunchedEffect(step, isDefaultHome, state.signedIn, state.currentGroup?.id) {
        when {
            step == Step.DEFAULT_HOME && isDefaultHome -> go(Step.CHOOSE)
            step == Step.SIGN_IN && state.signedIn -> go(Step.syncEntry(state.signedIn, state.currentGroup != null))
            step == Step.GROUP && state.currentGroup != null -> go(Step.LAYOUT)
        }
    }

    Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxSize().systemBarsPadding().imePadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(
                Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (step != Step.WELCOME) {
                    IconButton(onClick = ::back) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.harbor_setup_back))
                    }
                }
                Row(Modifier.weight(1f).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Step.entries.map { it.stage }.distinct().filter { it != Step.DEFAULT_HOME.stage || !isDefaultHome }.forEach { stage ->
                        val color = if (stage <= step.stage) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
                        Box(Modifier.weight(1f).height(5.dp).background(color, RoundedCornerShape(8.dp)))
                    }
                }
                if (step != Step.DONE) TextButton(onClick = ::close) { Text(stringResource(R.string.harbor_setup_skip)) }
            }
            AnimatedContent(targetState = step, label = "setup step", modifier = Modifier.weight(1f)) { current ->
                when (current) {
                    Step.WELCOME -> SetupPage(
                        image = {
                            Box(
                                Modifier.fillMaxWidth().height(184.dp).background(
                                    Brush.linearGradient(listOf(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.tertiaryContainer)),
                                    RoundedCornerShape(36.dp),
                                ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Image(painterResource(R.drawable.ic_launcher_home_comp), null, Modifier.size(108.dp).clip(RoundedCornerShape(32.dp)))
                            }
                        },
                        title = stringResource(R.string.harbor_setup_welcome_title),
                        body = stringResource(R.string.harbor_setup_welcome_body),
                        primary = stringResource(R.string.harbor_setup_get_started) to { go(if (isDefaultHome) Step.CHOOSE else Step.DEFAULT_HOME) },
                    ) {
                        SetupTip(Icons.Rounded.Apps, stringResource(R.string.harbor_setup_apps_tip))
                        SetupTip(Icons.Rounded.Search, stringResource(R.string.harbor_setup_search_tip))
                    }

                    Step.CHOOSE -> SetupPage(
                        title = stringResource(R.string.harbor_setup_choose_title),
                        body = stringResource(R.string.harbor_setup_choose_body),
                    ) {
                        if (state.configured) {
                            SetupOption(Icons.Rounded.CloudSync, R.string.harbor_setup_sign_in_title, R.string.harbor_setup_sync_summary) {
                                go(Step.syncEntry(state.signedIn, state.currentGroup != null))
                            }
                        }
                        SetupOption(Icons.Rounded.Collections, R.string.layout_import_label, R.string.harbor_setup_import_summary) { go(Step.IMPORT) }
                        SetupOption(Icons.Rounded.Home, R.string.harbor_setup_keep, R.string.harbor_setup_keep_summary) { go(Step.DONE) }
                    }

                    Step.DEFAULT_HOME -> SetupPage(
                        icon = Icons.Rounded.Home,
                        title = stringResource(R.string.harbor_setup_default_title),
                        body = stringResource(R.string.harbor_setup_default_body),
                        primary = stringResource(R.string.default_home_set_button) to setDefaultHome,
                        secondary = stringResource(R.string.harbor_setup_not_now) to { go(Step.CHOOSE) },
                    )

                    Step.SIGN_IN -> SetupPage(
                        icon = Icons.Rounded.CloudSync,
                        title = stringResource(R.string.harbor_setup_sign_in_title),
                        body = stringResource(R.string.harbor_setup_sign_in_body),
                        secondary = stringResource(R.string.harbor_setup_other_options) to { back() },
                    ) {
                        SignInPanel(state, manager)
                    }

                    Step.GROUP -> SetupPage(
                        icon = formFactorIcon(state.formFactor),
                        title = stringResource(R.string.harbor_setup_group_title),
                        body = stringResource(R.string.harbor_setup_group_body, formFactorLabel(state.formFactor).lowercase()),
                        secondary = stringResource(R.string.harbor_setup_other_options) to { back() },
                    ) {
                        if (state.account == null) {
                            val error = state.message
                            if (error == null) {
                                Waiting(stringResource(R.string.harbor_setup_loading_account))
                            } else {
                                ErrorText(error)
                                OutlinedButton(onClick = manager::syncNow) { Text(stringResource(R.string.cloud_sync_try_again)) }
                            }
                        } else {
                            Column(
                                Modifier.clip(MaterialTheme.shapes.large),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) { GroupChoices(state, manager) }
                            state.message?.let { ErrorText(it) }
                        }
                    }

                    Step.LAYOUT -> LayoutStep(state, manager) {
                        val group = state.currentGroup
                        val members = group?.let { state.account?.membersOf(it.id) }
                        val shared = members == null || members.any { it.id != state.deviceId }
                        go(Step.afterSync(synced = state.status == SyncStatus.UP_TO_DATE, hasOtherDevices = shared))
                    }

                    Step.IMPORT -> LayoutImportWelcomeStep(
                        onImport = {
                            HarborSetup.markDone(context)
                            navController.navigate(LayoutImport) { popUpTo(HarborSetupRoute) { inclusive = true } }
                        },
                        onSkip = { go(Step.DONE) },
                    )

                    Step.DONE -> SetupPage(
                        icon = Icons.Rounded.CheckCircle,
                        title = stringResource(R.string.harbor_setup_done_title),
                        body = when {
                            state.status == SyncStatus.UP_TO_DATE -> stringResource(R.string.harbor_setup_done_synced, state.currentGroup?.name.orEmpty())
                            state.currentGroup != null -> stringResource(R.string.harbor_setup_done_pending)
                            else -> stringResource(R.string.harbor_setup_done_local)
                        },
                        primary = stringResource(
                            if (navController.previousBackStackEntry == null) R.string.harbor_setup_done_button else R.string.harbor_setup_finish,
                        ) to ::close,
                    )
                }
            }
        }
    }
}

/** Joined or created a group: answer the first-sync question here, or wait for the first push. */
@Composable
private fun LayoutStep(state: SyncUiState, manager: CloudSyncManager, onContinue: () -> Unit) {
    val group = state.currentGroup
    val choice = state.pendingChoice
    var enteredAt by rememberSaveable { mutableLongStateOf(System.currentTimeMillis()) }
    val continueSetup by rememberUpdatedState(onContinue)

    LaunchedEffect(Unit) {
        enteredAt = System.currentTimeMillis()
        if (state.enabled && !state.busy && choice == null) manager.syncNow()
    }
    // Synced after this step opened: nothing to choose (the group was new or already matched).
    LaunchedEffect(state.status, state.lastSyncedAtMs) {
        if (state.status == SyncStatus.UP_TO_DATE && state.lastSyncedAtMs >= enteredAt - 1_000) continueSetup()
    }

    if (choice != null) {
        SetupPage(
            icon = Icons.Rounded.CloudDownload,
            title = stringResource(R.string.harbor_setup_choice_title, choice.groupName),
            body = stringResource(
                R.string.harbor_setup_choice_body,
                choice.remote.deviceName.ifBlank { stringResource(R.string.cloud_sync_another_device) },
            ),
            primary = stringResource(R.string.harbor_setup_choice_restore) to { manager.resolveChoice(useCloud = true) },
            secondary = stringResource(R.string.harbor_setup_choice_keep) to { manager.resolveChoice(useCloud = false) },
            note = stringResource(R.string.harbor_setup_choice_restore_note),
        )
    } else {
        SetupPage(
            icon = Icons.Rounded.CloudSync,
            title = stringResource(R.string.harbor_setup_syncing),
            body = group?.name.orEmpty(),
            secondary = stringResource(R.string.harbor_setup_not_now) to onContinue,
        ) {
            when {
                state.status == SyncStatus.PAUSED -> Button(onClick = { manager.setEnabled(true) }) { Text(stringResource(R.string.cloud_sync_turn_on)) }
                state.message != null -> {
                    ErrorText(state.message)
                    OutlinedButton(onClick = manager::syncNow) { Text(stringResource(R.string.cloud_sync_try_again)) }
                }
                else -> Waiting(null)
            }
        }
    }
}

@Composable
internal fun SetupPage(
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    image: (@Composable () -> Unit)? = null,
    primary: Pair<String, () -> Unit>? = null,
    secondary: Pair<String, () -> Unit>? = null,
    note: String? = null,
    content: (@Composable () -> Unit)? = null,
) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when {
                image != null -> image()

                icon != null -> Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Icon(
                        icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(16.dp).size(40.dp),
                    )
                }
            }
            Text(title, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
            if (body.isNotEmpty()) {
                Text(body, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            content?.invoke()
            Spacer(Modifier.weight(1f))
            note?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            primary?.let { (label, action) ->
                Button(onClick = action, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(label) }
            }
            secondary?.let { (label, action) ->
                if (primary != null) {
                    OutlinedButton(onClick = action, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(label) }
                } else {
                    TextButton(onClick = action, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(label) }
                }
            }
        }
    }
}

@Composable
private fun Waiting(text: String?) {
    Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        CircularProgressIndicator()
        text?.let {
            Spacer(Modifier.height(12.dp))
            Text(it, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun ErrorText(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
}

@Composable
private fun SetupTip(icon: ImageVector, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SetupOption(icon: ImageVector, title: Int, description: Int, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(description), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null)
        }
    }
}
