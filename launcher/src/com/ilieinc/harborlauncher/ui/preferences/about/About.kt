/*
 * Copyright 2022, Lawnchair
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.ilieinc.harborlauncher.ui.preferences.about

import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.android.launcher3.BuildConfig
import com.android.launcher3.R
import com.ilieinc.harborlauncher.HarborLinks
import com.ilieinc.harborlauncher.crash.CrashReporting
import com.ilieinc.harborlauncher.donate.SupportHarborEffects
import com.ilieinc.harborlauncher.donate.SupportHarborViewModel
import com.ilieinc.harborlauncher.donate.supportHarborItems
import com.ilieinc.harborlauncher.preferences.PreferenceManager
import com.ilieinc.harborlauncher.ui.preferences.LocalIsExpandedScreen
import com.ilieinc.harborlauncher.ui.preferences.components.NavigationActionPreference
import com.ilieinc.harborlauncher.ui.preferences.components.controls.SwitchPreference
import com.ilieinc.harborlauncher.ui.preferences.components.layout.PreferenceDivider
import com.ilieinc.harborlauncher.ui.preferences.components.layout.PreferenceGroupHeading
import com.ilieinc.harborlauncher.ui.preferences.components.layout.PreferenceGroupItem
import com.ilieinc.harborlauncher.ui.preferences.components.layout.PreferenceLayoutLazyColumn
import com.ilieinc.harborlauncher.ui.preferences.components.layout.preferenceGroupItems
import com.ilieinc.harborlauncher.ui.preferences.navigation.AboutLicenses
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun About(
    modifier: Modifier = Modifier,
    viewModel: AboutViewModel = viewModel(),
    supportViewModel: SupportHarborViewModel = viewModel(), // [Harbor] optional donations
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val tipState by supportViewModel.state.collectAsStateWithLifecycle() // [Harbor]
    SupportHarborEffects(supportViewModel.events) // [Harbor]
    val context = LocalContext.current

    val sheetState = rememberModalBottomSheetState(true)
    var openBottomSheet by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val prefs: PreferenceManager = PreferenceManager.getInstance(context)

    if (openBottomSheet) {
        val updateState = uiState.updateState
        if (updateState is UpdateState.Available) {
            ChangesDialog(
                changelogState = updateState.changelogState,
                onDismiss = {
                    scope.launch {
                        sheetState.hide()
                    }.invokeOnCompletion {
                        openBottomSheet = false
                    }
                },
                onDownload = {
                    viewModel.downloadUpdate()
                },
                sheetState = sheetState,
            )
        }
    }

    PreferenceLayoutLazyColumn(
        label = stringResource(id = R.string.about_label),
        modifier = modifier,
        backArrowVisible = !LocalIsExpandedScreen.current,
    ) {
        item {
            Spacer(Modifier.padding(top = 8.dp))
        }
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_launcher_home_comp),
                    contentDescription = null,
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape),
                )
            }
        }
        item {
            Spacer(modifier = Modifier.height(12.dp))
        }
        item {
            Text(
                text = stringResource(id = R.string.derived_app_name),
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = if (prefs.hideVersionInfo.get()) {
                        prefs.pseudonymVersion.get() + " (pseudonym)"
                    } else {
                        BuildConfig.VERSION_DISPLAY_NAME
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .combinedClickable(
                            onClick = {},
                            onLongClick = {
                                // [Harbor] Harbor's repo, since the commit is Harbor's.
                                val commitUrl = HarborLinks.commit(BuildConfig.COMMIT_HASH)
                                context.startActivity(Intent(Intent.ACTION_VIEW, commitUrl.toUri()))
                            },
                        ),
                )
            }
        }
        item {
            Spacer(modifier = Modifier.height(8.dp))
        }
        item {
            UpdateSection(
                updateState = uiState.updateState,
                onInstall = {
                    viewModel.installUpdate(it)
                },
                onForceInstall = {
                    viewModel.installUpdate(it, forceInstall = true)
                },
                onViewChanges = {
                    openBottomSheet = true
                    scope.launch {
                        sheetState.show()
                    }
                },
                onDismissMajorUpdate = {
                    viewModel.resetToDownloaded(it)
                },
            )
        }
        item {
            Spacer(modifier = Modifier.requiredHeight(16.dp))
        }
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
            ) {
                uiState.topLinks.forEach { link ->
                    HarborLink(
                        iconResId = link.iconResId,
                        label = stringResource(id = link.labelResId),
                        modifier = Modifier.weight(weight = 1f),
                        url = link.url,
                    )
                }
            }
        }
        // [Harbor] Optional donations: Play Billing tips on the Play build, a donation link elsewhere.
        supportHarborItems(tipState, supportViewModel::tip)
        preferenceGroupItems(
            items = uiState.coreTeam,
            isFirstChild = false,
            heading = { stringResource(id = R.string.harbor_created_by) }, // [Harbor] Harbor's creator
            key = { _, it -> it.name },
        ) { _, it ->
            ContributorRow(
                member = it,
            )
        }
        // [Harbor] Lawnchair's individual contributor lists are replaced by a single team credit below.
        preferenceGroupItems(
            items = uiState.bottomLinks,
            isFirstChild = false,
            heading = { stringResource(id = R.string.harbor_upstream_heading) }, // [Harbor] credit upstream
            key = { _, it -> it.labelResId },
        ) { _, it ->
            HorizontalHarborLink(
                iconResId = it.iconResId,
                label = stringResource(id = it.labelResId),
                url = it.url,
            )
        }
        // [Harbor] Crash reporting switch (CrashReporting.kt), shown only when the build has Firebase.
        if (CrashReporting.isAvailable) {
            item {
                PreferenceGroupHeading(
                    stringResource(R.string.crash_reporting_heading),
                )
            }
            item {
                PreferenceGroupItem {
                    var crashReports by remember { mutableStateOf(CrashReporting.isEnabled(context)) }
                    SwitchPreference(
                        checked = crashReports,
                        onCheckedChange = {
                            crashReports = it
                            CrashReporting.setEnabled(context, it)
                        },
                        label = stringResource(R.string.crash_reporting_label),
                        description = stringResource(R.string.crash_reporting_description),
                    )
                }
            }
        }
        item {
            PreferenceGroupHeading(
                stringResource(R.string.legal),
            )
        }
        item {
            // [Harbor] Licenses only: Lawnchair's privacy policy does not cover Harbor, so its link is gone.
            PreferenceGroupItem {
                NavigationActionPreference(
                    label = stringResource(id = R.string.acknowledgements),
                    destination = AboutLicenses,
                )
            }
        }
        // [Harbor] Harbor's privacy policy (also linked from the Play listing).
        item {
            PreferenceGroupItem {
                HorizontalHarborLink(
                    iconResId = R.drawable.ic_about,
                    label = stringResource(id = R.string.harbor_privacy_policy),
                    url = HarborLinks.PRIVACY_POLICY,
                )
            }
        }
    }
}
