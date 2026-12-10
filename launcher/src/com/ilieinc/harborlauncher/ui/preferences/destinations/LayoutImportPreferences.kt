package com.ilieinc.harborlauncher.ui.preferences.destinations

import android.graphics.Bitmap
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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.android.launcher3.R
import com.ilieinc.harborlauncher.layoutimport.DraftEntry
import com.ilieinc.harborlauncher.layoutimport.DraftPage
import com.ilieinc.harborlauncher.layoutimport.GeminiMode
import com.ilieinc.harborlauncher.layoutimport.GeminiOutcome
import com.ilieinc.harborlauncher.layoutimport.ImportDraft
import com.ilieinc.harborlauncher.layoutimport.ImportItem
import com.ilieinc.harborlauncher.layoutimport.IndexedWidget
import com.ilieinc.harborlauncher.layoutimport.InstalledAppIndex
import com.ilieinc.harborlauncher.layoutimport.InstalledWidgetIndex
import com.ilieinc.harborlauncher.layoutimport.LayoutImportSession
import com.ilieinc.harborlauncher.layoutimport.LayoutImportSession.Phase
import com.ilieinc.harborlauncher.layoutimport.LayoutImportSession.Reason
import com.ilieinc.harborlauncher.layoutimport.LayoutImportSession.Step
import com.ilieinc.harborlauncher.layoutimport.LayoutImportViewModel
import com.ilieinc.harborlauncher.layoutimport.LayoutImportWriter
import com.ilieinc.harborlauncher.layoutimport.PageRole
import com.ilieinc.harborlauncher.layoutimport.byGemini
import com.ilieinc.harborlauncher.layoutimport.core.Cell
import com.ilieinc.harborlauncher.layoutimport.core.MappedLayout
import com.ilieinc.harborlauncher.layoutimport.core.NameMatcher
import com.ilieinc.harborlauncher.sync.FirebaseConfig
import com.ilieinc.harborlauncher.ui.preferences.LocalIsExpandedScreen
import com.ilieinc.harborlauncher.ui.preferences.components.AppItem
import com.ilieinc.harborlauncher.ui.preferences.components.layout.PreferenceGroup
import com.ilieinc.harborlauncher.ui.preferences.components.layout.PreferenceLayout

/** Something in the preview the user tapped to fix. */
private sealed interface EditTarget {
    data class Item(val pageId: Int, val cell: Cell, val entry: DraftEntry) : EditTarget
    data class DockSlot(val slot: Int) : EditTarget

    /** A cell where nothing was read: the user adds the app the matcher missed. */
    data class EmptyCell(val pageId: Int, val cell: Cell) : EditTarget

    /** A new folder the user is making in an empty cell. */
    data class NewFolder(val pageId: Int, val cell: Cell) : EditTarget
}

/**
 * Settings → Import from screenshots. The user picks screenshots or screen recordings of another
 * launcher's home screen; Harbor reads them on the device, shows what it matched, and writes the
 * confirmed result as this device's layout.
 */
@Composable
fun LayoutImportPreferences(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    // Held by the activity, so folding, rotating or the settings panes rearranging keep the import.
    val owner = (context.findActivity() as? ViewModelStoreOwner) ?: checkNotNull(LocalViewModelStoreOwner.current)
    val session = viewModel<LayoutImportViewModel>(viewModelStoreOwner = owner).session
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
            Phase.Idle -> IntroSection(state.gemini, onGemini = session::setGemini, onPick = pick)

            is Phase.Working -> WorkingSection(phase.step)

            is Phase.Failed -> FailedSection(phase.reason, onRetry = pick)

            is Phase.Done -> DoneSection(phase.report, onShow = session::showHomeScreen, onAgain = { session.reset() })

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

            is EditTarget.EmptyCell -> AppPickerDialog(
                apps = apps,
                title = stringResource(R.string.layout_import_add_here),
                initialQuery = "",
                onPick = {
                    session.addEntry(target.pageId, target.cell, DraftEntry.App("", it, 1f))
                    editing = null
                },
                onRemove = null,
                onDismiss = { editing = null },
                onMakeFolder = { editing = EditTarget.NewFolder(target.pageId, target.cell) },
                makeFolderLabel = stringResource(R.string.layout_import_add_folder),
            )

            is EditTarget.NewFolder -> FolderDialog(
                apps = apps,
                folder = DraftEntry.Folder("", "", emptyList(), id = "added-${target.pageId}-${target.cell.col}-${target.cell.row}"),
                contents = emptyList(),
                onSave = {
                    session.addEntry(target.pageId, target.cell, it)
                    editing = null
                },
                onRemove = { editing = null },
                onDismiss = { editing = null },
                removeLabel = stringResource(android.R.string.cancel),
            )

            is EditTarget.Item -> when (val entry = target.entry) {
                is DraftEntry.App -> AppPickerDialog(
                    apps = apps,
                    title = stringResource(R.string.layout_import_pick_app, entry.label),
                    initialQuery = entry.label,
                    onPick = {
                        session.setEntry(target.pageId, target.cell, entry.copy(appKey = it, confidence = 1f, byGemini = false))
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

                is DraftEntry.Widget -> session.widgets?.let { widgets ->
                    WidgetPickerDialog(
                        widgets = widgets,
                        widget = entry,
                        onPick = { key ->
                            val picked = widgets[key]
                            session.setEntry(target.pageId, target.cell, entry.copy(widgetKey = key, confidence = 1f, label = picked?.label ?: entry.label, byGemini = false))
                            editing = null
                        },
                        onRemove = {
                            session.setEntry(target.pageId, target.cell, null)
                            editing = null
                        },
                        onDismiss = { editing = null },
                    )
                }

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
private fun IntroSection(gemini: GeminiMode, onGemini: (GeminiMode) -> Unit, onPick: () -> Unit) {
    val privacy = if (gemini == GeminiMode.ON_DEVICE_OR_CLOUD) R.string.layout_import_privacy_cloud else R.string.layout_import_privacy
    PreferenceGroup(description = stringResource(privacy)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.layout_import_intro), style = MaterialTheme.typography.bodyMedium)
            GeminiChips(gemini, onGemini)
            Button(onClick = onPick, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.layout_import_pick))
            }
        }
    }
}

/** Whether Gemini checks the unsure items after the matcher, and whether it may use the cloud. */
@Composable
private fun GeminiChips(gemini: GeminiMode, onGemini: (GeminiMode) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.layout_import_gemini), style = MaterialTheme.typography.labelLarge)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = gemini == GeminiMode.OFF, onClick = { onGemini(GeminiMode.OFF) }, label = { Text(stringResource(R.string.layout_import_gemini_off)) })
            FilterChip(selected = gemini == GeminiMode.ON_DEVICE, onClick = { onGemini(GeminiMode.ON_DEVICE) }, label = { Text(stringResource(R.string.layout_import_gemini_device)) })
            FilterChip(
                selected = gemini == GeminiMode.ON_DEVICE_OR_CLOUD,
                onClick = { onGemini(GeminiMode.ON_DEVICE_OR_CLOUD) },
                enabled = FirebaseConfig.isConfigured,
                label = { Text(stringResource(R.string.layout_import_gemini_cloud)) },
            )
        }
        Text(
            stringResource(
                when (gemini) {
                    GeminiMode.OFF -> R.string.layout_import_gemini_off_description
                    GeminiMode.ON_DEVICE -> R.string.layout_import_gemini_device_description
                    GeminiMode.ON_DEVICE_OR_CLOUD -> R.string.layout_import_gemini_cloud_description
                },
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun WorkingSection(step: Step) {
    val text = when (step) {
        Step.LOADING_APPS -> R.string.layout_import_step_apps
        Step.READING_MEDIA -> R.string.layout_import_step_media
        Step.RECOGNIZING -> R.string.layout_import_step_ocr
        Step.MATCHING -> R.string.layout_import_step_matching
        Step.ASKING_GEMINI -> R.string.layout_import_step_gemini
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
private fun DoneSection(report: LayoutImportWriter.Report, onShow: () -> Unit, onAgain: () -> Unit) {
    PreferenceGroup {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(pluralStringResource(R.plurals.layout_import_done, report.written, report.written))
            // Read back from the table, so a write that did not land is visible here.
            Text(
                stringResource(R.string.layout_import_done_check, report.desktopRows, report.hotseatRows, report.writtenDb, report.gridDb),
                style = MaterialTheme.typography.bodySmall,
                color = if (report.writtenDb != report.gridDb || report.desktopRows + report.hotseatRows == 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(onClick = onShow, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.layout_import_show_home)) }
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
    var result by remember { mutableStateOf<MappedLayout<ImportItem>?>(null) }
    LaunchedEffect(draft, state.mode) {
        session.preview(draft) { layout -> result = layout }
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
            GeminiChips(state.gemini, session::setGemini)
        }
    }

    val unmatched = draft.unmatchedCount
    val unpickedWidgets = draft.unpickedWidgets
    val homeItems = draft.pages.filter { it.role == PageRole.HOME }.flatMap { it.items }
    val widgetCount = homeItems.count { it.second is DraftEntry.Widget }
    Column(Modifier.padding(horizontal = 32.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val found = pluralStringResource(R.plurals.layout_import_found, homeItems.size + draft.dock.size, homeItems.size + draft.dock.size)
        Text(
            if (widgetCount > 0) "$found · ${pluralStringResource(R.plurals.layout_import_found_widgets, widgetCount, widgetCount)}" else found,
            style = MaterialTheme.typography.titleSmall,
        )
        Text(
            stringResource(R.string.layout_import_legend),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        state.geminiOutcome?.let { outcome ->
            val text = when (outcome) {
                is GeminiOutcome.Checked -> pluralStringResource(
                    if (outcome.cloud) R.plurals.layout_import_gemini_checked_cloud else R.plurals.layout_import_gemini_checked,
                    outcome.changed,
                    outcome.changed,
                    outcome.asked,
                )

                GeminiOutcome.NothingToCheck -> stringResource(R.string.layout_import_gemini_nothing)

                GeminiOutcome.Downloading -> stringResource(R.string.layout_import_gemini_downloading)

                GeminiOutcome.Unavailable -> stringResource(R.string.layout_import_gemini_unavailable)

                GeminiOutcome.Failed -> stringResource(R.string.layout_import_gemini_failed)
            }
            Text(text, style = MaterialTheme.typography.bodySmall, color = if (outcome is GeminiOutcome.Checked && outcome.changed > 0) GeminiColor else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (unmatched > 0) {
            Text(
                pluralStringResource(R.plurals.layout_import_unmatched, unmatched, unmatched),
                color = MaterialTheme.colorScheme.error,
            )
        }
        if (unpickedWidgets > 0) {
            Text(
                pluralStringResource(R.plurals.layout_import_unpicked_widgets, unpickedWidgets, unpickedWidgets),
                color = MaterialTheme.colorScheme.error,
            )
        }
        if (unmatched > 0 || unpickedWidgets > 0) {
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

    // Home screen pages are numbered in the order they will be on this phone.
    val homeNumbers = draft.pages.filter { it.role == PageRole.HOME }.mapIndexed { i, p -> p.id to i + 1 }.toMap()
    draft.pages.forEachIndexed { index, page ->
        PageCard(index + 1, homeNumbers, page, draft, apps, session.widgets, session, onEdit)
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
            result?.let { ResultSummary(it) }
            if (homeItems.any { (_, e) -> e is DraftEntry.Widget && e.widgetKey != null }) {
                Text(
                    stringResource(R.string.layout_import_widget_setup),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Button(onClick = { session.apply() }, modifier = Modifier.fillMaxWidth(), enabled = (result?.itemCount ?: 0) > 0) {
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
    homeNumbers: Map<Int, Int>,
    page: DraftPage,
    draft: ImportDraft,
    apps: InstalledAppIndex,
    widgets: InstalledWidgetIndex?,
    session: LayoutImportSession,
    onEdit: (EditTarget) -> Unit,
) {
    val source = page.frameTimeMs?.let {
        stringResource(R.string.layout_import_source_video, it / 60_000, (it / 1000) % 60)
    } ?: stringResource(R.string.layout_import_source_screenshot, number)
    val folders = draft.folders
    val folder = folders.firstOrNull { it.id == page.folderId }
    // Where this screenshot's content goes, first; which screenshot it is, second.
    val heading = when (page.role) {
        PageRole.HOME -> stringResource(R.string.layout_import_goes_home, homeNumbers[page.id] ?: 0)
        PageRole.FOLDER_CONTENTS -> stringResource(R.string.layout_import_goes_folder, folder?.let { folderName(it) } ?: "?")
        PageRole.SKIP -> stringResource(R.string.layout_import_goes_nowhere)
    }
    val folderHome = folder?.let { f ->
        draft.pages.firstOrNull { p -> p.role == PageRole.HOME && p.items.any { (_, e) -> (e as? DraftEntry.Folder)?.id == f.id } }?.let { homeNumbers[it.id] }
    }
    val description = when {
        page.role == PageRole.FOLDER_CONTENTS && folderHome != null -> stringResource(R.string.layout_import_source_folder, source, folderHome)
        else -> source
    }
    PreferenceGroup(heading = heading, description = description) {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.layout_import_use_as), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp))
            RolePicker(page, folders, session)
            val folderName = folder?.name
            val shown = page.items.filterNot { (_, e) -> page.role == PageRole.FOLDER_CONTENTS && ImportDraft.isTitleOf(e, folderName) }
            if (page.preview != null) {
                ScreenshotOverlay(page, shown, draft, apps, widgets, onEdit)
            }
            // Items with no place on the screenshot.
            val unplaced = shown.filter { (cell, _) -> page.preview == null || page.placeOf(cell) == null }
            if (unplaced.isNotEmpty() && page.role != PageRole.SKIP) {
                Text(
                    stringResource(R.string.layout_import_not_on_screenshot),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    for ((cell, entry) in unplaced) {
                        CellView(entry, apps, Modifier.width(72.dp), widgets = widgets, folderApps = (entry as? DraftEntry.Folder)?.let(draft::appsIn)) {
                            onEdit(EditTarget.Item(page.id, cell, entry))
                        }
                    }
                }
            }
        }
    }
}

/** "Use this screenshot as": a home screen page, the contents of one of the folders, or nothing. */
@Composable
private fun RolePicker(page: DraftPage, folders: List<DraftEntry.Folder>, session: LayoutImportSession) {
    var open by remember { mutableStateOf(false) }
    val current = when (page.role) {
        PageRole.HOME -> stringResource(R.string.layout_import_role_home)

        PageRole.FOLDER_CONTENTS -> folders.firstOrNull { it.id == page.folderId }?.let { stringResource(R.string.layout_import_role_folder, folderName(it)) }
            ?: stringResource(R.string.layout_import_role_home)

        PageRole.SKIP -> stringResource(R.string.layout_import_role_skip)
    }
    Box(Modifier.padding(horizontal = 8.dp)) {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
            Text(current, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text("▾")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.layout_import_role_home)) },
                onClick = {
                    session.setPageRole(page.id, PageRole.HOME)
                    open = false
                },
            )
            for (folder in folders) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.layout_import_role_folder, folderName(folder)), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    onClick = {
                        session.setPageRole(page.id, PageRole.FOLDER_CONTENTS, folder.id)
                        open = false
                    },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.layout_import_role_skip)) },
                onClick = {
                    session.setPageRole(page.id, PageRole.SKIP)
                    open = false
                },
            )
        }
    }
}

/** What will be written, page by page, after fitting it to this phone's grid. */
@Composable
private fun ResultSummary(layout: MappedLayout<ImportItem>) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(stringResource(R.string.layout_import_result), style = MaterialTheme.typography.titleSmall)
        layout.pages.forEachIndexed { i, page ->
            val widgets = page.count { it.item is ImportItem.Widget }
            val folders = page.count { it.item is ImportItem.Folder }
            val apps = page.size - widgets - folders
            val parts = buildList {
                if (apps > 0) add(pluralStringResource(R.plurals.layout_import_result_apps, apps, apps))
                if (folders > 0) add(pluralStringResource(R.plurals.layout_import_result_folders, folders, folders))
                if (widgets > 0) add(pluralStringResource(R.plurals.layout_import_found_widgets, widgets, widgets))
            }
            Text(stringResource(R.string.layout_import_result_page, i + 1, parts.joinToString(", ")), style = MaterialTheme.typography.bodyMedium)
        }
        if (layout.hotseat.isNotEmpty()) {
            Text(stringResource(R.string.layout_import_result_dock, pluralStringResource(R.plurals.layout_import_result_apps, layout.hotseat.size, layout.hotseat.size)), style = MaterialTheme.typography.bodyMedium)
        }
        Text(stringResource(R.string.layout_import_result_fitted), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Colours for a box: recognised, or picked by Gemini (worth a look); red waits for the user. */
private val MatchedColor = Color(0xFF3DDC84)
private val GeminiColor = Color(0xFF4C8DF6)

/**
 * The page's screenshot with a box over everything read off it: green when recognised, red when
 * the user must choose. A small badge on each box shows what it was matched to. Tapping a box
 * opens the same editor as before.
 */
@Composable
private fun ScreenshotOverlay(
    page: DraftPage,
    items: List<Pair<Cell, DraftEntry>>,
    draft: ImportDraft,
    apps: InstalledAppIndex,
    widgets: InstalledWidgetIndex?,
    onEdit: (EditTarget) -> Unit,
) {
    val preview = page.preview ?: return
    val image = remember(preview) { preview.asImageBitmap() }
    val skipped = page.role == PageRole.SKIP
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        BoxWithConstraints(
            Modifier
                .widthIn(max = if (skipped) 160.dp else 300.dp)
                .fillMaxWidth()
                .aspectRatio(preview.width.toFloat() / preview.height)
                .clip(RoundedCornerShape(16.dp)),
        ) {
            Image(
                image,
                contentDescription = null,
                modifier = Modifier.fillMaxSize().alpha(if (skipped) 0.4f else 1f),
                contentScale = ContentScale.FillBounds,
            )
            if (skipped) return@BoxWithConstraints
            val w = maxWidth
            val h = maxHeight
            if (page.role == PageRole.HOME) {
                for ((cell, box) in page.emptyBoxes) {
                    EmptyBox(box, w, h) { onEdit(EditTarget.EmptyCell(page.id, cell)) }
                }
            }
            for ((cell, entry) in items) {
                val box = page.placeOf(cell) ?: continue
                OverlayBox(box, w, h, entry, apps, widgets, draft) { onEdit(EditTarget.Item(page.id, cell, entry)) }
            }
            // The dock is the same on every page, so every home page of the same phone shows it.
            val dockPage = draft.pages.firstOrNull { it.id == draft.dockPageId }?.preview
            val sameScreen = dockPage != null && dockPage.width * preview.height == dockPage.height * preview.width
            if (sameScreen && page.role == PageRole.HOME) {
                for ((slot, box) in draft.dockBoxes) {
                    val entry = draft.dock.firstOrNull { it.first == slot }?.second
                    if (entry == null) {
                        EmptyBox(box, w, h) { onEdit(EditTarget.DockSlot(slot)) }
                    } else {
                        OverlayBox(box, w, h, entry, apps, widgets, draft) { onEdit(EditTarget.DockSlot(slot)) }
                    }
                }
            }
        }
    }
}

/** A place where nothing was read: a faint square with a plus, tap to add an app there. */
@Composable
private fun EmptyBox(box: com.ilieinc.harborlauncher.layoutimport.core.Box, width: Dp, height: Dp, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        Modifier
            .offset(x = width * box.left, y = height * box.top)
            .size(width * box.width, height * box.height)
            .padding(2.dp)
            .clip(shape)
            .background(Color.Black.copy(alpha = 0.18f))
            .border(1.dp, Color.White.copy(alpha = 0.55f), shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text("+", color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun OverlayBox(
    box: com.ilieinc.harborlauncher.layoutimport.core.Box,
    width: Dp,
    height: Dp,
    entry: DraftEntry,
    apps: InstalledAppIndex,
    widgets: InstalledWidgetIndex?,
    draft: ImportDraft,
    onClick: () -> Unit,
) {
    val matched = when (entry) {
        is DraftEntry.App -> entry.appKey != null
        is DraftEntry.Folder -> true
        is DraftEntry.Widget -> entry.widgetKey != null
    }
    val color = when {
        !matched -> MaterialTheme.colorScheme.error
        entry.byGemini -> GeminiColor
        else -> MatchedColor
    }
    val shape = RoundedCornerShape(8.dp)
    Box(
        Modifier
            .offset(x = width * box.left, y = height * box.top)
            .size(width * box.width, height * box.height)
            .clip(shape)
            .background(color.copy(alpha = if (matched) 0.12f else 0.28f))
            .border(2.dp, color, shape)
            .clickable(onClick = onClick),
    ) {
        // What it was matched to, so a wrong match shows at a glance.
        val badge: Bitmap? = when (entry) {
            is DraftEntry.App -> entry.appKey?.let { apps[it]?.icon }
            is DraftEntry.Folder -> draft.appsIn(entry).firstOrNull()?.let { apps[it]?.icon }
            is DraftEntry.Widget -> entry.widgetKey?.let { widgets?.get(it)?.appIcon }
        }
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .padding(2.dp)
                .size(18.dp)
                .clip(CircleShape)
                .background(if (badge != null) Color.White else color),
            contentAlignment = Alignment.Center,
        ) {
            if (badge != null) {
                Image(badge.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxSize())
            } else {
                Text("?", color = MaterialTheme.colorScheme.onError, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun CellView(
    entry: DraftEntry?,
    apps: InstalledAppIndex,
    modifier: Modifier = Modifier,
    widgets: InstalledWidgetIndex? = null,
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

            is DraftEntry.Widget -> {
                val widget = entry.widgetKey?.let { widgets?.get(it) }
                val picture = widget?.preview ?: entry.crop
                if (picture != null) {
                    Image(picture.asImageBitmap(), contentDescription = null, modifier = iconModifier.clip(RoundedCornerShape(8.dp)))
                } else {
                    Box(iconModifier.clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.errorContainer))
                }
                label = widget?.label ?: entry.label.ifEmpty { stringResource(R.string.layout_import_widget_unknown) }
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
    onRemove: (() -> Unit)?,
    onDismiss: () -> Unit,
    onMakeFolder: (() -> Unit)? = null,
    makeFolderLabel: String = stringResource(R.string.layout_import_make_folder),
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
                onMakeFolder?.let { TextButton(onClick = it) { Text(makeFolderLabel) } }
                onRemove?.let { TextButton(onClick = it) { Text(stringResource(R.string.layout_import_remove)) } }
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
    removeLabel: String = stringResource(R.string.layout_import_remove),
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
            TextButton(onClick = onRemove) { Text(removeLabel) }
        },
    )
}

/**
 * Picks which installed widget a widget on the screenshot is: the likeliest first (they can be its
 * size and look most like it), then every widget, searchable by its name or its app's.
 */
@Composable
private fun WidgetPickerDialog(
    widgets: InstalledWidgetIndex,
    widget: DraftEntry.Widget,
    onPick: (String) -> Unit,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val likely = remember(widget) { widget.suggestions.mapNotNull { widgets[it] } }
    val shown = remember(query) {
        val q = query.trim()
        if (q.isEmpty()) {
            likely.map { true to it } + widgets.widgets.filter { it !in likely }.map { false to it }
        } else {
            widgets.widgets.filter { it.label.contains(q, ignoreCase = true) || it.appLabel.contains(q, ignoreCase = true) }.map { false to it }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.layout_import_pick_widget)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                widget.crop?.let { crop ->
                    Image(
                        crop.asImageBitmap(),
                        contentDescription = null,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 140.dp).clip(RoundedCornerShape(12.dp)),
                        contentScale = ContentScale.Fit,
                    )
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.layout_import_search_widgets)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                LazyColumn(Modifier.heightIn(max = 340.dp)) {
                    shown.forEachIndexed { i, (isLikely, w) ->
                        val header = when {
                            i == 0 && isLikely -> R.string.layout_import_widgets_likely
                            !isLikely && (i == 0 || shown[i - 1].first) && query.isBlank() -> R.string.layout_import_widgets_all
                            else -> null
                        }
                        if (header != null) {
                            item(key = "header-$header") {
                                Text(
                                    stringResource(header),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(vertical = 8.dp),
                                )
                            }
                        }
                        item(key = "${if (isLikely) "likely" else "all"}-${w.key}") {
                            WidgetRow(w) { onPick(w.key) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onRemove) { Text(stringResource(R.string.layout_import_remove)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

@Composable
private fun WidgetRow(widget: IndexedWidget, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val picture = widget.preview ?: widget.appIcon
        Box(Modifier.size(width = 72.dp, height = 48.dp), contentAlignment = Alignment.Center) {
            picture?.let { Image(it.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
        }
        Column(Modifier.weight(1f)) {
            Text(widget.label, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                stringResource(R.string.layout_import_widget_size, widget.appLabel, widget.defaultSpan.x, widget.defaultSpan.y),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun folderName(folder: DraftEntry.Folder): String = folder.name.ifEmpty { stringResource(R.string.layout_import_unnamed_folder) }
