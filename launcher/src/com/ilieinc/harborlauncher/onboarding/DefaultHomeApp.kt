package com.ilieinc.harborlauncher.onboarding

import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.getSystemService
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.android.launcher3.R
import com.ilieinc.harborlauncher.ui.preferences.components.controls.ClickablePreference
import com.ilieinc.harborlauncher.util.getDefaultResolveInfo
import com.ilieinc.harborlauncher.util.isDefaultLauncher

/**
 * Making Harbor the default home app: the system "Set as default" dialog (RoleManager, Android 10
 * and later), with the system's home app settings as the fallback.
 */
object DefaultHomeApp {

    /** True when Harbor holds the home role (or, before Android 10, resolves as the home activity). */
    fun isDefault(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roleManager = context.getSystemService<RoleManager>()
            if (roleManager != null && roleManager.isRoleAvailable(RoleManager.ROLE_HOME)) {
                return roleManager.isRoleHeld(RoleManager.ROLE_HOME)
            }
        }
        return context.isDefaultLauncher()
    }

    /** The current home app's name, or null when none is chosen (the system resolver answers). */
    fun currentLabel(context: Context): String? {
        val info = context.getDefaultResolveInfo() ?: return null
        val pkg = info.activityInfo?.packageName ?: return null
        if (pkg == "android") return null
        return runCatching { info.loadLabel(context.packageManager).toString() }.getOrNull()
    }

    /** The system dialog that asks to make Harbor the home app, or null where there is none. */
    fun roleRequestIntent(context: Context): Intent? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val roleManager = context.getSystemService<RoleManager>() ?: return null
        if (!roleManager.isRoleAvailable(RoleManager.ROLE_HOME)) return null
        return roleManager.createRequestRoleIntent(RoleManager.ROLE_HOME)
    }

    fun openHomeSettings(context: Context) {
        val intents = listOf(
            Intent(Settings.ACTION_HOME_SETTINGS),
            Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS),
            Intent(Settings.ACTION_SETTINGS),
        )
        for (intent in intents) {
            try {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (_: ActivityNotFoundException) {
            } catch (_: SecurityException) {
            }
        }
    }
}

/** Whether Harbor is the default home app, checked again each time the screen resumes. */
@Composable
fun rememberIsDefaultHome(): State<Boolean> {
    val context = LocalContext.current
    val state = remember { mutableStateOf(DefaultHomeApp.isDefault(context)) }
    LifecycleResumeEffect(Unit) {
        state.value = DefaultHomeApp.isDefault(context)
        onPauseOrDispose { }
    }
    return state
}

/**
 * Returns an action that asks to make Harbor the default home app. It shows the system dialog
 * where there is one. When the dialog closes at once without asking (the person chose "don't ask
 * again" before), it opens the system's home app settings instead.
 */
@Composable
fun rememberSetDefaultHome(onResult: (isDefault: Boolean, openedSettings: Boolean) -> Unit = { _, _ -> }): () -> Unit {
    val context = LocalContext.current
    val startedAt = remember { longArrayOf(0L) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val isDefault = DefaultHomeApp.isDefault(context)
        val openSettings = !isDefault && SystemClock.elapsedRealtime() - startedAt[0] < DIALOG_SUPPRESSED_MS
        if (openSettings) DefaultHomeApp.openHomeSettings(context)
        onResult(isDefault, openSettings)
    }
    return {
        val intent = DefaultHomeApp.roleRequestIntent(context)
        if (intent == null) {
            DefaultHomeApp.openHomeSettings(context)
        } else {
            startedAt[0] = SystemClock.elapsedRealtime()
            try {
                launcher.launch(intent)
            } catch (_: ActivityNotFoundException) {
                DefaultHomeApp.openHomeSettings(context)
            }
        }
    }
}

/** A dialog the person answers takes longer than this; one the system suppresses returns at once. */
private const val DIALOG_SUPPRESSED_MS = 400L

/** The card at the top of Settings while Harbor is not the default home app. */
@Composable
fun DefaultHomeCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val setDefault = rememberSetDefaultHome()
    Surface(
        modifier = modifier.padding(horizontal = 16.dp).fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Rounded.Home, contentDescription = null, modifier = Modifier.size(28.dp))
                Text(stringResource(R.string.default_home_card_title), style = MaterialTheme.typography.titleMedium)
            }
            Text(stringResource(R.string.default_home_card_body), style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = setDefault) { Text(stringResource(R.string.default_home_set_button)) }
                TextButton(onClick = { DefaultHomeApp.openHomeSettings(context) }) {
                    Text(stringResource(R.string.default_home_open_settings))
                }
            }
        }
    }
}

/** The "Default home app" row in Settings › General: always there, says which app is the home app. */
@Composable
fun DefaultHomePreference(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val isDefault = rememberIsDefaultHome().value
    val setDefault = rememberSetDefaultHome()
    val subtitle = when {
        isDefault -> stringResource(R.string.default_home_pref_is_harbor)

        else -> DefaultHomeApp.currentLabel(context)
            ?.let { stringResource(R.string.default_home_pref_other, it) }
            ?: stringResource(R.string.default_home_pref_none)
    }
    ClickablePreference(
        label = stringResource(R.string.default_home_pref_label),
        subtitle = subtitle,
        modifier = modifier,
        onClick = { if (isDefault) DefaultHomeApp.openHomeSettings(context) else setDefault() },
    )
}
