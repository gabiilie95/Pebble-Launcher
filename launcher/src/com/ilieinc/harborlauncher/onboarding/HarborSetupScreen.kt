package com.ilieinc.harborlauncher.onboarding

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.android.launcher3.R
import com.ilieinc.harborlauncher.layoutimport.onboarding.LayoutImportWelcomeStep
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

private enum class Step { WELCOME, DEFAULT_HOME, SIGN_IN, GROUP, LAYOUT, IMPORT, DONE }

/**
 * The first-run setup, one step per screen: welcome → make Harbor the default home app → sign in with Google → choose or create a
 * sync group → restore the group's layout (or keep this one) → import from the old launcher → done.
 * A returning user whose group already has other devices goes from the restore straight to done.
 * Every step can be skipped; steps that do not apply (already the home app, no Firebase in this
 * build, already signed in, already in a group) are passed over.
 */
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
        if (next == step) return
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

    /** Where sync setup starts, skipping what is already done. */
    fun firstSyncStep(): Step = when {
        !state.configured -> Step.IMPORT
        !state.signedIn -> Step.SIGN_IN
        else -> Step.GROUP
    }

    /**
     * After the layout step: a group that other devices already sync holds the user's home screen, which was
     * just restored (or deliberately kept), so offering to import from an old launcher would only get in the
     * way. A new group, or one with no other device, still gets the screenshot import.
     */
    fun afterLayoutStep(): Step {
        val group = state.currentGroup ?: return Step.IMPORT
        val others = state.account?.membersOf(group.id)?.count { it.id != state.deviceId } ?: 0
        return if (others > 0) Step.DONE else Step.IMPORT
    }

    BackHandler {
        val previous = history.lastOrNull()
        if (previous == null) {
            close()
        } else {
            history = history.dropLast(1)
            stepName = previous
        }
    }

    // Advance on their own once the thing a step waits for has happened.
    LaunchedEffect(step, isDefaultHome) {
        if (step == Step.DEFAULT_HOME && isDefaultHome) go(firstSyncStep())
    }
    LaunchedEffect(step, state.signedIn) {
        if (step == Step.SIGN_IN && state.signedIn) go(Step.GROUP)
    }
    LaunchedEffect(step, state.currentGroup?.id) {
        if (step == Step.GROUP && state.currentGroup != null) go(Step.LAYOUT)
    }

    Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        AnimatedContent(targetState = step, label = "setup step") { current ->
            when (current) {
                Step.WELCOME -> SetupPage(
                    image = { Image(painterResource(R.drawable.ic_launcher_home_comp), null, Modifier.size(96.dp)) },
                    title = stringResource(R.string.harbor_setup_welcome_title),
                    body = stringResource(R.string.harbor_setup_welcome_body),
                    primary = stringResource(R.string.harbor_setup_get_started) to {
                        go(if (isDefaultHome) firstSyncStep() else Step.DEFAULT_HOME)
                    },
                    secondary = stringResource(R.string.harbor_setup_skip) to { close() },
                )

                Step.DEFAULT_HOME -> SetupPage(
                    icon = Icons.Rounded.Home,
                    title = stringResource(R.string.harbor_setup_default_title),
                    body = stringResource(R.string.harbor_setup_default_body),
                    primary = stringResource(R.string.default_home_set_button) to setDefaultHome,
                    secondary = stringResource(R.string.harbor_setup_not_now) to { go(firstSyncStep()) },
                )

                Step.SIGN_IN -> SetupPage(
                    icon = Icons.Rounded.CloudSync,
                    title = stringResource(R.string.harbor_setup_sign_in_title),
                    body = stringResource(R.string.harbor_setup_sign_in_body),
                    secondary = stringResource(R.string.harbor_setup_not_now) to { go(Step.IMPORT) },
                ) {
                    SignInPanel(state, manager)
                }

                Step.GROUP -> SetupPage(
                    icon = formFactorIcon(state.formFactor),
                    title = stringResource(R.string.harbor_setup_group_title),
                    body = stringResource(R.string.harbor_setup_group_body, formFactorLabel(state.formFactor).lowercase()),
                    secondary = stringResource(R.string.harbor_setup_not_now) to { go(Step.IMPORT) },
                ) {
                    if (state.account == null) {
                        Waiting(state.message ?: stringResource(R.string.harbor_setup_loading_account))
                    } else {
                        Column(
                            Modifier.clip(MaterialTheme.shapes.large),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) { GroupChoices(state, manager) }
                        state.message?.let { ErrorText(it) }
                    }
                }

                Step.LAYOUT -> LayoutStep(state, manager, onContinue = { go(afterLayoutStep()) })

                Step.IMPORT -> LayoutImportWelcomeStep(
                    onImport = {
                        HarborSetup.markDone(context)
                        navController.navigate(LayoutImport) { popUpTo(HarborSetupRoute) { inclusive = true } }
                    },
                    onSkip = { go(Step.DONE) },
                )

                Step.DONE -> SetupPage(
                    icon = Icons.Rounded.CloudDone,
                    title = stringResource(R.string.harbor_setup_done_title),
                    body = state.currentGroup?.let { stringResource(R.string.harbor_setup_done_synced, it.name) }
                        ?: stringResource(R.string.harbor_setup_done_local),
                    primary = stringResource(R.string.harbor_setup_done_button) to { close() },
                )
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
        if (!state.busy && choice == null) manager.syncNow()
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
            if (state.message != null) ErrorText(state.message) else Waiting(null)
        }
    }
}

@Composable
private fun SetupPage(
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
    Box(modifier.fillMaxSize().systemBarsPadding(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Spacer(Modifier.height(24.dp))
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
            Text(title, style = MaterialTheme.typography.headlineMedium)
            if (body.isNotEmpty()) {
                Text(body, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            content?.invoke()
            Spacer(Modifier.weight(1f))
            note?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            primary?.let { (label, action) ->
                Button(onClick = action, modifier = Modifier.fillMaxWidth()) { Text(label) }
            }
            secondary?.let { (label, action) ->
                if (primary != null) {
                    OutlinedButton(onClick = action, modifier = Modifier.fillMaxWidth()) { Text(label) }
                } else {
                    TextButton(onClick = action, modifier = Modifier.fillMaxWidth()) { Text(label) }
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
