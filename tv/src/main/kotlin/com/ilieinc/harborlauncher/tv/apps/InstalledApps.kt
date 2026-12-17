package com.ilieinc.harborlauncher.tv.apps

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import com.ilieinc.harborlauncher.tv.core.TvApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** One app the TV can open, with the artwork the home screen shows for it. */
data class LaunchableApp(
    val packageName: String,
    val label: String,
    val component: ComponentName,
    /** True when the app has a TV launcher entry; phone apps that were sideloaded do not. */
    val isTvApp: Boolean,
    /** The app's 16:9 TV banner, when it has one. */
    val banner: ImageBitmap?,
    val icon: ImageBitmap,
) {
    val tvApp: TvApp get() = TvApp(packageName, label)
}

/**
 * The apps installed on this TV: those with a TV launcher entry (LEANBACK_LAUNCHER), plus ordinary launcher entries of
 * apps that have none, so sideloaded apps can still be opened. Reloads when apps are installed, updated or removed.
 */
class InstalledApps(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _apps = MutableStateFlow<List<LaunchableApp>>(emptyList())
    val apps: StateFlow<List<LaunchableApp>> = _apps

    fun start() {
        reload()
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = reload()
        }
        ContextCompat.registerReceiver(appContext, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    fun reload() {
        scope.launch { _apps.value = load() }
    }

    private fun load(): List<LaunchableApp> {
        val pm = appContext.packageManager
        val own = appContext.packageName
        fun query(category: String) = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(category), 0)
            .filter { it.activityInfo.packageName != own && it.activityInfo.enabled }
        val tv = query(Intent.CATEGORY_LEANBACK_LAUNCHER).distinctBy { it.activityInfo.packageName }
        val tvPackages = tv.map { it.activityInfo.packageName }.toSet()
        val phone = query(Intent.CATEGORY_LAUNCHER).filter { it.activityInfo.packageName !in tvPackages }.distinctBy { it.activityInfo.packageName }
        return (tv.map { it to true } + phone.map { it to false }).mapNotNull { (info, isTv) ->
            try {
                val activity = info.activityInfo
                val banner = if (isTv) activity.loadBanner(pm) ?: activity.applicationInfo.loadBanner(pm) else null
                LaunchableApp(
                    packageName = activity.packageName,
                    label = info.loadLabel(pm).toString().ifBlank { activity.packageName },
                    component = ComponentName(activity.packageName, activity.name),
                    isTvApp = isTv,
                    banner = banner?.render(BANNER_WIDTH, BANNER_HEIGHT),
                    icon = info.loadIcon(pm).render(ICON_SIZE, ICON_SIZE),
                )
            } catch (e: Exception) {
                Log.w(TAG, "skipping ${info.activityInfo.packageName}", e)
                null
            }
        }
    }

    private fun Drawable.render(width: Int, height: Int): ImageBitmap = toBitmap(width, height, Bitmap.Config.ARGB_8888).asImageBitmap()

    fun launch(context: Context, app: LaunchableApp): Boolean {
        val intent = (if (app.isTvApp) context.packageManager.getLeanbackLaunchIntentForPackage(app.packageName) else null)
            ?: Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(app.component)
        return try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED))
            true
        } catch (e: Exception) {
            Log.w(TAG, "could not open ${app.packageName}", e)
            false
        }
    }

    fun openAppInfo(context: Context, packageName: String) {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    private companion object {
        const val TAG = "HarborTvApps"
        const val BANNER_WIDTH = 320
        const val BANNER_HEIGHT = 180
        const val ICON_SIZE = 192
    }
}
