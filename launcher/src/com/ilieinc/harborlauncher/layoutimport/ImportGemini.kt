package com.ilieinc.harborlauncher.layoutimport

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.content
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.ImagePart
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import com.ilieinc.harborlauncher.layoutimport.core.Box
import com.ilieinc.harborlauncher.layoutimport.core.Cell
import com.ilieinc.harborlauncher.layoutimport.core.CheckItem
import com.ilieinc.harborlauncher.layoutimport.core.GeminiCheck
import com.ilieinc.harborlauncher.sync.FirebaseConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Whether the import asks Gemini about the items the matcher is unsure of. */
enum class GeminiMode {
    OFF,

    /** Gemini Nano on this phone; the screenshots stay on the phone. */
    ON_DEVICE,

    /** Gemini Nano when this phone has it, otherwise Gemini in the cloud (the screenshots are sent to Google). */
    ON_DEVICE_OR_CLOUD,
}

/** What the last Gemini check did, for the review screen. */
sealed interface GeminiOutcome {
    /** [changed] items got an app or widget from Gemini, out of [asked]. */
    data class Checked(val asked: Int, val changed: Int, val cloud: Boolean) : GeminiOutcome

    /** Nothing was unsure, so Gemini was not asked. */
    data object NothingToCheck : GeminiOutcome

    /** Gemini Nano is being downloaded to this phone; the next import can use it. */
    data object Downloading : GeminiOutcome

    /** This phone has no Gemini Nano, and the cloud is not allowed (or Firebase is not set up). */
    data object Unavailable : GeminiOutcome

    data object Failed : GeminiOutcome
}

/**
 * The optional second pass of the import. For each page, the items the matcher is unsure about are
 * boxed and numbered on the screenshot, and Gemini picks, for each, one of the few apps or widgets
 * the matcher thought likeliest ([GeminiCheck]). Its picks are marked so the review screen can show
 * them; the user still confirms everything.
 */
class ImportGemini(private val context: Context) {
    private interface Backend {
        val cloud: Boolean
        suspend fun ask(image: Bitmap, prompt: String): String?
    }

    private class Nano : Backend {
        private val model = Generation.getClient()
        private var imagesWork = true
        override val cloud = false

        override suspend fun ask(image: Bitmap, prompt: String): String? {
            if (imagesWork) {
                try {
                    return model.generateContent(generateContentRequest(ImagePart(image), TextPart(prompt)) { temperature = 0f }).candidates.firstOrNull()?.text
                } catch (t: Throwable) {
                    // Older Nano versions take text only; the names alone still help.
                    Log.w(TAG, "Gemini Nano did not take the image, asking with text only", t)
                    imagesWork = false
                }
            }
            return model.generateContent(generateContentRequest(TextPart(prompt)) { temperature = 0f }).candidates.firstOrNull()?.text
        }
    }

    private class Cloud : Backend {
        private val model = Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(modelName = CLOUD_MODEL)
        override val cloud = true

        override suspend fun ask(image: Bitmap, prompt: String): String? = model.generateContent(
            content {
                image(image)
                text(prompt)
            },
        ).text
    }

    private sealed interface Choice {
        class Use(val backend: Backend) : Choice
        data object Downloading : Choice
        data object Unavailable : Choice
    }

    private suspend fun backend(mode: GeminiMode): Choice {
        if (mode == GeminiMode.OFF) return Choice.Unavailable
        val nanoStatus = try {
            Generation.getClient().checkStatus()
        } catch (t: Throwable) {
            Log.w(TAG, "cannot check Gemini Nano", t)
            FeatureStatus.UNAVAILABLE
        }
        if (nanoStatus == FeatureStatus.AVAILABLE) return Choice.Use(Nano())
        if (nanoStatus == FeatureStatus.DOWNLOADABLE) startNanoDownload()
        if (mode == GeminiMode.ON_DEVICE_OR_CLOUD && FirebaseConfig.ensureInitialized(context)) {
            return try {
                Choice.Use(Cloud())
            } catch (t: Throwable) {
                Log.w(TAG, "cannot use cloud Gemini", t)
                Choice.Unavailable
            }
        }
        return if (nanoStatus == FeatureStatus.DOWNLOADABLE || nanoStatus == FeatureStatus.DOWNLOADING) Choice.Downloading else Choice.Unavailable
    }

    /** Gemini Nano downloads in the background (system-managed); the next check can use it. */
    private fun startNanoDownload() {
        if (downloadStarted) return
        downloadStarted = true
        downloadScope.launch {
            runCatching { Generation.getClient().download().collect { } }
                .onFailure { Log.w(TAG, "Gemini Nano download failed", it) }
        }
    }

    /** Asks Gemini about [draft]'s unsure items and returns the draft with its picks applied. */
    suspend fun check(draft: ImportDraft, mode: GeminiMode, apps: InstalledAppIndex, widgets: InstalledWidgetIndex?): Pair<ImportDraft, GeminiOutcome> {
        val asks = draft.pages.filter { it.role == PageRole.HOME && it.preview != null }
            .map { page -> page to questions(draft, page, apps, widgets) }
            .filter { it.second.isNotEmpty() }
        if (asks.isEmpty()) return draft to GeminiOutcome.NothingToCheck
        val backend = when (val choice = backend(mode)) {
            is Choice.Use -> choice.backend
            Choice.Downloading -> return draft to GeminiOutcome.Downloading
            Choice.Unavailable -> return draft to GeminiOutcome.Unavailable
        }
        var result = draft
        var asked = 0
        var changed = 0
        var answered = false
        for ((page, questions) in asks) {
            val items = questions.map { it.item }
            val image = annotated(page.preview!!, questions)
            val answer = try {
                withTimeoutOrNull(PAGE_TIMEOUT_MS) { backend.ask(image, GeminiCheck.prompt(items)) }
            } catch (t: Throwable) {
                Log.w(TAG, "Gemini check failed on page ${page.id}", t)
                null
            } finally {
                image.recycle()
            }
            asked += items.size
            if (answer == null) continue
            answered = true
            val picks = GeminiCheck.parse(answer, items)
            for (q in questions) {
                val pick = picks[q.item.number] ?: continue
                val key = q.keys[pick]
                if (key == q.currentKey) continue
                result = q.apply(result, key)
                changed++
            }
        }
        if (!answered) return draft to GeminiOutcome.Failed
        return result to GeminiOutcome.Checked(asked, changed, backend.cloud)
    }

    /** One numbered box on a page, with the keys behind its options and how to apply a pick. */
    private class Question(val item: CheckItem, val box: Box, val keys: List<String>, val currentKey: String?, val apply: (ImportDraft, String) -> ImportDraft)

    private fun questions(draft: ImportDraft, page: DraftPage, apps: InstalledAppIndex, widgets: InstalledWidgetIndex?): List<Question> {
        val questions = ArrayList<Question>()
        fun number() = questions.size + 1
        for ((cell, entry) in page.items) {
            val box = page.boxes[cell] ?: continue
            when (entry) {
                is DraftEntry.App -> {
                    if (entry.appKey != null && entry.confidence >= SURE) continue
                    val keys = (listOfNotNull(entry.appKey) + entry.suggestions).distinct().filter { apps[it] != null }.take(GeminiCheck.MAX_OPTIONS)
                    if (keys.size < 2 && entry.appKey != null) continue
                    if (keys.isEmpty()) continue
                    val item = CheckItem(number(), CheckItem.Kind.APP, label = entry.label, options = keys.map { apps[it]!!.label }, current = entry.appKey?.let(keys::indexOf))
                    questions += Question(item, box, keys, entry.appKey) { d, key -> d.setPageEntry(page.id, cell, entry.copy(appKey = key, byGemini = true)) }
                }

                is DraftEntry.Widget -> {
                    if (widgets == null || (entry.widgetKey != null && entry.confidence >= SURE)) continue
                    val keys = (listOfNotNull(entry.widgetKey) + entry.suggestions).distinct().filter { widgets[it] != null }.take(GeminiCheck.MAX_OPTIONS)
                    if (keys.isEmpty()) continue
                    val options = keys.map { key -> widgets[key]!!.let { w -> if (w.label.isBlank() || w.label == w.appLabel) w.appLabel else "${w.appLabel}: ${w.label}" } }
                    val item = CheckItem(number(), CheckItem.Kind.WIDGET, text = entry.text, span = entry.span, options = options, current = entry.widgetKey?.let(keys::indexOf))
                    questions += Question(item, box, keys, entry.widgetKey) { d, key -> d.setPageEntry(page.id, cell, entry.copy(widgetKey = key, byGemini = true)) }
                }

                is DraftEntry.Folder -> Unit
            }
        }
        if (page.id == draft.dockPageId) {
            for ((slot, entry) in draft.dock) {
                if (entry.appKey != null && entry.confidence >= SURE) continue
                val box = draft.dockBoxes[slot] ?: continue
                val keys = (listOfNotNull(entry.appKey) + entry.suggestions).distinct().filter { apps[it] != null }.take(GeminiCheck.MAX_OPTIONS)
                if (keys.size < 2) continue
                val item = CheckItem(number(), CheckItem.Kind.DOCK_APP, options = keys.map { apps[it]!!.label }, current = entry.appKey?.let(keys::indexOf))
                questions += Question(item, box, keys, entry.appKey) { d, key -> d.copy(dock = d.dock.map { if (it.first == slot) slot to entry.copy(appKey = key, byGemini = true) else it }) }
            }
        }
        return questions
    }

    /** The screenshot with each question's box outlined and numbered, as Gemini sees it. */
    private fun annotated(preview: Bitmap, questions: List<Question>): Bitmap {
        val image = preview.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(image)
        val stroke = image.width / 160f + 1f
        val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = stroke
            color = Color.RED
        }
        val tag = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.RED }
        val digits = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = image.width / 22f
            isFakeBoldText = true
        }
        for (q in questions) {
            val r = RectF(q.box.left * image.width, q.box.top * image.height, q.box.right * image.width, q.box.bottom * image.height)
            canvas.drawRect(r, outline)
            val label = q.item.number.toString()
            val w = digits.measureText(label) + stroke * 3
            val h = digits.textSize + stroke * 2
            canvas.drawRect(r.left, r.top, r.left + w, r.top + h, tag)
            canvas.drawText(label, r.left + stroke * 1.5f, r.top + h - stroke * 1.5f, digits)
        }
        return image
    }

    private fun ImportDraft.setPageEntry(pageId: Int, cell: Cell, entry: DraftEntry) = copy(
        pages = pages.map { page ->
            if (page.id != pageId) page else page.copy(items = page.items.map { (c, e) -> if (c == cell) c to entry else c to e })
        },
    )

    private companion object {
        const val TAG = "ImportGemini"

        /** Matches at least this confident are not asked about. */
        const val SURE = 0.85f

        const val PAGE_TIMEOUT_MS = 45_000L

        /** The cloud model, through Firebase AI Logic with the Gemini Developer API. */
        const val CLOUD_MODEL = "gemini-flash-latest"

        private var downloadStarted = false
        private val downloadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
