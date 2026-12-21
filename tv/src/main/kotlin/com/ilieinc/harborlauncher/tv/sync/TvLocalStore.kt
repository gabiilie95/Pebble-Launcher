package com.ilieinc.harborlauncher.tv.sync

import android.content.Context
import com.ilieinc.harborlauncher.tv.core.TvState
import java.io.File
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/**
 * What this TV keeps on its own: its home screen state, the state it last synced (the merge base) and the cached
 * wallpaper photo. Kept as JSON in a preferences file.
 */
class TvLocalStore(context: Context) {
    private val prefs = context.getSharedPreferences("harbor_tv", Context.MODE_PRIVATE)
    private val wallpaperFile = File(context.filesDir, "tv/wallpaper.img")

    // [Harbor] Existing TVs already have a device ID. Only new installs opt into the guide.
    var setupPending: Boolean
        get() = prefs.getBoolean("setup_pending", false)
        set(value) = prefs.edit().putBoolean("setup_pending", value).apply()

    val deviceId: String = prefs.getString(KEY_DEVICE_ID, null) ?: UUID.randomUUID().toString().also {
        prefs.edit().putString(KEY_DEVICE_ID, it).putBoolean("setup_pending", true).apply()
    }

    var baseOwner: String?
        get() = prefs.getString("base_owner", null)
        set(value) = prefs.edit().putString("base_owner", value).apply()

    var state: TvState
        get() = readState(KEY_STATE) ?: TvState()
        set(value) = prefs.edit().putString(KEY_STATE, JSONObject(value.toMap()).toString()).apply()

    /** The state this TV last agreed with the cloud on; null before the first sync in the current group. */
    var base: TvState?
        get() = readState(KEY_BASE)
        set(value) = prefs.edit().apply {
            if (value == null) remove(KEY_BASE) else putString(KEY_BASE, JSONObject(value.toMap()).toString())
        }.apply()

    val lastSyncedAtMs: Long get() = prefs.getLong(KEY_LAST_SYNC, 0L)

    /** A process restart must never pair a new base with an older working layout. */
    fun saveSynced(base: TvState, state: TvState, now: Long) {
        prefs.edit()
            .putString(KEY_BASE, JSONObject(base.toMap()).toString())
            .putString(KEY_STATE, JSONObject(state.toMap()).toString())
            .putLong(KEY_LAST_SYNC, now)
            .apply()
    }

    /** The hash of the wallpaper photo on this TV, so an unchanged one is not downloaded or uploaded again. */
    var wallpaperSha: String?
        get() = prefs.getString(KEY_WALLPAPER_SHA, null)?.takeIf { wallpaperFile.exists() }
        set(value) = prefs.edit().putString(KEY_WALLPAPER_SHA, value).apply()

    fun readWallpaper(): ByteArray? = wallpaperFile.takeIf { it.exists() }?.readBytes()

    fun saveWallpaper(sha: String, bytes: ByteArray) {
        wallpaperFile.parentFile?.mkdirs()
        val tmp = File(wallpaperFile.parentFile, "wallpaper.tmp")
        tmp.writeBytes(bytes)
        tmp.renameTo(wallpaperFile)
        wallpaperSha = sha
    }

    fun clearWallpaper() {
        wallpaperFile.delete()
        wallpaperSha = null
    }

    private fun readState(key: String): TvState? = prefs.getString(key, null)?.let { json ->
        runCatching { TvState.fromMap(JSONObject(json).toPlainMap()) }.getOrNull()
    }

    private companion object {
        const val KEY_DEVICE_ID = "device_id"
        const val KEY_STATE = "state"
        const val KEY_BASE = "base"
        const val KEY_LAST_SYNC = "last_synced"
        const val KEY_WALLPAPER_SHA = "wallpaper_sha"
    }
}

/** A JSON object as the maps and lists [TvState.fromMap] reads. */
internal fun JSONObject.toPlainMap(): Map<String, Any?> = keys().asSequence().associateWith { plain(get(it)) }

private fun plain(value: Any?): Any? = when (value) {
    is JSONObject -> value.toPlainMap()
    is JSONArray -> (0 until value.length()).map { plain(value.get(it)) }
    JSONObject.NULL -> null
    else -> value
}
