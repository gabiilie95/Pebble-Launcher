package com.ilieinc.harborlauncher.layoutimport

import android.content.Context
import android.net.Uri
import android.util.Log
import com.android.launcher3.util.Executors.MODEL_EXECUTOR
import com.ilieinc.harborlauncher.layoutimport.core.Cell
import com.ilieinc.harborlauncher.layoutimport.core.LookDescriptor
import com.ilieinc.harborlauncher.layoutimport.core.MappedLayout
import com.ilieinc.harborlauncher.layoutimport.core.WidgetMatcher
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
        data class Done(val report: LayoutImportWriter.Report) : Phase
        data class Failed(val reason: Reason) : Phase
    }

    enum class Step { LOADING_APPS, READING_MEDIA, RECOGNIZING, MATCHING, ASKING_GEMINI, APPLYING }
    enum class Reason { NOTHING_READ, NO_LABELS, APPLY_FAILED }

    data class State(
        val phase: Phase = Phase.Idle,
        val columnsHint: Int? = null,
        val mode: LayoutImportWriter.Mode = LayoutImportWriter.Mode.REPLACE,
        val canUndo: Boolean = false,
        val gemini: GeminiMode = GeminiMode.ON_DEVICE,
        /** What the Gemini check did for the draft under review, if it ran. */
        val geminiOutcome: GeminiOutcome? = null,
    )

    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(
        State(
            canUndo = LayoutImportWriter.hasUndo(appContext),
            gemini = runCatching { GeminiMode.valueOf(prefs.getString(PREF_GEMINI, null) ?: "") }.getOrDefault(GeminiMode.ON_DEVICE),
        ),
    )
    private val gemini = ImportGemini(appContext)
    val state: StateFlow<State> = _state

    private var index: InstalledAppIndex? = null
    private var widgetIndex: InstalledWidgetIndex? = null
    private var analyzer: ScreenshotAnalyzer? = null
    private var recognized: List<ScreenshotAnalyzer.Recognized> = emptyList()

    val apps: InstalledAppIndex? get() = index
    val widgets: InstalledWidgetIndex? get() = widgetIndex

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

    /** Turning Gemini on (or allowing the cloud) while reviewing checks the current draft right away. */
    fun setGemini(mode: GeminiMode) {
        prefs.edit().putString(PREF_GEMINI, mode.name).apply()
        _state.update { it.copy(gemini = mode, geminiOutcome = if (mode == GeminiMode.OFF) null else it.geminiOutcome) }
        val draft = (_state.value.phase as? Phase.Review)?.draft ?: return
        if (mode != GeminiMode.OFF) scope.launch { setPhase(Phase.Review(askGemini(draft))) }
    }

    private suspend fun askGemini(draft: ImportDraft): ImportDraft {
        val mode = _state.value.gemini
        val apps = index ?: return draft
        if (mode == GeminiMode.OFF) return draft
        setPhase(Phase.Working(Step.ASKING_GEMINI))
        val (checked, outcome) = try {
            gemini.check(draft, mode, apps, widgetIndex)
        } catch (t: Throwable) {
            Log.w(TAG, "Gemini check failed", t)
            draft to GeminiOutcome.Failed
        }
        _state.update { it.copy(geminiOutcome = outcome) }
        return checked
    }

    private suspend fun rebuild() {
        val analyzer = analyzer ?: return
        setPhase(Phase.Working(Step.MATCHING))
        val draft = withContext(Dispatchers.Default) { analyzer.buildDraft(recognized, _state.value.columnsHint) }
            .let { matchWidgets(it) }
            .let { askGemini(it) }
        val hasItems = draft.pages.any { it.items.isNotEmpty() } || draft.dock.isNotEmpty()
        setPhase(if (hasItems) Phase.Review(draft) else Phase.Failed(Reason.NO_LABELS))
    }

    /**
     * Decides which installed widget each widget on the screenshots is, comparing it with the
     * previews of the widgets that can be its size; the rest wait for the user to pick.
     */
    private suspend fun matchWidgets(draft: ImportDraft): ImportDraft {
        val found = draft.pages.flatMap { page -> page.items.mapNotNull { it.second as? DraftEntry.Widget } }
        if (found.isEmpty()) return draft
        val index = widgetIndex ?: withContext(Dispatchers.Default) { InstalledWidgetIndex.load(appContext) }.also { widgetIndex = it }
        val sizes = found.map { it.span }.toSet()
        index.loadPreviews(appContext, index.widgets.filter { w -> sizes.any { WidgetMatcher.fits(it, w.candidate()) } })
        val candidates = index.widgets.map { it.candidate() }
        return withContext(Dispatchers.Default) {
            draft.copy(
                pages = draft.pages.map { page ->
                    page.copy(
                        items = page.items.map { (cell, entry) ->
                            if (entry !is DraftEntry.Widget || entry.widgetKey != null) return@map cell to entry
                            val look = entry.crop?.let { LookDescriptor.of(it.lookPixels()) }
                            val ranked = WidgetMatcher.rank(entry.span, entry.text, look, candidates)
                            val accepted = WidgetMatcher.accepted(ranked)
                            cell to entry.copy(
                                widgetKey = accepted?.candidate?.key,
                                confidence = accepted?.score ?: 0f,
                                suggestions = ranked.filter { it.sizeFits }.take(SUGGESTIONS).map { it.candidate.key },
                            )
                        },
                    )
                },
            )
        }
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

    /** Puts [entry] in an empty cell of a page. */
    fun addEntry(pageId: Int, cell: Cell, entry: DraftEntry) = editDraft { draft ->
        draft.editPage(pageId) { page -> page.copy(items = page.items.filterNot { it.first == cell } + (cell to entry)) }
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
                page.copy(items = page.items.filterNot { (_, e) -> (e is DraftEntry.App && e.appKey == null) || (e is DraftEntry.Widget && e.widgetKey == null) })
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
                val report = LayoutImportWriter.apply(appContext, layout, apps, widgetIndex, mode)
                _state.update { it.copy(phase = Phase.Done(report), canUndo = true) }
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

    /** Restarts the launcher, which loads the imported layout from the table. */
    fun showHomeScreen() = LayoutImportWriter.showImported(appContext)

    fun reset() {
        recognized = emptyList()
        _state.update { it.copy(phase = Phase.Idle, geminiOutcome = null) }
    }

    fun close() {
        analyzer?.close()
        scope.cancel()
    }

    private fun setPhase(phase: Phase) = _state.update { it.copy(phase = phase) }

    private companion object {
        const val TAG = "LayoutImport"

        /** Widgets offered first when the user picks one. */
        const val SUGGESTIONS = 12

        const val PREFS = "harbor_layout_import"
        const val PREF_GEMINI = "gemini"
    }
}
