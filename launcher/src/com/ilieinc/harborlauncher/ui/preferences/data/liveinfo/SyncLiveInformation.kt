package com.ilieinc.harborlauncher.ui.preferences.data.liveinfo

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import com.ilieinc.harborlauncher.preferences2.asState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun SyncLiveInformation(
    liveInformationManager: LiveInformationManager = liveInformationManager(),
) {
    val enabled by liveInformationManager.enabled.asState()
    val endpoint by liveInformationManager.endpoint.asState()

    LaunchedEffect(enabled, endpoint) {
        // [Harbor] No endpoint is configured in Harbor, so nothing is fetched.
        if (enabled && endpoint.isNotBlank()) {
            getLiveInformation(endpoint)?.let { liveInformation ->
                liveInformationManager.liveInformation.set(liveInformation)
            }
        }
    }
}
