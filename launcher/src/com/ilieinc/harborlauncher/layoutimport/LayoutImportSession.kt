package com.ilieinc.harborlauncher.layoutimport

import android.content.Context
import android.net.Uri
import android.util.Log
import com.android.launcher3.util.Executors.MODEL_EXECUTOR
import com.ilieinc.harborlauncher.layoutimport.core.Cell
import com.ilieinc.harborlauncher.layoutimport.core.MappedLayout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** State and actions behind the "Import from screenshots" screen. */
class LayoutImportSession(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    sealed interface Phase {
        data object Idle : Phase
        data class Working(val step: Step) : Phase
        data class Review(val draft: ImportDraft) : Phase
        data class Done(val written: Int) : Phase
        data class Failed(val reason: Reason) : Phase
    }

    enum class Step { LOADING_APPS, READING_MEDIA, RECOGNIZING, MATCHING, APPLYING }
    enum class Reason { NOTHING_READ, NO_LABELS, APPLY_FAILED }

    data class State(
        val phase: Phase = Phase.Idle,
        val columnsHint: Int? = null,
        val mode: LayoutImportWriter.Mode = LayoutImportWriter.Mode.REPLACE,
        val canUndo: Boolean = false,
    )

    private val _state = MutableStateFlow(State(canUndo = LayoutImportWriter.hasUndo(appContext)))
    val state: StateFlow<State> = _state

    private var index: InstalledAppIndex? = null
    private var analyzer: ScreenshotAnalyzer? = null
    private var recognized: List<ScreenshotAnalyzer.Recognized> = emptyList()

    val apps: InstalledAppIndex? get() = index

    fun pick(uris: List<Uri>) {
        if (uris.isEmpty()) return
        scope.launch {
            try {
                setPhase(Phase.Working(Step.LOADING_APPS))
                val apps = index ?: withContext(MODEL_EXECUTOR.asCoroutineDispatcher()) {
                    // The icon cache only answers on the model thread.
                    InstalledAppIndex.load(appContext)
                }.also { index = it }
                val analyzer = analyzer ?: ScreenshotAnalyzer(apps).also { analyzer = it }
                setPhase(Phase.Working(Step.READING_MEDIA))
                val images = withContext(Dispatchers.IO) { MediaFrames.load(appContext, uris) }
                if (images.isEmpty()) return@launch setPhase(Phase.Failed(Reason.NOTHING_READ))
                setPhase(Phase.Working(Step.RECOGNIZING))
                recognized = images.map { analyzer.recognize(it) }
                rebuild()
            } catch (t: Throwable) {
                Log.e(TAG, "import failed", t)
                setPhase(Phase.Failed(Reason.NOTHING_READ))
            }
        }
    }

    /** Changing the column count re-reads the cached OCR, so it is quick. */
    fun setColumns(columns: Int?) {
        _state.update { it.copy(columnsHint = columns) }
        if (recognized.isNotEmpty()) scope.launch { rebuild() }
    }

    fun setMode(mode: LayoutImportWriter.Mode) = _state.update { it.copy(mode = mode) }

    private suspend fun rebuild() {
        val analyzer = analyzer ?: return
        setPhase(Phase.Working(Step.MATCHING))
        val draft = withContext(Dispatchers.Default) { analyzer.buildDraft(recognized, _state.value.columnsHint) }
        val hasItems = draft.pages.any { it.items.isNotEmpty() } || draft.dock.isNotEmpty()
        setPhase(if (hasItems) Phase.Review(draft) else Phase.Failed(Reason.NO_LABELS))
    }

    // ------------------------------------------------------------------ edits from the preview

    private fun editDraft(block: (ImportDraft) -> ImportDraft) = _state.update { s ->
        val review = s.phase as? Phase.Review ?: return@update s
        s.copy(phase = Phase.Review(block(review.draft)))
    }

    private fun ImportDraft.editPage(pageId: Int, block: (DraftPage) -> DraftPage) = copy(pages = pages.map { if (it.id == pageId) block(it) else it })

    fun setEntry(pageId: Int, cell: Cell, entry: DraftEntry?) = editDraft { draft ->
        draft.editPage(pageId) { page ->
            page.copy(items = page.items.mapNotNull { (c, e) -> if (c == cell) entry?.let { c to it } else c to e })
        }
    }

    fun setDockEntry(slot: Int, appKey: String?) = editDraft { draft ->
        val others = draft.dock.filter { it.first != slot }
        val entry = appKey?.let { slot to DraftEntry.App("", it, 1f) }
        draft.copy(dock = (others + listOfNotNull(entry)).sortedBy { it.first }, dockSlots = maxOf(draft.dockSlots, slot + 1))
    }

    /** Drops every item still waiting for the user to pick its app. */
    fun removeUnmatched() = editDraft { draft ->
        draft.copy(
            pages = draft.pages.map { page ->
                page.copy(items = page.items.filterNot { (_, e) -> e is DraftEntry.App && e.appKey == null })
            },
            dock = draft.dock.filterNot { it.second.appKey == null },
        )
    }

    fun setPageRole(pageId: Int, role: PageRole, folderId: String? = null) = editDraft { draft ->
        draft.editPage(pageId) { it.copy(role = role, folderId = folderId) }
    }

    // ------------------------------------------------------------------ apply / undo

    fun preview(draft: ImportDraft, onResult: (MappedLayout<ImportItem>) -> Unit) {
        scope.launch {
            val target = LayoutImportWriter.targetGrid(appContext, _state.value.mode)
            onResult(withContext(Dispatchers.Default) { draft.toLayout(target) })
        }
    }

    fun apply() {
        val draft = (_state.value.phase as? Phase.Review)?.draft ?: return
        val apps = index ?: return
        scope.launch {
            setPhase(Phase.Working(Step.APPLYING))
            try {
                val mode = _state.value.mode
                val layout = draft.toLayout(LayoutImportWriter.targetGrid(appContext, mode))
                val written = LayoutImportWriter.apply(appContext, layout, apps, mode)
                _state.update { it.copy(phase = Phase.Done(written), canUndo = true) }
                recognized = emptyList()
            } catch (t: Throwable) {
                Log.e(TAG, "applying the import failed", t)
                setPhase(Phase.Failed(Reason.APPLY_FAILED))
            }
        }
    }

    fun undo() {
        scope.launch {
            if (!LayoutImportWriter.undo(appContext)) {
                _state.update { it.copy(canUndo = LayoutImportWriter.hasUndo(appContext)) }
            }
        }
    }

    fun reset() {
        recognized = emptyList()
        setPhase(Phase.Idle)
    }

    fun close() {
        analyzer?.close()
        scope.cancel()
    }

    private fun setPhase(phase: Phase) = _state.update { it.copy(phase = phase) }

    private companion object {
        const val TAG = "LayoutImport"
    }
}
