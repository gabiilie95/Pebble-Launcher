package com.ilieinc.harborlauncher.backup

import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.AlarmClock
import android.provider.BaseColumns
import android.provider.MediaStore
import android.provider.Telephony
import android.telecom.TelecomManager
import android.util.Log
import com.android.launcher3.LauncherAppState
import com.android.launcher3.LauncherSettings.Favorites
import com.android.launcher3.pm.UserCache
import com.android.launcher3.util.Executors.MODEL_EXECUTOR
import com.ilieinc.harborlauncher.sync.core.SystemAppRoles
import com.ilieinc.harborlauncher.sync.core.SystemAppRoles.Component
import com.ilieinc.harborlauncher.sync.core.SystemAppRoles.Role
import org.json.JSONObject

/**
 * Matches system apps between phones of different brands in a sync group (see [SystemAppRoles]).
 *
 * - [prepareExport] runs on the copy of the layout that is sent to the group: items this device
 *   swapped get their original app back, and apps that fill a system role here are tagged with it.
 * - [afterRestore] runs on a layout being applied: missing role apps become this phone's app for the
 *   role, and missing apps the person already replaced on this phone get that replacement again.
 * - [replaceOnThisDevice] is the "Use another app" choice on a placeholder. It is remembered in a
 *   preferences file of its own that is not part of the synced backup, so it stays on this device.
 *
 * A swapped item's intent carries the app it replaced ([EXTRA_ORIGINAL_INTENT]), so the swap can be
 * undone on export and never reaches other devices, and the sync fingerprint ignores it.
 */
object MatchSystemApps {
    private const val TAG = "MatchSystemApps"

    /** Extra on a swapped item's intent: the `Intent.toUri(0)` of the app the layout really holds. */
    const val EXTRA_ORIGINAL_INTENT = "harbor.original_intent"

    /** Kept inside the layout database, so it is synced with the layout. */
    private const val TABLE = "harbor_app_roles"
    private const val COL_COMPONENT = "component"
    private const val COL_ROLE = "role"

    /** Device-local choices. Not one of the files [HarborBackup.getFiles] exports. */
    private const val PREFS = "harbor_app_swaps"
    private const val KEY_RULES = "rules"

    // ------------------------------------------------------------------ export

    /** Run on the exported copy of the layout database (never the live one), before icons are embedded. */
    fun prepareExport(context: Context, db: SQLiteDatabase) {
        runCatching {
            var reverted = 0
            readAppRows(db).forEach { row ->
                val original = originalIntentUri(row.intentUri)
                if (original != row.intentUri) {
                    db.update(Favorites.TABLE_NAME, ContentValues().apply { put(Favorites.INTENT, original) }, "${BaseColumns._ID} = ?", arrayOf(row.id.toString()))
                    reverted++
                }
            }
            val layout = readAppRows(db).mapNotNull { it.component }
            val holders = Role.entries.mapNotNull { role -> resolve(context, role)?.let { role to it } }.toMap()
            val tags = SystemAppRoles.tag(layout, holders, readTags(db))
            writeTags(db, tags)
            Log.d(TAG, "export: undid $reverted swaps, tagged ${tags.size} system apps")
        }.onFailure { Log.w(TAG, "could not prepare system apps for export", it) }
    }

    /**
     * The intent the layout really holds for an item: the original app of a swapped item, else
     * [intentUri] itself. Used by export and by the sync fingerprint.
     */
    @JvmStatic
    fun originalIntentUri(intentUri: String?): String? {
        if (intentUri == null || !intentUri.contains(EXTRA_ORIGINAL_INTENT)) return intentUri
        return runCatching { Intent.parseUri(intentUri, 0).getStringExtra(EXTRA_ORIGINAL_INTENT) }.getOrNull() ?: intentUri
    }

    // ------------------------------------------------------------------ restore

    /**
     * Run on the restored database after `RestoreDbTask.performRestore` and the work profile fix-up,
     * before missing apps are marked as placeholders. [skipIds] are work profile items, left alone.
     */
    fun afterRestore(context: Context, db: SQLiteDatabase, skipIds: Set<Long>) {
        runCatching {
            val user = Process.myUserHandle()
            val mainSerial = UserCache.INSTANCE.get(context).getSerialNumberForUser(user)
            val launcherApps = context.getSystemService(LauncherApps::class.java)
            val rows = readAppRows(db).filter { it.profileId == mainSerial && it.id !in skipIds }
            val byId = rows.associateBy { it.id }
            val swaps = SystemAppRoles.plan(
                rows = rows.mapNotNull { row -> row.component?.let { SystemAppRoles.Row(row.id, it) } },
                tags = readTags(db),
                isInstalled = { pkg -> runCatching { launcherApps.getActivityList(pkg, user).isNotEmpty() }.getOrDefault(true) },
                rules = readRules(context),
                resolve = { role -> resolve(context, role) },
            )
            swaps.forEach { swap ->
                val row = byId[swap.itemId] ?: return@forEach
                val values = ContentValues().apply {
                    put(Favorites.INTENT, swappedIntent(row.intentUri, swap.replacement.toComponentName()).toUri(0))
                    put(Favorites.RESTORED, 0)
                }
                db.update(Favorites.TABLE_NAME, values, "${BaseColumns._ID} = ?", arrayOf(swap.itemId.toString()))
            }
            Log.d(TAG, "restore: ${swaps.count { it.role != null }} system apps matched, ${swaps.count { it.role == null }} replaced by your choice")
        }.onFailure { Log.w(TAG, "could not match system apps", it) }
    }

    // ------------------------------------------------------------------ the person's own choice

    /**
     * Replaces the missing app [missing] with [replacement] on this device: every item of that app in
     * the profile [profileSerial] now opens [replacement], and later synced layouts get the same swap.
     */
    fun replaceOnThisDevice(context: Context, missing: String, profileSerial: Long, replacement: ComponentName) {
        saveRule(context, missing, replacement)
        MODEL_EXECUTOR.execute {
            runCatching {
                val model = LauncherAppState.getInstance(context).model
                val db = model.modelDbController.db
                readAppRows(db)
                    .filter { it.profileId == profileSerial && it.component?.pkg == missing }
                    .forEach { row ->
                        val values = ContentValues().apply {
                            put(Favorites.INTENT, swappedIntent(row.intentUri, replacement).toUri(0))
                            put(Favorites.RESTORED, 0)
                        }
                        db.update(Favorites.TABLE_NAME, values, "${BaseColumns._ID} = ?", arrayOf(row.id.toString()))
                    }
                model.forceReload()
            }.onFailure { Log.w(TAG, "could not replace $missing", it) }
        }
    }

    private fun swappedIntent(currentUri: String, replacement: ComponentName): Intent = Intent(Intent.ACTION_MAIN)
        .addCategory(Intent.CATEGORY_LAUNCHER)
        .setComponent(replacement)
        .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        // Swapping a swapped item keeps the very first app.
        .putExtra(EXTRA_ORIGINAL_INTENT, originalIntentUri(currentUri))

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun readRules(context: Context): Map<String, Component> = runCatching {
        val json = JSONObject(prefs(context).getString(KEY_RULES, null) ?: return emptyMap())
        json.keys().asSequence().mapNotNull { key -> Component.unflatten(json.optString(key))?.let { key to it } }.toMap()
    }.getOrDefault(emptyMap())

    private fun saveRule(context: Context, missing: String, replacement: ComponentName) {
        val json = runCatching { JSONObject(prefs(context).getString(KEY_RULES, null) ?: "{}") }.getOrDefault(JSONObject())
        json.put(missing, replacement.flattenToString())
        prefs(context).edit().putString(KEY_RULES, json.toString()).apply()
    }

    // ------------------------------------------------------------------ roles on this device

    /** The launcher entry of the app that fills [role] on this device, if there is one. */
    private fun resolve(context: Context, role: Role): Component? = runCatching {
        val pm = context.packageManager
        val pkg = when (role) {
            Role.PHONE -> context.getSystemService(TelecomManager::class.java)?.defaultDialerPackage
                ?: defaultPackage(pm, Intent(Intent.ACTION_DIAL))

            Role.MESSAGES -> Telephony.Sms.getDefaultSmsPackage(context)
                ?: defaultPackage(pm, selector(Intent.CATEGORY_APP_MESSAGING))

            Role.CAMERA -> defaultPackage(pm, Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))

            Role.BROWSER -> defaultPackage(pm, Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE))
                ?: defaultPackage(pm, selector(Intent.CATEGORY_APP_BROWSER))

            Role.CLOCK -> defaultPackage(pm, Intent(AlarmClock.ACTION_SHOW_ALARMS))

            Role.CONTACTS -> defaultPackage(pm, selector(Intent.CATEGORY_APP_CONTACTS))

            Role.GALLERY -> defaultPackage(pm, selector(Intent.CATEGORY_APP_GALLERY))

            Role.CALCULATOR -> defaultPackage(pm, selector(Intent.CATEGORY_APP_CALCULATOR))

            Role.CALENDAR -> defaultPackage(pm, selector(Intent.CATEGORY_APP_CALENDAR))

            Role.EMAIL -> defaultPackage(pm, selector(Intent.CATEGORY_APP_EMAIL))

            Role.FILES -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) defaultPackage(pm, selector(Intent.CATEGORY_APP_FILES)) else null

            Role.MUSIC -> defaultPackage(pm, selector(Intent.CATEGORY_APP_MUSIC))

            Role.MAPS -> defaultPackage(pm, selector(Intent.CATEGORY_APP_MAPS))
        } ?: return null
        val entries = context.getSystemService(LauncherApps::class.java).getActivityList(pkg, Process.myUserHandle())
        val entry = entries.firstOrNull() ?: return null
        Component(pkg, entry.componentName.className)
    }.getOrNull()

    private fun selector(category: String) = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, category)

    /** The package that handles [intent] by default; when only the chooser would, the first system app that can. */
    private fun defaultPackage(pm: PackageManager, intent: Intent): String? {
        val default = pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        if (default != null && default != "android") return default
        val candidates: List<ResolveInfo> = pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        return (candidates.firstOrNull { it.activityInfo.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0 } ?: candidates.firstOrNull())
            ?.activityInfo?.packageName
    }

    // ------------------------------------------------------------------ database

    private class AppRow(val id: Long, val intentUri: String, val profileId: Long) {
        val component: Component? = runCatching { Intent.parseUri(intentUri, 0).component }.getOrNull()
            ?.let { Component(it.packageName, it.className) }
    }

    private fun Component.toComponentName() = ComponentName(pkg, cls)

    private fun readAppRows(db: SQLiteDatabase): List<AppRow> = db.query(
        Favorites.TABLE_NAME,
        arrayOf(BaseColumns._ID, Favorites.INTENT, Favorites.PROFILE_ID),
        "${Favorites.ITEM_TYPE} = ?",
        arrayOf(Favorites.ITEM_TYPE_APPLICATION.toString()),
        null,
        null,
        null,
    ).use { c ->
        val rows = mutableListOf<AppRow>()
        while (c.moveToNext()) {
            val uri = c.getString(1) ?: continue
            rows += AppRow(c.getLong(0), uri, c.getLong(2))
        }
        rows
    }

    private fun readTags(db: SQLiteDatabase): Map<String, Role> = runCatching {
        db.query(TABLE, arrayOf(COL_COMPONENT, COL_ROLE), null, null, null, null, null).use { c ->
            val out = mutableMapOf<String, Role>()
            while (c.moveToNext()) {
                val key = c.getString(0) ?: continue
                Role.fromKey(c.getString(1))?.let { out[key] = it }
            }
            out
        }
    }.getOrDefault(emptyMap()) // Layouts from before this change have no table.

    private fun writeTags(db: SQLiteDatabase, tags: Map<String, Role>) {
        db.execSQL("CREATE TABLE IF NOT EXISTS $TABLE ($COL_COMPONENT TEXT PRIMARY KEY, $COL_ROLE TEXT NOT NULL)")
        db.delete(TABLE, null, null)
        tags.forEach { (component, role) ->
            db.insert(
                TABLE,
                null,
                ContentValues().apply {
                    put(COL_COMPONENT, component)
                    put(COL_ROLE, role.key)
                },
            )
        }
    }
}
