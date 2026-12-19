package com.ilieinc.harborlauncher.tv.ui

import android.text.format.DateFormat
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.ilieinc.harborlauncher.tv.R
import com.ilieinc.harborlauncher.tv.core.TvClock
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay

/** [Harbor] Keep shortcuts within reach even when browsing a long library. */
internal enum class TvPage(val label: Int) {
    HOME(R.string.tv_home),
    APPS(R.string.tv_apps),
    DISCOVER(R.string.tv_discover),
}

internal val HomeInset = 48.dp

@Composable
internal fun TvNavigation(
    page: TvPage,
    hasDiscover: Boolean,
    clock: TvClock,
    activeTab: FocusRequester,
    onChoose: (TvPage) -> Unit,
    onSearch: (() -> Unit)?,
    onCast: () -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.fillMaxWidth().padding(start = 36.dp, end = HomeInset, top = 16.dp, bottom = 8.dp).focusGroup(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Image(painterResource(R.drawable.harbor_icon_foreground), contentDescription = null, modifier = Modifier.size(54.dp))
        Text(stringResource(R.string.tv_brand), color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.width(14.dp))
        for (tab in TvPage.entries) {
            if (tab == TvPage.DISCOVER && !hasDiscover) continue
            val active = tab == page
            Surface(
                onClick = { onChoose(tab) },
                modifier = Modifier
                    .then(if (active) Modifier.focusRequester(activeTab) else Modifier)
                    .semantics { selected = active }
                    .onPreviewKeyEvent {
                        if (it.type != KeyEventType.KeyDown || it.key != Key.DirectionDown) return@onPreviewKeyEvent false
                        onChoose(tab)
                        true
                    },
                shape = ClickableSurfaceDefaults.shape(shape = CircleShape),
                colors = navigationColors(active),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
            ) {
                Text(
                    stringResource(tab.label),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp),
                )
            }
        }
        Spacer(Modifier.weight(1f))
        if (onSearch != null) NavigationIcon(Icons.Rounded.Search, stringResource(R.string.tv_search), onSearch)
        NavigationIcon(Icons.Rounded.Cast, stringResource(R.string.tv_cast_settings), onCast)
        NavigationIcon(Icons.Rounded.Settings, stringResource(R.string.tv_settings), onSettings)
        if (clock != TvClock.HIDDEN) {
            Spacer(Modifier.padding(horizontal = 6.dp).width(1.dp).height(22.dp).background(Color.White.copy(alpha = 0.24f)))
            Clock(clock)
        }
    }
}

@Composable
private fun navigationColors(active: Boolean) = ClickableSurfaceDefaults.colors(
    containerColor = if (active) Color.White.copy(alpha = 0.17f) else Color.Transparent,
    contentColor = Color.White.copy(alpha = if (active) 1f else 0.8f),
    focusedContainerColor = Color.White,
    focusedContentColor = Color(0xFF10212C),
)

@Composable
private fun NavigationIcon(icon: ImageVector, description: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.size(42.dp),
        shape = ClickableSurfaceDefaults.shape(shape = CircleShape),
        colors = navigationColors(false),
    ) {
        Image(
            imageVector = icon,
            contentDescription = description,
            colorFilter = ColorFilter.tint(LocalContentColor.current),
            modifier = Modifier.align(Alignment.Center).size(23.dp),
        )
    }
}

@Composable
private fun Clock(style: TvClock) {
    val context = LocalContext.current
    var now by remember { mutableStateOf(Date()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = Date()
            delay(60_000L - System.currentTimeMillis() % 60_000L)
        }
    }
    val is24 = when (style) {
        TvClock.H12 -> false
        TvClock.H24 -> true
        else -> DateFormat.is24HourFormat(context)
    }
    val pattern = remember { DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEMMMd") }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(DateFormat.format(pattern, now).toString(), color = Color.White.copy(alpha = 0.76f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        Text(DateFormat.format(if (is24) "HH:mm" else "h:mm", now).toString(), color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Medium)
    }
}
