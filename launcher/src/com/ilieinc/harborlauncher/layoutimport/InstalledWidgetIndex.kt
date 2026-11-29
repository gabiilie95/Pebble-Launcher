package com.ilieinc.harborlauncher.layoutimport

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.pm.LauncherApps
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.os.UserHandle
import android.util.Log
import android.view.View
import android.widget.FrameLayout
import android.widget.RemoteViews
import androidx.core.graphics.drawable.toBitmap
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.pm.UserCache
import com.android.launcher3.widget.DatabaseWidgetPreviewLoader
import com.android.launcher3.widget.LauncherAppWidgetProviderInfo
import com.ilieinc.harborlauncher.layoutimport.core.LookDescriptor
import com.ilieinc.harborlauncher.layoutimport.core.Span
import com.ilieinc.harborlauncher.layoutimport.core.WidgetCandidate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One installed widget, with what the importer needs to match, show and place it. */
class IndexedWidget(
    val key: String,
    val info: LauncherAppWidgetProviderInfo,
    val user: UserHandle,
    val label: String,
    val appLabel: String,
    val appIcon: Bitmap?,
) {
    val minSpan = Span(info.minSpanX.coerceAtLeast(1), info.minSpanY.coerceAtLeast(1))
    val maxSpan = Span(maxOf(info.maxSpanX, minSpan.x), maxOf(info.maxSpanY, minSpan.y))

    /** The size it takes when added from the widget picker. */
    val defaultSpan = Span(info.spanX.coerceAtLeast(1), info.spanY.coerceAtLeast(1))

    /** The widget's preview as the app ships it, rendered once on demand. */
    @Volatile
    var preview: Bitmap? = null
        internal set

    @Volatile
    var look: LookDescriptor? = null
        internal set

    @Volatile
    internal var previewTried = false

    fun candidate() = WidgetCandidate(key, label, appLabel, minSpan, maxSpan, look)
}

/** Every widget installed on the device, in every profile, built once per import session. */
class InstalledWidgetIndex private constructor(val widgets: List<IndexedWidget>) {
    private val byKey = widgets.associateBy { it.key }

    operator fun get(key: String): IndexedWidget? = byKey[key]

    /**
     * Renders the previews of [which] (on the main thread where the preview is a layout, as views
     * are inflated there), so they can be compared with widgets on the screenshots.
     */
    suspend fun loadPreviews(context: Context, which: List<IndexedWidget>) {
        for (widget in which) {
            if (widget.previewTried) continue
            widget.previewTried = true
            val bitmap = try {
                renderPreview(context, widget)
            } catch (t: Throwable) {
                Log.w(TAG, "no preview for ${widget.key}", t)
                null
            } ?: continue
            widget.preview = bitmap
            widget.look = LookDescriptor.of(bitmap.lookPixels())
        }
    }

    private suspend fun renderPreview(context: Context, widget: IndexedWidget): Bitmap? {
        val info = widget.info
        val width = PREVIEW_CELL_PX * widget.defaultSpan.x
        val height = PREVIEW_CELL_PX * widget.defaultSpan.y
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && info.previewLayout != Resources.ID_NULL && widget.user == android.os.Process.myUserHandle()) {
            val fromLayout = withContext(Dispatchers.Main) {
                runCatching {
                    val parent = FrameLayout(context)
                    val view = RemoteViews(info.provider.packageName, info.previewLayout).apply(context, parent)
                    view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                    view.layout(0, 0, width, height)
                    Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
                }.getOrNull()
            }
            if (fromLayout != null) return fromLayout
        }
        if (info.previewImage != 0) {
            info.loadPreviewImage(context, 0)?.let { return it.toBitmap(config = Bitmap.Config.ARGB_8888) }
        }
        // No preview: the launcher draws a placeholder with the app's icon, which still shows its colours.
        val profile = InvariantDeviceProfile.INSTANCE.get(context).getDeviceProfile(context)
        return DatabaseWidgetPreviewLoader(context, profile).generateWidgetPreview(info, width, null)
    }

    companion object {
        private const val TAG = "InstalledWidgetIndex"
        private const val PREVIEW_CELL_PX = 160

        fun keyOf(info: LauncherAppWidgetProviderInfo, serial: Long) = "${info.provider.flattenToString()}#$serial"

        fun load(context: Context): InstalledWidgetIndex {
            val manager = AppWidgetManager.getInstance(context)
            val launcherApps = context.getSystemService(LauncherApps::class.java)
            val userCache = UserCache.INSTANCE.get(context)
            val pm = context.packageManager
            val widgets = userCache.userProfiles.flatMap { user ->
                val serial = userCache.getSerialNumberForUser(user)
                val providers = try {
                    manager.getInstalledProvidersForProfile(user)
                } catch (e: SecurityException) {
                    Log.w(TAG, "cannot list widgets for $user", e)
                    emptyList()
                }
                providers.mapNotNull { provider ->
                    try {
                        val info = LauncherAppWidgetProviderInfo.fromProviderInfo(context, provider)
                        val app = launcherApps.getApplicationInfo(info.provider.packageName, 0, user)
                        IndexedWidget(
                            key = keyOf(info, serial),
                            info = info,
                            user = user,
                            label = info.loadLabel(pm).orEmpty(),
                            appLabel = pm.getApplicationLabel(app).toString(),
                            appIcon = runCatching { pm.getApplicationIcon(app).toBitmap(96, 96, Bitmap.Config.ARGB_8888) }.getOrNull(),
                        )
                    } catch (t: Throwable) {
                        Log.w(TAG, "skipping widget ${provider.provider}", t)
                        null
                    }
                }
            }
            return InstalledWidgetIndex(widgets.sortedWith(compareBy({ it.appLabel.lowercase() }, { it.label.lowercase() })))
        }
    }
}

/** This bitmap stretched to the square [LookDescriptor] expects, as ARGB pixels. */
internal fun Bitmap.lookPixels(): IntArray {
    val size = LookDescriptor.SIZE
    val source = if (config == Bitmap.Config.HARDWARE) copy(Bitmap.Config.ARGB_8888, false) else this
    val scaled = Bitmap.createScaledBitmap(source, size, size, true)
    val pixels = IntArray(size * size)
    scaled.getPixels(pixels, 0, size, 0, 0, size, size)
    if (scaled !== source) scaled.recycle()
    if (source !== this) source.recycle()
    return pixels
}
