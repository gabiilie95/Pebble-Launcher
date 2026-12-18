package com.ilieinc.harborlauncher.tv.apps

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.database.Cursor
import android.media.tv.TvContract
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import com.ilieinc.harborlauncher.tv.core.WatchNextEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Reads the TV's Watch Next list (`TvContract.WatchNextPrograms`), where apps such as Wholphin publish what you are
 * in the middle of. Reading other apps' entries needs the runtime permission READ_TV_LISTINGS; without it the list
 * is empty. A launcher can read the list but not change other apps' entries.
 */
class WatchNextSource(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var observing = false

    private val _entries = MutableStateFlow<List<WatchNextEntry>>(emptyList())
    val entries: StateFlow<List<WatchNextEntry>> = _entries

    private val _allowed = MutableStateFlow(isAllowed())
    val allowed: StateFlow<Boolean> = _allowed

    fun isAllowed(): Boolean = ContextCompat.checkSelfPermission(appContext, PERMISSION) == PackageManager.PERMISSION_GRANTED

    /** Reloads the list, and starts following its changes once the permission is there. */
    fun refresh() {
        _allowed.value = isAllowed()
        if (!_allowed.value) {
            _entries.value = emptyList()
            return
        }
        observe()
        scope.launch { _entries.value = load() }
    }

    private fun observe() {
        if (observing) return
        observing = runCatching {
            appContext.contentResolver.registerContentObserver(
                TvContract.WatchNextPrograms.CONTENT_URI,
                true,
                object : ContentObserver(Handler(Looper.getMainLooper())) {
                    override fun onChange(selfChange: Boolean) {
                        scope.launch { _entries.value = load() }
                    }
                },
            )
        }.isSuccess
    }

    /** Queries without a selection (the provider refuses one from other apps) and filters in [WatchNextRules]. */
    private fun load(): List<WatchNextEntry> = try {
        appContext.contentResolver.query(TvContract.WatchNextPrograms.CONTENT_URI, null, null, null, null)?.use { cursor ->
            buildList { while (cursor.moveToNext()) cursor.toEntry()?.let(::add) }
        }.orEmpty()
    } catch (e: Exception) {
        // SecurityException without the permission; some TVs have no TV provider at all.
        Log.w(TAG, "Watch Next is not readable", e)
        emptyList()
    }

    private fun Cursor.toEntry(): WatchNextEntry? {
        fun str(column: String) = getColumnIndex(column).takeIf { it >= 0 && !isNull(it) }?.let(::getString)
        fun long(column: String) = getColumnIndex(column).takeIf { it >= 0 && !isNull(it) }?.let(::getLong)
        val pkg = str("package_name") ?: return null
        return WatchNextEntry(
            id = long("_id") ?: return null,
            packageName = pkg,
            title = str("title") ?: return null,
            episodeTitle = str("episode_title"),
            season = str("season_display_number"),
            episode = str("episode_display_number"),
            posterUri = str("poster_art_uri") ?: str("thumbnail_uri"),
            posterAspect = long("poster_art_aspect_ratio")?.toInt() ?: 0,
            intentUri = str("intent_uri"),
            lastEngagementMs = long("last_engagement_time_utc_millis") ?: 0L,
            positionMs = long("last_playback_position_millis") ?: 0L,
            durationMs = long("duration_millis") ?: 0L,
            type = long("watch_next_type")?.toInt() ?: WatchNextEntry.TYPE_CONTINUE,
            browsable = (long("browsable") ?: 1L) != 0L,
        )
    }

    /**
     * Opens the entry where the app said to, or else the app itself. The published intent is only trusted to open the
     * publishing app: it is pinned to that package and stripped of URI permission grants.
     */
    fun open(context: Context, entry: WatchNextEntry): Boolean {
        val intent = entry.intentUri?.let { runCatching { Intent.parseUri(it, Intent.URI_INTENT_SCHEME) }.getOrNull() }
            ?.takeIf { (it.component?.packageName ?: it.`package` ?: entry.packageName) == entry.packageName }
            ?.apply {
                setPackage(entry.packageName)
                selector = null
                flags = flags and GRANT_FLAGS.inv()
            }
            ?: context.packageManager.getLeanbackLaunchIntentForPackage(entry.packageName)
            ?: context.packageManager.getLaunchIntentForPackage(entry.packageName)
            ?: return false
        return runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    }

    companion object {
        const val PERMISSION = "android.permission.READ_TV_LISTINGS"
        private const val GRANT_FLAGS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
        private const val TAG = "HarborWatchNext"
    }
}
