package com.ilieinc.harborlauncher.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Star
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.ListItem
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import com.ilieinc.harborlauncher.tv.R

private enum class Option(val title: Int, val hint: Int, val icon: ImageVector) {
    FAVORITES(R.string.tv_setup_favorites, R.string.tv_setup_favorites_help, Icons.Rounded.Star),
    SYNC(R.string.tv_section_sync, R.string.tv_setup_sync_help, Icons.Rounded.Cloud),
    MEDIA(R.string.tv_media_settings, R.string.tv_setup_media_help, Icons.Rounded.LiveTv),
    HOME(R.string.tv_section_home, R.string.tv_setup_home_help, Icons.Rounded.Home),
    FINISH(R.string.tv_setup_finish, R.string.tv_setup_finish_help, Icons.AutoMirrored.Rounded.ArrowForward),
}

/** [Harbor] Keep this page mounted under settings and pickers, so Back restores the same remote target. */
@Composable
internal fun TvSetup(
    replay: Boolean,
    hasApps: Boolean,
    favoriteCount: Int,
    syncAvailable: Boolean,
    group: String?,
    media: String,
    onFavorites: () -> Unit,
    onSection: (SettingsSection) -> Unit,
    onFinish: () -> Unit,
) {
    var personalize by rememberSaveable { mutableStateOf(replay) }
    var selected by rememberSaveable { mutableStateOf(Option.FAVORITES) }
    BackHandler { if (personalize && !replay) personalize = false else onFinish() }
    val first = remember { FocusRequester() }
    val options = Option.entries.filter { (it != Option.SYNC || syncAvailable) && (it != Option.FAVORITES || hasApps) }
    val active = selected.takeIf { it in options } ?: options.first()
    LaunchedEffect(personalize, selected in options) { first.requestFocus() }
    Row(
        Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(Color(0xff081b2c), Color(0xed103f4d))))
            .padding(horizontal = 56.dp, vertical = 32.dp).freshSelect(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(56.dp),
    ) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(Modifier.size(72.dp).background(Brush.linearGradient(listOf(HarborTeal, HarborDeep)), CircleShape), contentAlignment = Alignment.Center) {
                if (personalize) {
                    Image(active.icon, null, Modifier.size(34.dp), colorFilter = ColorFilter.tint(Color.White))
                } else {
                    Image(painterResource(R.drawable.harbor_icon_foreground), null, Modifier.fillMaxSize())
                }
            }
            Text(stringResource(if (personalize) R.string.tv_setup_again else R.string.tv_setup_title), color = Color.White, fontSize = 34.sp, lineHeight = 40.sp)
            Text(stringResource(if (personalize) active.hint else R.string.tv_setup_intro), color = Color(0xffdeeff6), fontSize = 18.sp, lineHeight = 26.sp, modifier = Modifier.heightIn(min = 78.dp))
            if (personalize) Text(stringResource(R.string.tv_setup_hint), color = Color(0xff9ed5d9), style = MaterialTheme.typography.bodyMedium)
        }
        Column(
            Modifier.weight(1f).background(MaterialTheme.colorScheme.surface, RoundedCornerShape(28.dp))
                .verticalScroll(rememberScrollState()).padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!personalize) {
                Button(onClick = { personalize = true }, modifier = Modifier.fillMaxWidth().focusRequester(first)) {
                    Text(stringResource(R.string.tv_setup_start))
                }
                OutlinedButton(onClick = onFinish, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.tv_setup_skip)) }
            } else {
                options.forEach { option ->
                    key(option) {
                        val summary = when (option) {
                            Option.FAVORITES -> if (favoriteCount > 0) stringResource(R.string.tv_setup_favorites_count, favoriteCount) else null
                            Option.SYNC -> group
                            Option.MEDIA -> media.ifBlank { null }
                            else -> null
                        }
                        ListItem(
                            selected = false,
                            onClick = {
                                when (option) {
                                    Option.FAVORITES -> onFavorites()
                                    Option.SYNC -> onSection(SettingsSection.SYNC)
                                    Option.MEDIA -> onSection(SettingsSection.MEDIA)
                                    Option.HOME -> onSection(SettingsSection.HOME)
                                    Option.FINISH -> onFinish()
                                }
                            },
                            headlineContent = { Text(stringResource(option.title)) },
                            supportingContent = summary?.let { { Text(it, maxLines = 1) } },
                            leadingContent = { Image(option.icon, null, Modifier.size(22.dp), colorFilter = ColorFilter.tint(LocalContentColor.current)) },
                            trailingContent = {
                                Image(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, colorFilter = ColorFilter.tint(LocalContentColor.current))
                            },
                            modifier = Modifier.fillMaxWidth().then(if (option == active) Modifier.focusRequester(first) else Modifier)
                                .onFocusChanged { if (it.isFocused) selected = option },
                        )
                    }
                }
            }
        }
    }
}
