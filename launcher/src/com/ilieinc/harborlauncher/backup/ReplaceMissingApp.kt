package com.ilieinc.harborlauncher.backup

import android.app.AlertDialog
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.TextView
import com.android.launcher3.Launcher
import com.android.launcher3.R
import com.android.launcher3.model.data.AppInfo
import com.android.launcher3.model.data.WorkspaceItemInfo
import com.android.launcher3.pm.UserCache
import com.android.launcher3.util.ApiWrapper
import com.android.launcher3.util.ItemInfoMatcher

/**
 * What tapping a placeholder for a synced app that is not on this phone does: get the app, use
 * another app on this phone instead (remembered on this phone only, see [MatchSystemApps]), or
 * remove the icon.
 */
object ReplaceMissingApp {

    /** Returns true when the click was a synced placeholder and is handled here. */
    @JvmStatic
    fun onPlaceholderClicked(v: View, info: WorkspaceItemInfo, launcher: Launcher): Boolean {
        if (!MissingAppPlaceholders.isSyncedPlaceholder(info)) return false
        val pkg = info.targetPackage ?: return false
        val label = info.title?.toString()?.takeIf { it.isNotBlank() } ?: pkg
        AlertDialog.Builder(launcher)
            .setTitle(launcher.getString(R.string.missing_app_title, label))
            .setMessage(R.string.missing_app_message)
            .setPositiveButton(R.string.missing_app_get) { _, _ ->
                val intent = ApiWrapper.INSTANCE.get(launcher).getMarketSearchIntent(pkg, info.user)
                launcher.startActivitySafely(v, intent, info)
            }
            .setNegativeButton(R.string.missing_app_use_another) { _, _ -> pickReplacement(launcher, info, pkg, label) }
            .setNeutralButton(R.string.missing_app_remove) { _, _ ->
                launcher.workspace.persistRemoveItemsByMatcher(
                    ItemInfoMatcher.ofPackages(setOf(pkg), info.user),
                    "user removed a synced app that is not on this device",
                )
            }
            .show()
        return true
    }

    private fun pickReplacement(launcher: Launcher, info: WorkspaceItemInfo, pkg: String, label: String) {
        val apps: List<AppInfo> = launcher.appsView.appsStore.apps
            .filter { it.user == info.user && it.componentName != null && it.componentName!!.packageName != pkg }
            .sortedBy { it.title?.toString()?.lowercase() ?: "" }
        if (apps.isEmpty()) return
        val iconSize = launcher.resources.getDimensionPixelSize(R.dimen.harbor_replace_app_icon_size)
        val padding = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 16f, launcher.resources.displayMetrics).toInt()
        val adapter = object : ArrayAdapter<AppInfo>(launcher, android.R.layout.simple_list_item_1, apps) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = super.getView(position, convertView, parent) as TextView
                val app = getItem(position)!!
                row.text = app.title
                row.gravity = Gravity.CENTER_VERTICAL
                row.compoundDrawablePadding = padding
                row.setCompoundDrawablesRelative(app.newIcon(launcher).apply { setBounds(0, 0, iconSize, iconSize) }, null, null, null)
                return row
            }
        }
        AlertDialog.Builder(launcher)
            .setTitle(launcher.getString(R.string.missing_app_pick_title, label))
            .setAdapter(adapter) { _, which ->
                val chosen = apps[which].componentName ?: return@setAdapter
                val serial = UserCache.INSTANCE.get(launcher).getSerialNumberForUser(info.user)
                MatchSystemApps.replaceOnThisDevice(launcher, pkg, serial, chosen)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
