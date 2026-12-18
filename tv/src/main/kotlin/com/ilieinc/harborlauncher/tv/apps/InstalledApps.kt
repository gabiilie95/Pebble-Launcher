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
import android.widget.Toast
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import com.ilieinc.harborlauncher.tv.R
import com.ilieinc.harborlauncher.tv.core.TvApp
import com.ilieinc.harborlauncher.tv.core.TvState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One app the TV can open, with the artwork the home screen shows for it. */
data class LaunchableApp(
    val packageName: String,
    val label: String,
    val component: ComponentName?,
    /** True when the app has a TV launcher entry; phone apps that were sideloaded do not. */
    val isTvApp: Boolean,
    /** The app's 16:9 TV banner, when it has one. */
    val banner: ImageBitmap?,
    val icon: ImageBitmap?,
) {
    val missing: Boolean get() = component == null
    val tvApp: TvApp get() = TvApp(packageName, label)
}

/**
 * The apps installed on this TV: those with a TV launcher entry (LEANBACK_LAUNCHER), plus ordinary launcher entries of
 * apps that have none, so sideloaded apps can still be opened. Reloads when apps are installed, updated or removed.
 */
class InstalledApps(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var reloadJob: Job? = null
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
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_PACKAGE_REMOVED && intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
                reload(intent.data?.schemeSpecificPart)
            }
        }
        ContextCompat.registerReceiver(appContext, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    fun reload(changed: String? = null) {
        // A slower pre-install scan must not put the placeholder back after an install.
        reloadJob?.cancel()
        if (changed == null) invalidated.clear() else invalidated.add(changed)
        reloadJob = scope.launch {
            val cached = if (changed == null) emptyMap() else _apps.value.filterNot { it.packageName in invalidated }.associateBy { it.packageName }
            _apps.value = withContext(Dispatchers.Default) { load(cached) }
            invalidated.clear()
        }
    }

    private val invalidated = mutableSetOf<String>()

    private fun load(cached: Map<String, LaunchableApp>): List<LaunchableApp> {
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
                cached[activity.packageName]?.let { return@mapNotNull it }
                val banner = if (isTv) activity.loadBanner(pm) ?: activity.applicationInfo.loadBanner(pm) else null
                LaunchableApp(
                    packageName = activity.packageName,
                    label = info.loadLabel(pm).toString().ifBlank { activity.packageName },
                    component = ComponentName(activity.packageName, activity.name),
                    isTvApp = isTv,
                    banner = banner?.render(BANNER_WIDTH, BANNER_HEIGHT),
                    icon = if (banner == null) info.loadIcon(pm).render(ICON_SIZE, ICON_SIZE) else null,
                )
            } catch (e: Exception) {
                Log.w(TAG, "skipping ${info.activityInfo.packageName}", e)
                null
            }
        }
    }

    private fun Drawable.render(width: Int, height: Int): ImageBitmap = toBitmap(width, height, Bitmap.Config.ARGB_8888).asImageBitmap()

    /** Use only a validated package ID. No URI or intent supplied by another TV is ever launched. */
    private fun openStore(context: Context, pkg: String): Boolean {
        if (!TvState.isPackageName(pkg)) return false
        val play = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg")).setPackage("com.android.vending")
        val web = Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$pkg"))
        for (intent in listOf(play, web)) {
            if (runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return true
        }
        Toast.makeText(context, context.getString(R.string.tv_store_unavailable, pkg), Toast.LENGTH_LONG).show()
        return false
    }

    fun launch(context: Context, app: LaunchableApp): Boolean {
        if (app.missing) return openStore(context, app.packageName)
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
