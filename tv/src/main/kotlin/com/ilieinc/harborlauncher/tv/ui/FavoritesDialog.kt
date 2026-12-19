package com.ilieinc.harborlauncher.tv.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.ListItem
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import com.ilieinc.harborlauncher.tv.R
import com.ilieinc.harborlauncher.tv.apps.LaunchableApp

/** [Harbor] Keep the same app under the remote while updating several favorites. */
@Composable
internal fun FavoritesDialog(
    apps: List<LaunchableApp>,
    favorites: List<String>,
    onToggle: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val choices = remember(apps) { apps.filterNot { it.missing }.sortedBy { it.label.lowercase() } }
    val first = remember { FocusRequester() }
    val dismiss = rememberUpdatedState(onDismiss)
    Dialog(onDismissRequest = onDismiss) {
        LaunchedEffect(choices.isEmpty()) {
            if (choices.isEmpty()) dismiss.value() else first.requestFocus()
        }
        Surface(
            modifier = Modifier.width(460.dp).heightIn(max = 448.dp).freshSelect(),
            shape = RoundedCornerShape(24.dp),
            colors = SurfaceDefaults.colors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(Modifier.padding(horizontal = 22.dp, vertical = 20.dp)) {
                Text(stringResource(R.string.tv_edit_favorites), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 10.dp))
                Text(
                    stringResource(R.string.tv_favorites_hint),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = 10.dp, top = 4.dp, bottom = 10.dp),
                )
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp), contentPadding = PaddingValues(vertical = 4.dp)) {
                    itemsIndexed(choices, key = { _, app -> app.packageName }) { index, app ->
                        val pinned = app.packageName in favorites
                        ListItem(
                            selected = pinned,
                            onClick = { onToggle(app.packageName) },
                            headlineContent = { Text(app.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingContent = {
                                Image(
                                    bitmap = requireNotNull(app.banner ?: app.icon),
                                    contentDescription = null,
                                    modifier = Modifier.size(54.dp, 31.dp).clip(RoundedCornerShape(5.dp)),
                                )
                            },
                            trailingContent = {
                                Image(
                                    if (pinned) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                                    contentDescription = stringResource(if (pinned) R.string.tv_remove_favorite else R.string.tv_add_favorite),
                                    colorFilter = ColorFilter.tint(LocalContentColor.current),
                                )
                            },
                            modifier = Modifier.fillMaxWidth().then(if (index == 0) Modifier.focusRequester(first) else Modifier),
                        )
                    }
                }
            }
        }
    }
}
