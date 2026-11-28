package com.ilieinc.harborlauncher.ui.preferences.destinations

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.android.launcher3.R
import com.ilieinc.harborlauncher.layoutimport.DraftEntry
import com.ilieinc.harborlauncher.layoutimport.DraftPage
import com.ilieinc.harborlauncher.layoutimport.ImportDraft
import com.ilieinc.harborlauncher.layoutimport.InstalledAppIndex
import com.ilieinc.harborlauncher.layoutimport.LayoutImportSession
import com.ilieinc.harborlauncher.layoutimport.LayoutImportSession.Phase
import com.ilieinc.harborlauncher.layoutimport.LayoutImportSession.Reason
import com.ilieinc.harborlauncher.layoutimport.LayoutImportSession.Step
import com.ilieinc.harborlauncher.layoutimport.LayoutImportWriter
import com.ilieinc.harborlauncher.layoutimport.PageRole
import com.ilieinc.harborlauncher.layoutimport.core.Cell
import com.ilieinc.harborlauncher.layoutimport.core.NameMatcher
import com.ilieinc.harborlauncher.ui.preferences.LocalIsExpandedScreen
import com.ilieinc.harborlauncher.ui.preferences.components.AppItem
import com.ilieinc.harborlauncher.ui.preferences.components.layout.PreferenceGroup
import com.ilieinc.harborlauncher.ui.preferences.components.layout.PreferenceLayout

/** Something in the preview the user tapped to fix. */
private sealed interface EditTarget {
    data class Item(val pageId: Int, val cell: Cell, val entry: DraftEntry) : EditTarget
    data class DockSlot(val slot: Int) : EditTarget
}

/**
 * Settings → Import from screenshots. The user picks screenshots or screen recordings of another
 * launcher's home screen; Harbor reads them on the device, shows what it matched, and writes the
 * confirmed result as this device's layout.
 */
@Composable
fun LayoutImportPreferences(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val session = remember { LayoutImportSession(context) }
    DisposableEffect(session) { onDispose { session.close() } }
    val state by session.state.collectAsState()

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(maxItems = 20)) { uris ->
        session.pick(uris)
    }
    val pick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) }

    var editing by remember { mutableStateOf<EditTarget?>(null) }

    PreferenceLayout(
        label = stringResource(R.string.layout_import_label),
        backArrowVisible = !LocalIsExpandedScreen.current,
        modifier = modifier,
    ) {
        when (val phase = state.phase) {
            Phase.Idle -> IntroSection(onPick = pick)

            is Phase.Working -> WorkingSection(phase.step)

            is Phase.Failed -> FailedSection(phase.reason, onRetry = pick)

            is Phase.Done -> DoneSection(phase.written, onAgain = { session.reset() })

            is Phase.Review -> ReviewSection(
                draft = phase.draft,
                state = state,
                session = session,
                onEdit = { editing = it },
                onPickAgain = pick,
            )
        }
        if (state.canUndo && state.phase !is Phase.Working && state.phase !is Phase.Review) {
            PreferenceGroup(description = stringResource(R.string.layout_import_undo_description)) {
                OutlinedButton(onClick = { session.undo() }, modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                    Text(stringResource(R.string.layout_import_undo))
                }
            }
        }
    }

    val apps = session.apps
    val review = state.phase as? Phase.Review
    val target = editing
    if (apps != null && review != null && target != null) {
        when (target) {
            is EditTarget.DockSlot -> AppPickerDialog(
                apps = apps,
                title = stringResource(R.string.layout_import_pick_dock_app),
                initialQuery = "",
                onPick = {
                    session.setDockEntry(target.slot, it)
                    editing = null
                },
                onRemove = {
                    session.setDockEntry(target.slot, null)
                    editing = null
                },
                onDismiss = { editing = null },
            )

            is EditTarget.Item -> when (val entry = target.entry) {
                is DraftEntry.App -> AppPickerDialog(
                    apps = apps,
                    title = stringResource(R.string.layout_import_pick_app, entry.label),
                    initialQuery = entry.label,
                    onPick = {
                        session.setEntry(target.pageId, target.cell, entry.copy(appKey = it, confidence = 1f))
                        editing = null
                    },
                    onRemove = {
                        session.setEntry(target.pageId, target.cell, null)
                        editing = null
                    },
                    onDismiss = { editing = null },
                    onMakeFolder = {
                        session.setEntry(target.pageId, target.cell, DraftEntry.Folder(entry.label, entry.label, listOfNotNull(entry.appKey)))
                        editing = null
                    },
                )

                is DraftEntry.Folder -> FolderDialog(
                    apps = apps,
                    folder = entry,
                    contents = review.draft.appsIn(entry),
                    onSave = {
                        session.setEntry(target.pageId, target.cell, it)
                        editing = null
                    },
                    onRemove = {
                        session.setEntry(target.pageId, target.cell, null)
                        editing = null
                    },
                    onDismiss = { editing = null },
                )
            }
        }
    }
}

@Composable
private fun IntroSection(onPick: () -> Unit) {
    PreferenceGroup(description = stringResource(R.string.layout_import_privacy)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.layout_import_intro), style = MaterialTheme.typography.bodyMedium)
            Button(onClick = onPick, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.layout_import_pick))
            }
        }
    }
}

@Composable
private fun WorkingSection(step: Step) {
    val text = when (step) {
        Step.LOADING_APPS -> R.string.layout_import_step_apps
        Step.READING_MEDIA -> R.string.layout_import_step_media
        Step.RECOGNIZING -> R.string.layout_import_step_ocr
        Step.MATCHING -> R.string.layout_import_step_matching
        Step.APPLYING -> R.string.layout_import_step_applying
    }
    Row(
        Modifier.fillMaxWidth().padding(24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        CircularProgressIndicator(Modifier.size(28.dp))
        Text(stringResource(text))
    }
}

@Composable
private fun FailedSection(reason: Reason, onRetry: () -> Unit) {
    val text = when (reason) {
        Reason.NOTHING_READ -> R.string.layout_import_failed_read
        Reason.NO_LABELS -> R.string.layout_import_failed_labels
        Reason.APPLY_FAILED -> R.string.layout_import_failed_apply
    }
    PreferenceGroup {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(text))
            Button(onClick = onRetry) { Text(stringResource(R.string.layout_import_pick)) }
        }
    }
}

@Composable
private fun DoneSection(written: Int, onAgain: () -> Unit) {
    PreferenceGroup {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(pluralStringResource(R.plurals.layout_import_done, written, written))
            OutlinedButton(onClick = onAgain) { Text(stringResource(R.string.layout_import_again)) }
        }
    }
}

@Composable
private fun ReviewSection(
    draft: ImportDraft,
    state: LayoutImportSession.State,
    session: LayoutImportSession,
    onEdit: (EditTarget) -> Unit,
    onPickAgain: () -> Unit,
) {
    val apps = session.apps ?: return
    var summary by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    LaunchedEffect(draft, state.mode) {
        session.preview(draft) { layout -> summary = layout.itemCount to layout.pages.size }
    }

    PreferenceGroup(heading = stringResource(R.string.layout_import_options)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.layout_import_columns), style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = state.columnsHint == null,
                    onClick = { session.setColumns(null) },
                    label = { Text(stringResource(R.string.layout_import_columns_auto)) },
                )
                for (n in 4..6) {
                    FilterChip(selected = state.columnsHint == n, onClick = { session.setColumns(n) }, label = { Text("$n") })
                }
            }
            Text(stringResource(R.string.layout_import_mode), style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = state.mode == LayoutImportWriter.Mode.REPLACE,
                    onClick = { session.setMode(LayoutImportWriter.Mode.REPLACE) },
                    label = { Text(stringResource(R.string.layout_import_mode_replace)) },
                )
                FilterChip(
                    selected = state.mode == LayoutImportWriter.Mode.ADD_PAGES,
                    onClick = { session.setMode(LayoutImportWriter.Mode.ADD_PAGES) },
                    label = { Text(stringResource(R.string.layout_import_mode_add)) },
                )
            }
        }
    }

    val unmatched = draft.unmatchedCount
    if (unmatched > 0 || draft.ignored.isNotEmpty()) {
        Column(Modifier.padding(horizontal = 32.dp)) {
            if (unmatched > 0) {
                Text(
                    pluralStringResource(R.plurals.layout_import_unmatched, unmatched, unmatched),
                    color = MaterialTheme.colorScheme.error,
                )
                TextButton(onClick = { session.removeUnmatched() }) {
                    Text(stringResource(R.string.layout_import_remove_unmatched))
                }
            }
            if (draft.ignored.isNotEmpty()) {
                Text(
                    pluralStringResource(R.plurals.layout_import_ignored, draft.ignored.size, draft.ignored.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    draft.pages.forEachIndexed { number, page ->
        PageCard(number + 1, page, draft, apps, session, onEdit)
    }

    if (draft.dockSlots > 0 || draft.dock.isNotEmpty()) {
        PreferenceGroup(
            heading = stringResource(R.string.layout_import_dock),
            description = stringResource(R.string.layout_import_dock_description),
        ) {
            val slots = maxOf(draft.dockSlots, (draft.dock.maxOfOrNull { it.first } ?: -1) + 1)
            Row(Modifier.fillMaxWidth().padding(8.dp)) {
                for (slot in 0 until slots) {
                    val entry = draft.dock.firstOrNull { it.first == slot }?.second
                    CellView(entry, apps, Modifier.weight(1f)) { onEdit(EditTarget.DockSlot(slot)) }
                }
            }
        }
    }

    PreferenceGroup {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            summary?.let { (items, pages) ->
                Text(stringResource(R.string.layout_import_summary, items, pages))
            }
            Button(onClick = { session.apply() }, modifier = Modifier.fillMaxWidth(), enabled = (summary?.first ?: 0) > 0) {
                Text(stringResource(R.string.layout_import_apply))
            }
            TextButton(onClick = onPickAgain, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.layout_import_pick_other))
            }
        }
    }
}

@Composable
private fun PageCard(
    number: Int,
    page: DraftPage,
    draft: ImportDraft,
    apps: InstalledAppIndex,
    session: LayoutImportSession,
    onEdit: (EditTarget) -> Unit,
) {
    val heading = page.frameTimeMs?.let {
        stringResource(R.string.layout_import_page_from_video, number, it / 60_000, (it / 1000) % 60)
    } ?: stringResource(R.string.layout_import_page, number)
    val folders = draft.folders
    PreferenceGroup(heading = heading) {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = page.role == PageRole.HOME,
                    onClick = { session.setPageRole(page.id, PageRole.HOME) },
                    label = { Text(stringResource(R.string.layout_import_role_home)) },
                )
                FilterChip(
                    selected = page.role == PageRole.SKIP,
                    onClick = { session.setPageRole(page.id, PageRole.SKIP) },
                    label = { Text(stringResource(R.string.layout_import_role_skip)) },
                )
            }
            if (folders.isNotEmpty()) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (folder in folders) {
                        FilterChip(
                            selected = page.role == PageRole.FOLDER_CONTENTS && page.folderId == folder.id,
                            onClick = { session.setPageRole(page.id, PageRole.FOLDER_CONTENTS, folder.id) },
                            label = { Text(stringResource(R.string.layout_import_role_folder, folderName(folder)), maxLines = 1) },
                        )
                    }
                }
            }
            if (page.role != PageRole.SKIP) {
                val rows = maxOf(page.rows, (page.items.maxOfOrNull { it.first.row } ?: -1) + 1)
                for (row in 0 until rows) {
                    Row(Modifier.fillMaxWidth()) {
                        for (col in 0 until page.columns) {
                            val cell = Cell(col, row)
                            val entry = page.items.firstOrNull { it.first == cell }?.second
                            val isFolderTitle = page.role == PageRole.FOLDER_CONTENTS && entry != null &&
                                ImportDraft.isTitleOf(entry, folders.firstOrNull { it.id == page.folderId }?.name)
                            CellView(entry.takeUnless { isFolderTitle }, apps, Modifier.weight(1f), folderApps = (entry as? DraftEntry.Folder)?.let(draft::appsIn)) {
                                if (entry != null) onEdit(EditTarget.Item(page.id, cell, entry))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CellView(
    entry: DraftEntry?,
    apps: InstalledAppIndex,
    modifier: Modifier = Modifier,
    folderApps: List<String>? = null,
    onClick: () -> Unit,
) {
    Column(
        modifier = modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val iconModifier = Modifier.size(44.dp)
        val label: String
        when (entry) {
            null -> {
                Box(iconModifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape))
                label = ""
            }

            is DraftEntry.App -> {
                val app = entry.appKey?.let { apps[it] }
                if (app != null) {
                    Image(app.icon.asImageBitmap(), contentDescription = null, modifier = iconModifier)
                    label = app.label
                } else {
                    Box(
                        iconModifier.clip(CircleShape).background(MaterialTheme.colorScheme.errorContainer),
                        contentAlignment = Alignment.Center,
                    ) { Text("?", color = MaterialTheme.colorScheme.onErrorContainer) }
                    label = entry.label
                }
            }

            is DraftEntry.Folder -> {
                Surface(iconModifier, shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
                    Column(Modifier.padding(7.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        for (rowKeys in (folderApps ?: entry.appKeys).take(4).chunked(2)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                for (key in rowKeys) {
                                    apps[key]?.let { Image(it.icon.asImageBitmap(), null, Modifier.size(14.dp)) }
                                }
                            }
                        }
                    }
                }
                label = folderName(entry)
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun AppPickerDialog(
    apps: InstalledAppIndex,
    title: String,
    initialQuery: String,
    onPick: (String) -> Unit,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
    onMakeFolder: (() -> Unit)? = null,
) {
    var query by remember { mutableStateOf(initialQuery) }
    val shown = remember(query) {
        if (query.isBlank()) {
            apps.apps.sortedBy { it.label.lowercase() }
        } else {
            val ranked = NameMatcher.rank(query, apps.candidates, minScore = 0.5f).mapNotNull { apps[it.app.key] }
            val contains = apps.apps.filter { it.label.contains(query.trim(), ignoreCase = true) }
            (ranked + contains).distinct()
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.layout_import_search)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(shown, key = { it.key }) { app ->
                        AppItem(label = app.label, icon = app.icon, onClick = { onPick(app.key) })
                    }
                }
            }
        },
        confirmButton = {
            Row {
                onMakeFolder?.let { TextButton(onClick = it) { Text(stringResource(R.string.layout_import_make_folder)) } }
                TextButton(onClick = onRemove) { Text(stringResource(R.string.layout_import_remove)) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

@Composable
private fun FolderDialog(
    apps: InstalledAppIndex,
    folder: DraftEntry.Folder,
    contents: List<String>,
    onSave: (DraftEntry.Folder) -> Unit,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf(folder.name) }
    var keys by remember { mutableStateOf(contents) }
    var adding by remember { mutableStateOf(false) }
    if (adding) {
        AppPickerDialog(
            apps = apps,
            title = stringResource(R.string.layout_import_add_to_folder, name),
            initialQuery = "",
            onPick = {
                keys = (keys + it).distinct()
                adding = false
            },
            onRemove = { adding = false },
            onDismiss = { adding = false },
        )
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.layout_import_folder_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.layout_import_folder_name)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                LazyColumn(Modifier.heightIn(max = 300.dp)) {
                    items(keys, key = { it }) { key ->
                        val app = apps[key] ?: return@items
                        AppItem(
                            label = app.label,
                            icon = app.icon,
                            onClick = { keys = keys - key },
                            endWidget = { Text(stringResource(R.string.layout_import_remove), color = MaterialTheme.colorScheme.primary) },
                        )
                    }
                }
                TextButton(onClick = { adding = true }) { Text(stringResource(R.string.layout_import_add_app)) }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(folder.copy(name = name.trim().ifEmpty { folder.name }, appKeys = keys, edited = true)) }) {
                Text(stringResource(R.string.layout_import_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onRemove) { Text(stringResource(R.string.layout_import_remove)) }
        },
    )
}

@Composable
private fun folderName(folder: DraftEntry.Folder): String = folder.name.ifEmpty { stringResource(R.string.layout_import_unnamed_folder) }
