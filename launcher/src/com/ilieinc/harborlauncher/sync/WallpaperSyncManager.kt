package com.ilieinc.harborlauncher.sync

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.edit
import androidx.core.graphics.drawable.toBitmap
import androidx.core.graphics.scale
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.ilieinc.harborlauncher.crash.CrashLoopGuard
import com.ilieinc.harborlauncher.sync.core.Chunker
import com.ilieinc.harborlauncher.sync.core.WallpaperAction
import com.ilieinc.harborlauncher.sync.core.WallpaperContent
import com.ilieinc.harborlauncher.sync.core.WallpaperDecider
import com.ilieinc.harborlauncher.sync.core.WallpaperIds
import com.ilieinc.harborlauncher.sync.core.WallpaperLocal
import com.ilieinc.harborlauncher.sync.core.WallpaperMeta
import com.ilieinc.harborlauncher.sync.core.WallpaperRules
import com.ilieinc.harborlauncher.util.FileAccessManager
import com.ilieinc.harborlauncher.util.FileAccessState
import com.ilieinc.harborlauncher.util.MainThreadInitializedObject
import java.io.ByteArrayOutputStream
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

data class WallpaperUiState(
    val enabled: Boolean = true,
    /** Whether Harbor may read this device's wallpaper, so a change made anywhere syncs on its own. */
    val canRead: Boolean = false,
    val busy: Boolean = false,
    val lastSyncedAtMs: Long = 0,
    /** Device that set the group's current wallpaper. */
    val lastFromDevice: String? = null,
    /** The wallpaper changed here but Harbor may not read it: picking the image shares it. */
    val changedButUnreadable: Boolean = false,
    /** A live wallpaper from another device that the user can apply here with one tap. */
    val pendingLive: WallpaperContent.Live? = null,
    val message: String? = null,
)

/**
 * Keeps the wallpaper (home and lock screen) the same on every device of a sync group.
 *
 *  * A change is noticed through Android's wallpaper ids, which need no permission. Uploading it
 *    needs permission to read the wallpaper; without it the user can share an image through the
 *    photo picker instead (the Play Store build always works this way).
 *  * The image is uploaded uncropped, so each device crops it for its own screen: a portrait phone
 *    wallpaper fills a phone and the system picks the middle of it for an unfolded foldable.
 *  * Live wallpapers are apps; only their name syncs, and other devices offer to open them.
 *  * The most recent change wins, like the layout.
 */
class WallpaperSyncManager private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val sp = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val wallpaperManager = WallpaperManager.getInstance(appContext)
    private val cloud = CloudSyncManager.INSTANCE.get(appContext)

    /** Like the layout sync: a failure that slips past [guarded] is reported and shown, not a crash. */
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e ->
            CrashLoopGuard.reportHandled(appContext, TAG, e)
            report("Wallpaper sync hit an unexpected error: ${e.javaClass.simpleName}: ${e.message.orEmpty()}")
        },
    )
    private val mutex = Mutex()

    private var store: WallpaperStore? = null
    private var listener: ListenerRegistration? = null
    private var checkJob: Job? = null
    private var started = false

    private val _ui = MutableStateFlow(
        WallpaperUiState(
            enabled = sp.getBoolean(KEY_ENABLED, true),
            lastSyncedAtMs = sp.getLong(KEY_LAST_SYNCED_AT, 0),
            pendingLive = sp.getString(KEY_PENDING_LIVE, null)?.let(::parseLive),
        ),
    )
    val ui: StateFlow<WallpaperUiState> = _ui.asStateFlow()

    private data class Target(val uid: String, val groupId: String)

    @Volatile private var startedActivities = 0

    fun start(app: Application) {
        if (started) return
        started = true
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                if (++startedActivities == 1) onTargetChanged(target())
            }

            override fun onActivityStopped(activity: Activity) {
                if (--startedActivities <= 0) {
                    startedActivities = 0
                    detachListener()
                }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}

            override fun onActivityResumed(activity: Activity) {}

            override fun onActivityPaused(activity: Activity) {}

            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

            override fun onActivityDestroyed(activity: Activity) {}
        })
        scope.launch {
            cloud.ui
                .map { s -> if (s.enabled && s.signedIn) s.currentGroup?.id?.let { Target((s.auth as AuthState.SignedIn).uid, it) } else null }
                .distinctUntilChanged()
                .collect { onTargetChanged(it) }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            // Called whenever a wallpaper is set, by anyone (including this class).
            wallpaperManager.addOnColorsChangedListener({ _, _ -> scheduleCheck() }, Handler(Looper.getMainLooper()))
        }
    }

    private fun target(): Target? {
        val s = cloud.ui.value
        if (!s.enabled || !s.signedIn || !_ui.value.enabled) return null
        val group = s.currentGroup ?: return null
        return Target((s.auth as AuthState.SignedIn).uid, group.id)
    }

    @Synchronized
    private fun detachListener() {
        listener?.remove()
        listener = null
    }

    /** Live updates only while Harbor is on screen, like the layout; a check runs on every return. */
    @Synchronized
    private fun onTargetChanged(target: Target?) {
        detachListener()
        if (target?.groupId != sp.getString(KEY_GROUP_ID, null)) {
            // A new group: its wallpaper wins over whatever this device showed (see WallpaperDecider).
            val local = loadLocal().forGroupChange()
            saveLocal(local)
            sp.edit { putString(KEY_GROUP_ID, target?.groupId).remove(KEY_PENDING_LIVE).remove(KEY_LAST_SYNCED_AT) }
            _ui.update { it.copy(pendingLive = null, lastSyncedAtMs = 0, lastFromDevice = null, changedButUnreadable = false) }
        }
        if (target == null || !_ui.value.enabled) return
        if (startedActivities == 0) return scheduleCheck(0)
        val store = store ?: WallpaperStore().also { store = it }
        listener = try {
            store.listen(target.uid, target.groupId, onMeta = { scheduleCheck(0) }, onError = { Log.w(TAG, "listener error", it) })
        } catch (e: IllegalStateException) {
            // Firestore was shut down because the launcher is restarting; listening resumes after.
            null
        }
        scheduleCheck(0)
    }

    @Synchronized
    private fun scheduleCheck(delayMs: Long = CHECK_DELAY_MS) {
        checkJob?.cancel()
        checkJob = scope.launch {
            delay(delayMs)
            guarded(quiet = true) { sync(force = false) }
        }
    }

    // ------------------------------------------------------------------ user actions

    fun setEnabled(enabled: Boolean) {
        sp.edit { putBoolean(KEY_ENABLED, enabled) }
        _ui.update { it.copy(enabled = enabled) }
        onTargetChanged(if (enabled) target() else null)
    }

    fun syncNow() = scope.launch { guarded(quiet = false) { sync(force = false) } }

    /** Re-reads whether Harbor may read the wallpaper, for example after the permission screen. */
    fun refreshAccess() {
        FileAccessManager.getInstance(appContext).refresh()
        _ui.update { it.copy(canRead = canRead()) }
        scheduleCheck(0)
    }

    /**
     * Sets [uri] (from the photo picker) as this device's home and lock screen wallpaper and shares
     * it with the group. The original image is uploaded, uncropped, so every device can crop it for
     * its own screen.
     */
    fun shareImage(uri: Uri) = scope.launch {
        guarded(quiet = false) {
            val target = target() ?: return@guarded report(NOT_SYNCING)
            val bitmap = decodeUri(uri) ?: return@guarded report("Could not open that image.")
            val image = encode(bitmap)
            mutex.withLock {
                wallpaperManager.setBitmap(bitmap, null, true, WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK)
                push(target, Snapshot(image.first, WallpaperContent.SameAsHome, mapOf(image.first.sha256 to image.second)), force = true)
            }
            report("Wallpaper shared with your group.")
        }
    }

    /** Opens the system's preview of the group's live wallpaper, or its Play Store page if it is not installed. */
    fun openPendingLive(context: Context) {
        val live = _ui.value.pendingLive ?: return
        val component = ComponentName.unflattenFromString(live.component) ?: return
        val installed = runCatching { appContext.packageManager.getPackageInfo(component.packageName, 0) }.isSuccess
        val intent = if (installed) {
            Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
                .putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, component)
        } else {
            Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${component.packageName}"))
        }
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { report("Could not open the live wallpaper.") }
        dismissPendingLive()
    }

    fun dismissPendingLive() {
        sp.edit { remove(KEY_PENDING_LIVE) }
        _ui.update { it.copy(pendingLive = null) }
    }

    fun dismissMessage() = _ui.update { it.copy(message = null) }

    // ------------------------------------------------------------------ sync

    private suspend fun sync(force: Boolean) = mutex.withLock {
        val target = target() ?: return@withLock
        val store = store ?: WallpaperStore().also { store = it }
        val canRead = canRead()
        _ui.update { it.copy(canRead = canRead) }
        val ids = currentIds()
        var local = loadLocal()
        if (local.syncedIds != null && !WallpaperDecider.sameIds(local.syncedIds!!, ids) && local.changedAtMs == 0L) {
            local = local.copy(changedAtMs = System.currentTimeMillis())
            saveLocal(local)
        }
        val remote = store.fetchMeta(target.uid, target.groupId)
        _ui.update { it.copy(lastFromDevice = remote?.deviceName, changedButUnreadable = false) }
        when (val action = WallpaperDecider.decide(local, ids, remote, canRead)) {
            WallpaperAction.None -> if (local.syncedIds == null) saveLocal(local.copy(syncedIds = ids))

            WallpaperAction.Push -> {
                val snapshot = readLocal() ?: return@withLock saveLocal(local.copy(syncedIds = ids))
                push(target, snapshot, force)
            }

            is WallpaperAction.Pull -> apply(target, store, action.meta, local, ids)

            is WallpaperAction.Adopt -> {
                saveLocal(local.copy(baseRevision = action.meta.revision, syncedIds = ids, changedAtMs = 0))
                markSynced()
            }

            WallpaperAction.ChangedButUnreadable -> _ui.update { it.copy(changedButUnreadable = true) }
        }
        Unit
    }

    private class Snapshot(val home: WallpaperContent, val lock: WallpaperContent, val bytes: Map<String, ByteArray>)

    private suspend fun push(target: Target, snapshot: Snapshot, force: Boolean) {
        val store = store ?: return
        val local = loadLocal()
        val meta = WallpaperMeta(
            revision = 0, // set by the store
            updatedAtMs = System.currentTimeMillis(),
            deviceId = local.deviceId,
            deviceName = cloud.ui.value.currentDevice?.name ?: Build.MODEL,
            home = snapshot.home,
            lock = snapshot.lock,
        )
        val stored = store.upload(target.uid, target.groupId, meta, snapshot.bytes, local.baseRevision, force)
        if (stored == null) {
            // Another device shared a wallpaper first: take it on the next check.
            scheduleCheck(0)
            return
        }
        saveLocal(local.copy(baseRevision = stored.revision, syncedIds = currentIds(), changedAtMs = 0))
        sp.edit { putStringSet(KEY_APPLIED_SHAS, stored.images.map { it.sha256 }.toSet()) }
        _ui.update { it.copy(lastFromDevice = stored.deviceName) }
        markSynced()
    }

    private suspend fun apply(target: Target, store: WallpaperStore, meta: WallpaperMeta, local: WallpaperLocal, ids: WallpaperIds) {
        // Images this device already shows (only trustworthy while nothing changed here since the last sync).
        val unchanged = local.syncedIds?.let { WallpaperDecider.sameIds(it, ids) } == true
        val shown = if (unchanged) sp.getStringSet(KEY_APPLIED_SHAS, emptySet()).orEmpty() else emptySet()
        val lockFollowsHome = meta.lock == WallpaperContent.SameAsHome
        val home = meta.home
        val lock = meta.lock

        suspend fun bitmapOf(image: WallpaperContent.Image): Bitmap? {
            val bytes = store.download(target.uid, target.groupId, image) ?: return null
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }

        // A lock screen that must start following home again needs the home image even if home is unchanged.
        val lockSeparateHere = ids.lock >= 0
        if (home is WallpaperContent.Image && (home.sha256 !in shown || (lockFollowsHome && lockSeparateHere))) {
            val bitmap = bitmapOf(home) ?: return report("Could not download the group's wallpaper. It will be tried again.")
            val flags = if (lockFollowsHome) WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK else WallpaperManager.FLAG_SYSTEM
            wallpaperManager.setBitmap(bitmap, null, true, flags)
        }
        if (lock is WallpaperContent.Image && lock.sha256 !in shown) {
            val bitmap = bitmapOf(lock) ?: return report("Could not download the group's lock screen wallpaper.")
            wallpaperManager.setBitmap(bitmap, null, true, WallpaperManager.FLAG_LOCK)
        }
        val live = (home as? WallpaperContent.Live) ?: (lock as? WallpaperContent.Live)
        val pendingLive = live?.takeIf { it.component != currentLiveComponent() }
        sp.edit {
            putStringSet(KEY_APPLIED_SHAS, meta.images.map { it.sha256 }.toSet())
            if (pendingLive != null) putString(KEY_PENDING_LIVE, "${pendingLive.component}\n${pendingLive.label}") else remove(KEY_PENDING_LIVE)
        }
        saveLocal(local.copy(baseRevision = meta.revision, syncedIds = currentIds(), changedAtMs = 0))
        _ui.update { it.copy(pendingLive = pendingLive, lastFromDevice = meta.deviceName) }
        markSynced()
    }

    // ------------------------------------------------------------------ reading this device's wallpaper

    private fun canRead(): Boolean = FileAccessManager.getInstance(appContext).wallpaperAccessState.value == FileAccessState.Full

    private fun currentIds(): WallpaperIds = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        WallpaperIds(
            home = wallpaperManager.getWallpaperId(WallpaperManager.FLAG_SYSTEM),
            lock = wallpaperManager.getWallpaperId(WallpaperManager.FLAG_LOCK),
        )
    } else {
        WallpaperIds(0, -1)
    }

    private fun currentLiveComponent(): String? = wallpaperManager.wallpaperInfo?.component?.flattenToShortString()

    private fun liveOf(flag: Int): WallpaperContent.Live? {
        val info = when {
            flag != WallpaperManager.FLAG_LOCK -> wallpaperManager.wallpaperInfo
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> wallpaperManager.getWallpaperInfo(flag)
            else -> null
        }
        if (info == null) return null
        val label = runCatching { info.loadLabel(appContext.packageManager).toString() }.getOrDefault("")
        return WallpaperContent.Live(info.component.flattenToShortString(), label)
    }

    /** This device's wallpaper, encoded for upload; null if it cannot be read. */
    @SuppressLint("MissingPermission")
    private fun readLocal(): Snapshot? = try {
        val bytes = HashMap<String, ByteArray>()
        val home: WallpaperContent = liveOf(WallpaperManager.FLAG_SYSTEM) ?: run {
            val bitmap = readBitmap(WallpaperManager.FLAG_SYSTEM)
                ?: wallpaperManager.drawable?.toBitmap()
                ?: return null
            val (image, data) = encode(bitmap)
            bytes[image.sha256] = data
            image
        }
        val lock: WallpaperContent = when {
            currentIds().lock < 0 -> WallpaperContent.SameAsHome

            else -> liveOf(WallpaperManager.FLAG_LOCK) ?: readBitmap(WallpaperManager.FLAG_LOCK)?.let { bitmap ->
                val (image, data) = encode(bitmap)
                if (image.sha256 == (home as? WallpaperContent.Image)?.sha256) {
                    WallpaperContent.SameAsHome
                } else {
                    bytes[image.sha256] = data
                    image
                }
            } ?: WallpaperContent.SameAsHome
        }
        Snapshot(home, lock, bytes)
    } catch (e: SecurityException) {
        Log.w(TAG, "no permission to read the wallpaper", e)
        null
    }

    @SuppressLint("MissingPermission")
    private fun readBitmap(flag: Int): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return null
        val pfd = wallpaperManager.getWallpaperFile(flag) ?: return null
        return pfd.use { BitmapFactory.decodeFileDescriptor(it.fileDescriptor) }
    }

    private fun decodeUri(uri: Uri): Bitmap? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // ImageDecoder honours the photo's rotation; software memory so it can be compressed.
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(appContext.contentResolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val (w, h) = WallpaperRules.scaledSize(info.size.width, info.size.height, MAX_DECODE_EDGE)
                decoder.setTargetSize(w, h)
            }
        } else {
            appContext.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
        }
    }.onFailure { Log.w(TAG, "could not decode $uri", it) }.getOrNull()

    /** JPEG at the highest quality, then size, that fits [WallpaperRules.MAX_BYTES]. */
    private fun encode(source: Bitmap): Pair<WallpaperContent.Image, ByteArray> {
        var longEdge = WallpaperRules.MAX_LONG_EDGE
        while (true) {
            val (w, h) = WallpaperRules.scaledSize(source.width, source.height, longEdge)
            val bitmap = if (w == source.width && h == source.height) source else source.scale(w, h)
            for (quality in WallpaperRules.QUALITY_STEPS) {
                val out = ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
                val data = out.toByteArray()
                if (data.size <= WallpaperRules.MAX_BYTES || longEdge < 800) {
                    val image = WallpaperContent.Image(
                        sha256 = Chunker.sha256Hex(data),
                        size = data.size,
                        chunks = WallpaperRules.chunkCount(data.size),
                        width = w,
                        height = h,
                    )
                    return image to data
                }
            }
            longEdge = longEdge * 3 / 4
        }
    }

    // ------------------------------------------------------------------ bookkeeping

    private fun loadLocal(): WallpaperLocal {
        val ids = if (sp.contains(KEY_HOME_ID)) WallpaperIds(sp.getInt(KEY_HOME_ID, 0), sp.getInt(KEY_LOCK_ID, -1)) else null
        return WallpaperLocal(
            deviceId = SyncPrefs(appContext).deviceId,
            baseRevision = sp.getLong(KEY_BASE_REVISION, 0),
            syncedIds = ids,
            changedAtMs = sp.getLong(KEY_CHANGED_AT, 0),
        )
    }

    private fun saveLocal(local: WallpaperLocal) {
        sp.edit(commit = true) {
            putLong(KEY_BASE_REVISION, local.baseRevision)
            putLong(KEY_CHANGED_AT, local.changedAtMs)
            val ids = local.syncedIds
            if (ids == null) {
                remove(KEY_HOME_ID).remove(KEY_LOCK_ID)
            } else {
                putInt(KEY_HOME_ID, ids.home).putInt(KEY_LOCK_ID, ids.lock)
            }
        }
    }

    private fun markSynced() {
        val now = System.currentTimeMillis()
        sp.edit { putLong(KEY_LAST_SYNCED_AT, now) }
        _ui.update { it.copy(lastSyncedAtMs = now) }
    }

    private fun parseLive(value: String): WallpaperContent.Live? {
        val parts = value.split('\n', limit = 2)
        return WallpaperContent.Live(parts[0], parts.getOrElse(1) { "" }).takeIf { '/' in it.component }
    }

    private fun report(message: String) = _ui.update { it.copy(message = message) }

    private suspend fun guarded(quiet: Boolean, block: suspend () -> Unit) {
        _ui.update { it.copy(busy = true) }
        try {
            withTimeout(TIMEOUT_MS) { block() }
        } catch (e: TimeoutCancellationException) {
            if (!quiet) report("Timed out while syncing the wallpaper. Check your connection.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.w(TAG, "wallpaper sync failed", e)
            val denied = e is FirebaseFirestoreException && e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
            when {
                denied -> report(RULES_OUTDATED)
                !quiet -> report("Could not sync the wallpaper.")
            }
        } finally {
            _ui.update { it.copy(busy = false) }
        }
    }

    companion object {
        /** Turns wallpaper sync off before the manager starts: crash-loop safe mode pauses all syncing. */
        fun pauseBeforeStart(context: Context) {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit(commit = true) { putBoolean(KEY_ENABLED, false) }
        }

        private const val TAG = "WallpaperSync"
        private const val PREFS = "harbor_wallpaper_sync"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_GROUP_ID = "group_id"
        private const val KEY_BASE_REVISION = "base_revision"
        private const val KEY_CHANGED_AT = "changed_at"
        private const val KEY_HOME_ID = "home_id"
        private const val KEY_LOCK_ID = "lock_id"
        private const val KEY_APPLIED_SHAS = "applied_shas"
        private const val KEY_PENDING_LIVE = "pending_live"
        private const val KEY_LAST_SYNCED_AT = "last_synced_at"
        private const val CHECK_DELAY_MS = 3_000L
        private const val TIMEOUT_MS = 90_000L
        private const val MAX_DECODE_EDGE = 4096
        private const val NOT_SYNCING = "Join a sync group and turn on sync to share a wallpaper."
        private const val RULES_OUTDATED =
            "Wallpaper sync needs the updated Firestore rules. Publish firebase/firestore.rules in the Firebase console."

        val INSTANCE = MainThreadInitializedObject(::WallpaperSyncManager)
    }
}
