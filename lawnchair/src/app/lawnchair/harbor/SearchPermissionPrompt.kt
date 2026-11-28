package app.lawnchair.harbor

import android.Manifest
import android.app.Activity
import android.content.Context
import app.lawnchair.preferences.PreferenceManager

/**
 * [Harbor] People results are on by default in search, but they need contacts access. The first time the
 * dock search bar opens search without that access, ask once. After that the switch in
 * Settings > Search is the way back.
 */
object SearchPermissionPrompt {
    private const val PREFS = "harbor_search"
    private const val KEY_ASKED_CONTACTS = "asked_contacts"

    suspend fun askForContactsOnce(activity: Activity) {
        if (!PreferenceManager.getInstance(activity).searchResultPeople.get()) return
        if (PermissionRequestActivity.hasPermissions(activity, Manifest.permission.READ_CONTACTS)) return
        val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_ASKED_CONTACTS, false)) return
        prefs.edit().putBoolean(KEY_ASKED_CONTACTS, true).apply()
        PermissionRequestActivity.requestRuntimePermissions(activity, Manifest.permission.READ_CONTACTS)
    }
}
