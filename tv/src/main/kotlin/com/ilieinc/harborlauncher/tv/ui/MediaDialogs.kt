package com.ilieinc.harborlauncher.tv.ui

import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import com.ilieinc.harborlauncher.tv.R
import com.ilieinc.harborlauncher.tv.core.SeerrTitle
import com.ilieinc.harborlauncher.tv.media.FoundServer
import com.ilieinc.harborlauncher.tv.media.MediaServers
import com.ilieinc.harborlauncher.tv.media.QuickConnectState
import com.ilieinc.harborlauncher.tv.media.ServerDiscovery
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
private fun DialogSurface(width: Int = 560, content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.width(width.dp),
        shape = RoundedCornerShape(24.dp),
        colors = SurfaceDefaults.colors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(Modifier.padding(28.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) { content() }
    }
}

/** Discovery runs only while connecting. Never replace a typed address or a synced suggestion. */
@Composable
private fun FoundServers(
    search: suspend () -> List<FoundServer>,
    onSuggestion: (String) -> Unit,
    onPick: (String) -> Unit,
) {
    val context = LocalContext.current
    val permission = "android.permission.ACCESS_LOCAL_NETWORK"
    var granted by remember { mutableStateOf(Build.VERSION.SDK_INT < 37 || context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    var attempt by remember { mutableIntStateOf(0) }
    var found by remember { mutableStateOf<List<FoundServer>?>(null) }
    val currentSearch by rememberUpdatedState(search)
    val suggest by rememberUpdatedState(onSuggestion)
    if (!granted) {
        OutlinedButton(onClick = { ask.launch(permission) }) { Text(stringResource(R.string.tv_discovery_allow)) }
        return
    }
    LaunchedEffect(attempt) {
        found = null
        val choices = runCatching { currentSearch() }.getOrDefault(emptyList()).distinctBy { it.address }
        found = choices
        choices.singleOrNull()?.let { suggest(it.address) }
    }
    val list = found
    if (list == null) {
        Text(stringResource(R.string.tv_looking_for_servers), style = MaterialTheme.typography.bodyMedium)
    } else {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(5.dp)) {
            items(list.size) { i ->
                val server = list[i]
                OutlinedButton(onClick = { onPick(server.address) }) { Text(server.name, maxLines = 1) }
            }
            item {
                OutlinedButton(onClick = { attempt++ }) {
                    Text(stringResource(if (list.isEmpty()) R.string.tv_discovery_none else R.string.tv_discovery_retry))
                }
            }
        }
    }
}

/** Connects a Jellyfin server: Quick Connect (approve a code in another Jellyfin app) or user name and password. */
@Composable
fun JellyfinConnectDialog(media: MediaServers, quickConnect: QuickConnectState?, suggestion: String?, onDismiss: () -> Unit) {
    var address by remember { mutableStateOf(suggestion.orEmpty()) }
    var edited by remember { mutableStateOf(false) }
    var user by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    fun run(block: suspend () -> String?) {
        if (busy?.isActive == true) return
        error = null
        busy = scope.launch {
            val result = block()
            if (result == null) onDismiss() else error = result
        }
    }
    Dialog(onDismissRequest = {
        busy?.cancel()
        onDismiss()
    }) {
        DialogSurface {
            Text(stringResource(R.string.tv_jellyfin_connect), style = MaterialTheme.typography.titleLarge)
            if (quickConnect != null) {
                Text(stringResource(R.string.tv_jellyfin_quick_code_hint), style = MaterialTheme.typography.bodyMedium)
                Text(quickConnect.code, fontSize = 44.sp, color = MaterialTheme.colorScheme.primary)
                OutlinedButton(onClick = {
                    busy?.cancel()
                    onDismiss()
                }) { Text(stringResource(R.string.tv_cancel)) }
            } else {
                FoundServers(
                    search = { ServerDiscovery.jellyfin() },
                    onSuggestion = { if (!edited && address.isBlank() && user.isBlank() && password.isEmpty() && busy?.isActive != true) address = it },
                ) {
                    if (address != it) password = ""
                    edited = true
                    address = it
                }
                Field(stringResource(R.string.tv_server_address), address, {
                    edited = true
                    address = it
                }, KeyboardType.Uri, false, focusRequester = first)
                Button(onClick = { run { media.connectJellyfinQuick(address) } }) { Text(stringResource(R.string.tv_jellyfin_quick)) }
                Text(stringResource(R.string.tv_or_password), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Field(stringResource(R.string.tv_user_name), user, { user = it }, KeyboardType.Text, false)
                Field(stringResource(R.string.tv_password), password, { password = it }, KeyboardType.Password, true)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = { run { media.connectJellyfin(address, user, password) } }) { Text(stringResource(R.string.tv_sign_in)) }
                    OutlinedButton(onClick = onDismiss) { Text(stringResource(R.string.tv_cancel)) }
                }
            }
        }
    }
}

/** Connects Seerr with a Jellyfin account (as Seerr's own sign-in does) or an API key. */
@Composable
fun SeerrConnectDialog(media: MediaServers, suggestion: String?, onDismiss: () -> Unit) {
    var address by remember { mutableStateOf(suggestion.orEmpty()) }
    var edited by remember { mutableStateOf(false) }
    var user by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var apiKey by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    Dialog(onDismissRequest = onDismiss) {
        DialogSurface {
            Text(stringResource(R.string.tv_seerr_connect), style = MaterialTheme.typography.titleLarge)
            FoundServers(
                search = {
                    ServerDiscovery.wholphin(media)?.let { listOf(it) } ?: ServerDiscovery.seerr(media.jellyfin.value?.baseUrl)
                },
                onSuggestion = { if (!edited && address.isBlank() && user.isBlank() && password.isEmpty() && apiKey.isEmpty() && !busy) address = it },
            ) {
                if (address != it) {
                    password = ""
                    apiKey = ""
                }
                edited = true
                address = it
            }
            Field(stringResource(R.string.tv_server_address), address, {
                edited = true
                address = it
            }, KeyboardType.Uri, false, focusRequester = first)
            Field(stringResource(R.string.tv_seerr_user), user, { user = it }, KeyboardType.Text, false)
            Field(stringResource(R.string.tv_password), password, { password = it }, KeyboardType.Password, true)
            Field(stringResource(R.string.tv_seerr_api_key), apiKey, { apiKey = it }, KeyboardType.Password, true)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = {
                    if (busy) return@Button
                    busy = true
                    error = null
                    scope.launch {
                        val result = media.connectSeerr(address, user, password, apiKey.ifBlank { null })
                        busy = false
                        if (result == null) onDismiss() else error = result
                    }
                }) { Text(stringResource(R.string.tv_sign_in)) }
                OutlinedButton(onClick = onDismiss) { Text(stringResource(R.string.tv_cancel)) }
            }
        }
    }
}

/** A Seerr title: play it when it is on the server, or request it. */
@Composable
fun SeerrTitleDialog(title: SeerrTitle, canPlay: Boolean, onPlay: () -> Unit, onRequest: suspend () -> String?, onDismiss: () -> Unit) {
    var message by remember { mutableStateOf<String?>(null) }
    var requested by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val choices = buildList {
        if (canPlay && title.jellyfinItemId != null) {
            add(Choice(stringResource(R.string.tv_play)) { onPlay() })
        }
        if (title.status.canRequest && !requested) {
            add(
                Choice(
                    stringResource(if (title.mediaType == SeerrTitle.TV) R.string.tv_request_show else R.string.tv_request_movie),
                    message,
                ) {
                    scope.launch {
                        val error = onRequest()
                        requested = error == null
                        message = error
                    }
                },
            )
        }
    }
    val heading = listOfNotNull(title.title, title.year).joinToString(" · ")
    if (choices.isEmpty()) {
        ChoiceDialog(heading, listOf(Choice(seerrStatusLabel(title, requested) ?: stringResource(R.string.tv_cancel)) {}), onDismiss)
    } else {
        // Requests keep the dialog open, so the answer can be shown.
        ChoiceDialog(heading, choices, onDismiss = onDismiss, keepOpen = true)
    }
}

/** Seerr status labels read once, for building cards outside composition. */
data class SeerrStatusLabels(private val requested: String, private val available: String, private val partial: String) {
    fun of(title: SeerrTitle): String? = when (title.status) {
        com.ilieinc.harborlauncher.tv.core.SeerrStatus.AVAILABLE -> available
        com.ilieinc.harborlauncher.tv.core.SeerrStatus.PARTIALLY_AVAILABLE -> partial
        com.ilieinc.harborlauncher.tv.core.SeerrStatus.PENDING, com.ilieinc.harborlauncher.tv.core.SeerrStatus.PROCESSING -> requested
        com.ilieinc.harborlauncher.tv.core.SeerrStatus.UNKNOWN -> null
    }

    companion object {
        @Composable
        fun current() = SeerrStatusLabels(
            stringResource(R.string.tv_status_requested),
            stringResource(R.string.tv_status_available),
            stringResource(R.string.tv_status_partial),
        )
    }
}

@Composable
fun seerrStatusLabel(title: SeerrTitle, requested: Boolean = false): String? = when {
    requested -> stringResource(R.string.tv_status_requested)

    else -> when (title.status) {
        com.ilieinc.harborlauncher.tv.core.SeerrStatus.AVAILABLE -> stringResource(R.string.tv_status_available)
        com.ilieinc.harborlauncher.tv.core.SeerrStatus.PARTIALLY_AVAILABLE -> stringResource(R.string.tv_status_partial)
        com.ilieinc.harborlauncher.tv.core.SeerrStatus.PENDING, com.ilieinc.harborlauncher.tv.core.SeerrStatus.PROCESSING -> stringResource(R.string.tv_status_requested)
        com.ilieinc.harborlauncher.tv.core.SeerrStatus.UNKNOWN -> null
    }
}

/** Search Seerr from the TV: type a title, pick a result to request or play it. */
@Composable
fun SeerrSearchScreen(media: MediaServers, onPick: (SeerrTitle) -> Unit, modifier: Modifier = Modifier) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<SeerrTitle>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    LaunchedEffect(query) {
        if (query.trim().length < 2) {
            results = emptyList()
            return@LaunchedEffect
        }
        kotlinx.coroutines.delay(400)
        media.search(query.trim()).onSuccess {
            results = it
            error = null
        }.onFailure { error = it.message }
    }
    Box(modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f))) {
        Column(Modifier.padding(horizontal = 56.dp, vertical = 36.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.tv_search), style = MaterialTheme.typography.headlineSmall, color = Color.White)
            Field(stringResource(R.string.tv_search_hint), query, { query = it }, KeyboardType.Text, false, Modifier.width(640.dp), focusRequester = first)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            LazyVerticalGrid(
                columns = GridCells.Adaptive(150.dp),
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
                contentPadding = PaddingValues(vertical = 12.dp, horizontal = 4.dp),
            ) {
                items(results, key = { it.mediaType + it.tmdbId }) { title ->
                    MediaCardView(
                        MediaCardModel(
                            key = title.mediaType + title.tmdbId,
                            image = title.posterUrl,
                            title = title.title,
                            subtitle = title.year,
                            badge = seerrStatusLabel(title),
                            poster = true,
                            onClick = { onPick(title) },
                        ),
                    )
                }
            }
        }
    }
}
