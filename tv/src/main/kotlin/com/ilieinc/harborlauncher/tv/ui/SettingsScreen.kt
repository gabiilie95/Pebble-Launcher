package com.ilieinc.harborlauncher.tv.ui

import android.text.format.DateUtils
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.ListItem
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Switch
import androidx.tv.material3.Text
import com.ilieinc.harborlauncher.sync.core.AccountState
import com.ilieinc.harborlauncher.sync.core.FormFactor
import com.ilieinc.harborlauncher.tv.R
import com.ilieinc.harborlauncher.tv.core.AccentColor
import com.ilieinc.harborlauncher.tv.core.TvBackgrounds
import com.ilieinc.harborlauncher.tv.core.TvClock
import com.ilieinc.harborlauncher.tv.core.TvSettings
import com.ilieinc.harborlauncher.tv.core.TvTheme
import com.ilieinc.harborlauncher.tv.sync.TvAuthState
import com.ilieinc.harborlauncher.tv.sync.TvSyncStatus

/** Everything the settings screen can ask for; the activity wires these to the sync manager. */
interface SettingsActions {
    fun showSetup()

    fun signInWithGoogle()

    fun signInWithEmail()

    fun signOut()

    fun pickGroup()

    fun pickBackground()

    fun syncNow()

    fun editSettings(transform: (TvSettings) -> TvSettings)

    fun unhide(packageName: String)

    fun toggleContinueWatching()

    fun openHomeSettings()

    fun openDeviceSettings()

    fun openHomeButton()

    /** Connects Jellyfin, or disconnects it when connected. */
    fun jellyfin()

    fun pickPlayer()

    /** Connects Seerr, or disconnects it when connected. */
    fun seerr()
}

/** What the optional media servers section shows. */
data class MediaSettingsInfo(val jellyfin: String?, val jellyfinServer: String?, val player: String, val seerr: String?, val seerrServer: String?)

internal enum class SettingsSection(val title: Int, val icon: ImageVector) {
    HOME(R.string.tv_section_home, Icons.Rounded.Home),
    MEDIA(R.string.tv_media_settings, Icons.Rounded.LiveTv),
    SYNC(R.string.tv_section_sync, Icons.Rounded.Cloud),
    HIDDEN(R.string.tv_section_hidden, Icons.Rounded.VisibilityOff),
    DEVICE(R.string.tv_device_settings, Icons.Rounded.Settings),
}

/** A side panel over the home screen, like a TV's own quick settings. */
@Composable
internal fun SettingsScreen(
    auth: TvAuthState,
    account: AccountState?,
    deviceId: String,
    status: TvSyncStatus,
    own: TvSettings,
    hiddenApps: List<Pair<String, String>>,
    versionName: String,
    watchNextAllowed: Boolean,
    grantCommand: String,
    media: MediaSettingsInfo,
    homeButtonOn: Boolean,
    homeButtonCommand: String,
    actions: SettingsActions,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    setupSection: SettingsSection? = null,
) {
    var section by remember { mutableStateOf(setupSection) }
    var last by remember { mutableStateOf(SettingsSection.HOME) }
    val close = { if (section == null || setupSection != null) onDismiss() else section = null }
    // A separate window keeps remote focus inside the panel and restores the gear on dismissal.
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(modifier.fillMaxSize()) {
            key(section) {
                val first = remember { FocusRequester() }
                LaunchedEffect(Unit) { first.requestFocus() }
                val current = section
                LazyColumn(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .width(430.dp)
                        .fillMaxHeight()
                        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(topStart = 28.dp, bottomStart = 28.dp))
                        .then(if (current != null) Modifier.focusRequester(first).focusGroup() else Modifier),
                    contentPadding = PaddingValues(horizontal = 25.dp, vertical = 30.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    item { Header(stringResource(current?.title ?: R.string.tv_settings)) }
                    when (current) {
                        null -> {
                            items(SettingsSection.entries) { entry ->
                                ListItem(
                                    selected = false,
                                    onClick = {
                                        last = entry
                                        if (entry == SettingsSection.DEVICE) actions.openDeviceSettings() else section = entry
                                    },
                                    headlineContent = { Text(stringResource(entry.title)) },
                                    leadingContent = { MenuIcon(entry.icon) },
                                    trailingContent = { MenuIcon(Icons.AutoMirrored.Rounded.KeyboardArrowRight) },
                                    modifier = Modifier.fillMaxWidth().then(if (entry == last) Modifier.focusRequester(first) else Modifier),
                                )
                            }
                            item { Row(stringResource(R.string.tv_setup_again), onClick = actions::showSetup) }
                            item { Note(stringResource(R.string.tv_version, versionName)) }
                            item { Note(stringResource(R.string.tv_credits)) }
                        }

                        SettingsSection.HOME -> {
                            item {
                                Row(stringResource(R.string.tv_background), summary = backgroundLabel(own.background), onClick = actions::pickBackground)
                            }
                            item {
                                Toggle(
                                    stringResource(R.string.tv_continue_watching),
                                    when {
                                        !own.continueWatching -> stringResource(R.string.tv_continue_summary)
                                        watchNextAllowed -> stringResource(R.string.tv_continue_summary)
                                        else -> stringResource(R.string.tv_continue_needs_permission, grantCommand)
                                    },
                                    own.continueWatching,
                                ) { actions.toggleContinueWatching() }
                            }
                            item {
                                Toggle(
                                    stringResource(R.string.tv_show_app_names),
                                    null,
                                    own.showAppNames,
                                ) {
                                    actions.editSettings { s -> s.copy(showAppNames = !s.showAppNames) }
                                }
                            }
                            item {
                                Row(stringResource(R.string.tv_clock), summary = clockLabel(own.clock)) {
                                    actions.editSettings { s -> s.copy(clock = TvClock.entries[(s.clock.ordinal + 1) % TvClock.entries.size]) }
                                }
                            }
                            item {
                                Row(stringResource(R.string.tv_theme), summary = themeLabel(own.theme)) {
                                    actions.editSettings { s -> s.copy(theme = if (s.theme == TvTheme.DARK) TvTheme.LIGHT else TvTheme.DARK) }
                                }
                            }
                            item {
                                Row(stringResource(R.string.tv_accent), summary = accentLabel(own.accent)) {
                                    actions.editSettings { s -> s.copy(accent = nextAccent(s.accent)) }
                                }
                            }
                            item {
                                Row(stringResource(R.string.tv_dim), summary = "${own.wallpaperDim}%") {
                                    actions.editSettings { s -> s.copy(wallpaperDim = DIM_STEPS[(DIM_STEPS.indexOfFirst { it > s.wallpaperDim }.takeIf { it >= 0 } ?: 0)]) }
                                }
                            }
                            item {
                                Toggle(stringResource(R.string.tv_blur), null, own.wallpaperBlur) {
                                    actions.editSettings { s -> s.copy(wallpaperBlur = !s.wallpaperBlur) }
                                }
                            }
                            item { Row(stringResource(R.string.tv_default_home), summary = stringResource(R.string.tv_default_home_summary), onClick = actions::openHomeSettings) }
                            item {
                                val summary = if (homeButtonOn) stringResource(R.string.tv_home_button_on) else stringResource(R.string.tv_home_button_off, homeButtonCommand)
                                Toggle(stringResource(R.string.tv_home_button), summary, homeButtonOn) { actions.openHomeButton() }
                            }
                        }

                        SettingsSection.MEDIA -> {
                            item {
                                val summary = if (media.jellyfin == null) {
                                    stringResource(R.string.tv_jellyfin_off)
                                } else {
                                    stringResource(R.string.tv_jellyfin_on, media.jellyfin, media.jellyfinServer.orEmpty())
                                }
                                Row(stringResource(R.string.tv_jellyfin), summary = summary, onClick = actions::jellyfin)
                            }
                            if (media.jellyfin != null) {
                                item { Row(stringResource(R.string.tv_player), summary = media.player, onClick = actions::pickPlayer) }
                            }
                            item {
                                val summary = if (media.seerr == null) {
                                    stringResource(R.string.tv_seerr_off)
                                } else {
                                    stringResource(R.string.tv_seerr_on, media.seerr, media.seerrServer.orEmpty())
                                }
                                Row(stringResource(R.string.tv_seerr), summary = summary, onClick = actions::seerr)
                            }
                            item { Note(stringResource(R.string.tv_media_note)) }
                        }

                        SettingsSection.SYNC -> {
                            when (auth) {
                                TvAuthState.NotConfigured -> item { Note(stringResource(R.string.tv_sync_not_configured)) }

                                TvAuthState.SignedOut -> {
                                    item { Row(stringResource(R.string.tv_sign_in_google), onClick = actions::signInWithGoogle) }
                                    status.error?.let { reason -> item { Note(reason) } }
                                    item { Row(stringResource(R.string.tv_sign_in_email), onClick = actions::signInWithEmail) }
                                }

                                is TvAuthState.SignedIn -> {
                                    val group = account?.groupOf(deviceId)
                                    item {
                                        Row(
                                            stringResource(R.string.tv_group),
                                            summary = group?.name ?: stringResource(R.string.tv_group_none),
                                            onClick = actions::pickGroup,
                                        )
                                    }
                                    item {
                                        val summary = when {
                                            status.busy -> stringResource(R.string.tv_syncing)

                                            status.error != null -> status.error

                                            status.lastSyncedAtMs > 0 -> stringResource(
                                                R.string.tv_last_synced,
                                                DateUtils.getRelativeTimeSpanString(status.lastSyncedAtMs).toString(),
                                            )

                                            else -> null
                                        }
                                        Row(stringResource(R.string.tv_sync_now), summary = summary, onClick = actions::syncNow)
                                    }
                                    item { Row(stringResource(R.string.tv_sign_out), summary = stringResource(R.string.tv_signed_in_as, auth.email ?: ""), onClick = actions::signOut) }
                                }
                            }
                        }

                        SettingsSection.HIDDEN -> {
                            if (hiddenApps.isEmpty()) {
                                item { Note(stringResource(R.string.tv_hidden_none)) }
                            } else {
                                items(hiddenApps, key = { it.first }) { (pkg, label) ->
                                    Row(label, summary = stringResource(R.string.tv_unhide)) { actions.unhide(pkg) }
                                }
                            }
                        }

                        SettingsSection.DEVICE -> Unit
                    }
                    if (current != null) item { Row(stringResource(if (setupSection != null) R.string.tv_setup_back else R.string.tv_back_settings), onClick = close) }
                }
            }
        }
    }
}

@Composable
private fun MenuIcon(icon: ImageVector) {
    Image(icon, contentDescription = null, colorFilter = ColorFilter.tint(LocalContentColor.current), modifier = Modifier.size(22.dp))
}

private val DIM_STEPS = listOf(0, 20, 35, 50, 65, 80)

private fun nextAccent(current: String): String {
    val cycle = listOf(TvSettings.DEFAULT_ACCENT, "wallpaper_primary") + AccentPresets.drop(1).map { AccentColor.custom(it) }
    val i = cycle.indexOf(current)
    return cycle[(i + 1) % cycle.size]
}

@Composable
fun backgroundLabel(key: String): String = stringResource(
    when (key) {
        "dusk" -> R.string.tv_background_dusk
        "forest" -> R.string.tv_background_forest
        "ember" -> R.string.tv_background_ember
        "graphite" -> R.string.tv_background_graphite
        TvBackgrounds.PHOTO -> R.string.tv_background_photo
        else -> R.string.tv_background_harbor
    },
)

@Composable
private fun clockLabel(clock: TvClock): String = stringResource(
    when (clock) {
        TvClock.SYSTEM -> R.string.tv_clock_system
        TvClock.H12 -> R.string.tv_clock_12
        TvClock.H24 -> R.string.tv_clock_24
        TvClock.HIDDEN -> R.string.tv_clock_hidden
    },
)

@Composable
private fun themeLabel(theme: TvTheme): String = stringResource(if (theme == TvTheme.DARK) R.string.tv_theme_dark else R.string.tv_theme_light)

@Composable
private fun accentLabel(accent: String): String = when {
    AccentColor.argb(accent) != null -> stringResource(R.string.tv_accent_custom, accent.substringAfter('|'))
    accent == "wallpaper_primary" || accent == "system_accent" -> stringResource(R.string.tv_accent_wallpaper)
    else -> stringResource(R.string.tv_accent_default)
}

@Composable
private fun Header(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.headlineSmall,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = modifier.padding(bottom = 16.dp, start = 12.dp),
    )
}

@Composable
private fun Note(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

@Composable
private fun Row(title: String, modifier: Modifier = Modifier, summary: String? = null, onClick: () -> Unit) {
    ListItem(
        selected = false,
        onClick = onClick,
        headlineContent = { Text(title) },
        supportingContent = summary?.let { { Text(it) } },
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
private fun Toggle(title: String, summary: String?, checked: Boolean, modifier: Modifier = Modifier, onToggle: () -> Unit) {
    ListItem(
        selected = false,
        onClick = onToggle,
        headlineContent = { Text(title) },
        supportingContent = summary?.let { { Text(it) } },
        trailingContent = { Switch(checked = checked, onCheckedChange = { onToggle() }) },
        modifier = modifier.fillMaxWidth(),
    )
}

/** Small dot used in pickers to mark the current choice. */
@Composable
fun SelectedDot(selected: Boolean, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(12.dp)
            .background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent, CircleShape),
    )
}

/** Labels a group by the kinds of devices in it, for the pickers. */
fun groupKinds(account: AccountState, groupId: String): Set<FormFactor> = account.membersOf(groupId).map { it.formFactor }.filter { it != FormFactor.UNKNOWN }.toSet()
