package com.ilieinc.harborlauncher

import android.Manifest
import android.app.Activity
import android.content.Context
import android.os.Build
import com.ilieinc.harborlauncher.preferences.PreferenceManager
import com.ilieinc.harborlauncher.util.FileAccessManager

/**
 * [Harbor] People and file results are on by default in search, but they need contacts and media access.
 * The first time the dock search bar opens search, ask once for whatever is missing. Every prompt can be
 * declined; search then simply leaves those results out. All files access (documents, downloads) is never
 * prompted here: it stays an opt-in under Settings > Search > Files.
 */
object SearchPermissionPrompt {
    private const val PREFS = "harbor_search"
    private const val KEY_ASKED_CONTACTS = "asked_contacts"
    private const val KEY_ASKED_MEDIA = "asked_media"

    suspend fun askOnce(activity: Activity) {
        val searchPrefs = PreferenceManager.getInstance(activity)
        val asked = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val toRequest = mutableListOf<String>()
        val newlyAsked = mutableListOf<String>()

        if (searchPrefs.searchResultPeople.get() && !asked.getBoolean(KEY_ASKED_CONTACTS, false)) {
            toRequest += Manifest.permission.READ_CONTACTS
            newlyAsked += KEY_ASKED_CONTACTS
        }
        if (searchPrefs.searchResultFilesToggle.get() && !asked.getBoolean(KEY_ASKED_MEDIA, false)) {
            toRequest += mediaPermissions(
                visualMedia = searchPrefs.searchResultVisualMedia.get() || searchPrefs.searchResultAllFiles.get(),
                audio = searchPrefs.searchResultAudio.get() || searchPrefs.searchResultAllFiles.get(),
            )
            newlyAsked += KEY_ASKED_MEDIA
        }
        if (newlyAsked.isEmpty()) return

        asked.edit().apply { newlyAsked.forEach { putBoolean(it, true) } }.apply()
        val missing = toRequest.filterNot { PermissionRequestActivity.hasPermissions(activity, it) }
        if (missing.isEmpty()) return
        PermissionRequestActivity.requestRuntimePermissions(activity, *missing.toTypedArray())
        FileAccessManager.getInstance(activity).refresh()
    }

    private fun mediaPermissions(visualMedia: Boolean, audio: Boolean): List<String> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        buildList {
            if (visualMedia) {
                add(Manifest.permission.READ_MEDIA_IMAGES)
                add(Manifest.permission.READ_MEDIA_VIDEO)
            }
            if (audio) add(Manifest.permission.READ_MEDIA_AUDIO)
        }
    } else if (visualMedia || audio) {
        listOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    } else {
        emptyList()
    }
}
