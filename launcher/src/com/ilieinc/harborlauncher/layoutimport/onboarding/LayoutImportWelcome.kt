package com.ilieinc.harborlauncher.layoutimport.onboarding

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Collections
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.android.launcher3.R
import com.ilieinc.harborlauncher.onboarding.SetupPage
import com.ilieinc.harborlauncher.ui.preferences.LocalNavController
import com.ilieinc.harborlauncher.ui.preferences.navigation.LayoutImport
import com.ilieinc.harborlauncher.ui.preferences.navigation.LayoutImportWelcome

/**
 * "Bring your home screen from your old launcher": the first-run step. Reusable on its own so a
 * fuller onboarding flow can embed it as one of its pages.
 */
@Composable
fun LayoutImportWelcomeStep(onImport: () -> Unit, onSkip: () -> Unit, modifier: Modifier = Modifier) {
    SetupPage(
        title = stringResource(R.string.layout_import_welcome_title),
        body = stringResource(R.string.layout_import_welcome_body),
        modifier = modifier,
        icon = Icons.Rounded.Collections,
        primary = stringResource(R.string.layout_import_welcome_import) to onImport,
        secondary = stringResource(R.string.layout_import_welcome_skip) to onSkip,
        note = stringResource(R.string.layout_import_welcome_later),
    ) {
        Text(
            stringResource(R.string.harbor_setup_import_privacy),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The welcome step as a settings destination, opened once by [LayoutImportOnboarding]. */
@Composable
fun LayoutImportWelcomeScreen(modifier: Modifier = Modifier) {
    val navController = LocalNavController.current
    val context = LocalContext.current
    Surface(modifier = modifier.fillMaxSize().systemBarsPadding(), color = MaterialTheme.colorScheme.surface) {
        LayoutImportWelcomeStep(
            onImport = {
                navController.navigate(LayoutImport) {
                    popUpTo(LayoutImportWelcome) { inclusive = true }
                }
            },
            onSkip = { context.findActivity()?.finish() },
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
