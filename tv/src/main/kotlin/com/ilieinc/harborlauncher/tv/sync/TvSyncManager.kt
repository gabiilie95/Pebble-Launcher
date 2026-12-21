package com.ilieinc.harborlauncher.tv.sync

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import com.google.firebase.firestore.ListenerRegistration
import com.ilieinc.harborlauncher.sync.core.AccountState
import com.ilieinc.harborlauncher.sync.core.Chunker
import com.ilieinc.harborlauncher.sync.core.FormFactor
import com.ilieinc.harborlauncher.sync.core.GroupAdvice
import com.ilieinc.harborlauncher.sync.core.GroupResult
import com.ilieinc.harborlauncher.sync.core.GroupRules
import com.ilieinc.harborlauncher.sync.core.WallpaperContent
import com.ilieinc.harborlauncher.tv.apps.InstalledApps
import com.ilieinc.harborlauncher.tv.core.ServerUrl
import com.ilieinc.harborlauncher.tv.core.TvBackgrounds
import com.ilieinc.harborlauncher.tv.core.TvCatalog
import com.ilieinc.harborlauncher.tv.core.TvMerge
import com.ilieinc.harborlauncher.tv.core.TvSettings
import com.ilieinc.harborlauncher.tv.core.TvState
import com.ilieinc.harborlauncher.tv.media.MediaServers
import java.io.ByteArrayOutputStream
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What the settings screen shows about cloud sync. */
data class TvSyncStatus(
    val busy: Boolean = false,
    val error: String? = null,
    val lastSyncedAtMs: Long = 0,
)

/**
 * Runs Harbor for TV's cloud sync:
 * - the TV registers as a device of form factor TV and belongs to one group, like a phone;
 * - its favorites, app order, hidden apps and settings ([TvState]) sync with the other TVs of that group through a
 *   three-way merge ([TvMerge]), pushed a few seconds after each change and pulled live while Harbor runs;
 * - the group's wallpaper photo is stored like a phone group's wallpaper. TVs keep their own look, apart from phones.
 *
 * Everything works signed out too: the state is then just kept on this TV.
 */
class TvSyncManager(context: Context, private val apps: InstalledApps, private val media: MediaServers) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val local = TvLocalStore(appContext)
    private val mutex = Mutex()
    val auth = TvAuth(appContext)

    private var cloud: TvCloud? = null
    private var listener: ListenerRegistration? = null
    private var wallpaperListener: ListenerRegistration? = null
    private var listenedGroup: String? = null
    private var pushJob: Job? = null

    private val _state = MutableStateFlow(local.state)

    /** This TV's favorites, app order, hidden apps and own settings. */
    val state: StateFlow<TvState> = _state

    private val _account = MutableStateFlow<AccountState?>(null)
    val account: StateFlow<AccountState?> = _account

    private val _wallpaper = MutableStateFlow<Bitmap?>(null)
    val wallpaper: StateFlow<Bitmap?> = _wallpaper

    private val _status = MutableStateFlow(TvSyncStatus(lastSyncedAtMs = local.lastSyncedAtMs))
    val status: StateFlow<TvSyncStatus> = _status

    /** The settings the home screen uses. */
    val settings: StateFlow<TvSettings> = _state.map { it.settings }.stateIn(scope, SharingStarted.Eagerly, _state.value.settings)

    val deviceId: String get() = local.deviceId

    val setupPending: Boolean get() = local.setupPending

    fun finishSetup() {
        local.setupPending = false
    }

    fun start() {
        scope.launch(Dispatchers.IO) { _wallpaper.value = local.readWallpaper()?.let(::decodeWallpaper) }
        auth.start()
        scope.launch {
            apps.apps.map { list -> list.map { it.packageName } }.distinctUntilChanged().collect {
                if (it.isNotEmpty() && _account.value?.groupOf(deviceId) != null) sync()
            }
        }
        scope.launch {
            auth.state.collect { s ->
                when (s) {
                    is TvAuthState.SignedIn -> {
                        if (cloud == null) cloud = TvCloud()
                        refresh()
                    }

                    else -> {
                        stopListening()
                        _account.value = null
                    }
                }
            }
        }
    }

    private val uid: String? get() = (auth.state.value as? TvAuthState.SignedIn)?.uid

    // ------------------------------------------------------------------ local edits

    /** Changes this TV's state, saves it and pushes it to the group a moment later. */
    fun edit(transform: (TvState) -> TvState) {
        val next = transform(_state.value)
        if (next == _state.value) return
        _state.value = next
        local.state = next
        pushJob?.cancel()
        pushJob = scope.launch {
            delay(PUSH_DELAY_MS)
            // A new edit may cancel the debounce, never a Firestore write already in flight.
            pushJob = null
            sync()
        }
    }

    fun rememberServer(jellyfin: Boolean, address: String) {
        val link = ServerUrl.shareable(address) ?: return
        val group = _account.value?.groupOf(deviceId) ?: return
        if (uid == null || local.baseOwner != "$uid/${group.id}") return
        editSettings { if (jellyfin) it.copy(jellyfinUrl = link) else it.copy(seerrUrl = link) }
    }

    fun editSettings(transform: (TvSettings) -> TvSettings) = edit { it.copy(settings = transform(it.settings)) }

    // ------------------------------------------------------------------ account and groups

    /** Registers this TV, then syncs its group and its wallpaper photo. */
    fun refresh() {
        scope.launch {
            guarded {
                val uid = uid ?: return@guarded
                val cloud = cloud ?: return@guarded
                val loaded = withContext(Dispatchers.IO) { cloud.loadAccount(uid) }
                if (uid != this@TvSyncManager.uid) return@guarded
                val registered = GroupRules.registerDevice(loaded, deviceId, deviceName(), Build.MODEL ?: "", System.currentTimeMillis(), FormFactor.TV)
                withContext(Dispatchers.IO) { cloud.persist(uid, loaded, registered) }
                if (uid != this@TvSyncManager.uid) return@guarded
                _account.value = registered
                syncLocked()
                refreshWallpaperLocked()
            }
        }
    }

    fun signInWithEmail(email: String, password: String, create: Boolean, onDone: (String?) -> Unit) {
        scope.launch {
            val result = if (create) auth.createAccount(email, password) else auth.signInWithEmail(email, password)
            onDone(result.exceptionOrNull()?.let { TvAuth.describe(appContext, it) ?: "" })
        }
    }

    fun signOut() {
        scope.launch { auth.signOut() }
        _account.value = null
        resetGroup()
    }

    private fun resetGroup() {
        stopListening()
        local.base = null
        local.baseOwner = null
        val settings = _state.value.settings.copy(jellyfinUrl = null, seerrUrl = null)
        val layout = _state.value.copy(appLabels = emptyMap(), settings = settings)
        local.state = layout
        _state.value = layout
    }

    /** Creates a new TV group ("TVs", "TVs 2", ...) and moves this TV into it. */
    fun createTvGroup() = changeGroup { account, cloud, uid ->
        GroupRules.createGroup(account, deviceId, GroupAdvice.suggestName(account, FormFactor.TV), cloud.newGroupId(uid), System.currentTimeMillis())
    }

    fun joinGroup(groupId: String) = changeGroup { account, _, _ -> GroupRules.joinGroup(account, deviceId, groupId) }

    fun leaveGroup() = changeGroup { account, _, _ -> GroupRules.leaveGroup(account, deviceId) }

    private fun changeGroup(operation: (AccountState, TvCloud, String) -> GroupResult) {
        scope.launch {
            guarded {
                val uid = uid ?: return@guarded
                val cloud = cloud ?: return@guarded
                val account = withContext(Dispatchers.IO) { cloud.loadAccount(uid) }
                if (uid != this@TvSyncManager.uid) return@guarded
                val result = operation(account, cloud, uid)
                if (result !is GroupResult.Ok) {
                    _status.value = _status.value.copy(error = "That did not work (${(result as GroupResult.Failed).error.name.lowercase().replace('_', ' ')}).")
                    return@guarded
                }
                withContext(Dispatchers.IO) { cloud.persist(uid, account, result.state) }
                if (uid != this@TvSyncManager.uid) return@guarded
                _account.value = result.state
                syncLocked()
                refreshWallpaperLocked()
            }
        }
    }

    fun syncNow() = refresh()

    // ------------------------------------------------------------------ TV state sync

    private suspend fun sync() = guarded { syncLocked() }

    private suspend fun syncLocked() {
        val uid = uid ?: return
        val cloud = cloud ?: return
        val groupId = _account.value?.groupOf(deviceId)?.id
        val owner = groupId?.let { "$uid/$it" }
        if (local.baseOwner != owner) {
            resetGroup()
            local.baseOwner = owner
        }
        if (groupId == null) {
            stopListening()
            return
        }
        listen(uid, groupId)
        repeat(3) {
            val remote = withContext(Dispatchers.IO) { cloud.fetchTv(uid, groupId, deviceId) }
            if (this.uid != uid || local.baseOwner != owner) return
            val mine = _state.value
            val layout = if (remote == null) mine else TvMerge.merge(local.base, mine, remote)
            val installed = TvCatalog.read(apps.apps.value.associate { it.packageName to it.label })
            // Seed missing links from an existing local connection. A remote change must never
            // retarget an authenticated session or get overwritten by the old session on refresh.
            val suggestions = layout.settings.copy(
                jellyfinUrl = layout.settings.jellyfinUrl ?: ServerUrl.shareable(media.jellyfin.value?.baseUrl),
                seerrUrl = layout.settings.seerrUrl ?: ServerUrl.shareable(media.seerr.value?.baseUrl),
            )
            val merged = layout.copy(settings = suggestions, appLabels = TvCatalog.combine(layout.appLabels, installed))
            if (remote != null && merged.content == remote.content) {
                adopt(remote, sent = mine)
                return
            }
            val outgoing = merged.copy(updatedAtMs = System.currentTimeMillis(), deviceId = deviceId, deviceName = deviceName())
            val stored = withContext(Dispatchers.IO) { cloud.uploadTv(uid, groupId, outgoing, remote?.revision ?: 0L) }
            if (this.uid != uid || local.baseOwner != owner) return
            if (stored != null) {
                adopt(stored, sent = mine)
                return
            }
            // Another TV wrote in between: merge again with its copy.
        }
        throw IllegalStateException("Another TV kept changing the group. Try again in a moment.")
    }

    /** Makes [synced] this TV's state and merge base, keeping edits made after [sent] was read, while the sync ran. */
    private fun adopt(synced: TvState, sent: TvState) {
        val current = _state.value
        val result = if (current == sent) synced else TvMerge.merge(sent, current, synced)
        local.saveSynced(synced, result, System.currentTimeMillis())
        _state.value = result
        _status.value = _status.value.copy(lastSyncedAtMs = local.lastSyncedAtMs, error = null)
    }

    private fun listen(uid: String, groupId: String) {
        if (listenedGroup == groupId && listener != null) return
        stopListening()
        listenedGroup = groupId
        listener = cloud?.listenTv(uid, groupId) { remote ->
            if (this.uid == uid && listenedGroup == groupId && remote != null && remote.revision > (local.base?.revision ?: 0L) && remote.deviceId != deviceId) {
                scope.launch { sync() }
            }
        }
        wallpaperListener = cloud?.listenWallpaper(uid, groupId) { meta ->
            val image = meta?.home as? WallpaperContent.Image
            if (this.uid == uid && listenedGroup == groupId && image != null && image.sha256 != local.wallpaperSha) scope.launch { guarded { refreshWallpaperLocked() } }
        }
    }

    private fun stopListening() {
        listener?.remove()
        listener = null
        wallpaperListener?.remove()
        wallpaperListener = null
        listenedGroup = null
    }

    // ------------------------------------------------------------------ the wallpaper photo

    /**
     * Makes the photo at [uri] this TV's background, and the TV group's when it is in one. It is scaled to TV
     * resolution and stored as JPEG, so it is small and fits the wallpaper chunk limits.
     */
    fun setPhoto(uri: Uri) {
        scope.launch {
            guarded {
                val encoded = withContext(Dispatchers.IO) {
                    val bytes = appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("Could not read that photo.")
                    val bitmap = decodeWallpaper(bytes) ?: error("That file is not a photo Harbor can show.")
                    val out = ByteArrayOutputStream()
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out)
                    Triple(out.toByteArray(), bitmap.width, bitmap.height)
                }
                val (bytes, width, height) = encoded
                local.saveWallpaper(Chunker.sha256Hex(bytes), bytes)
                _wallpaper.value = withContext(Dispatchers.IO) { decodeWallpaper(bytes) }
                editSettings { it.copy(background = TvBackgrounds.PHOTO) }
                val uid = uid ?: return@guarded
                val cloud = cloud ?: return@guarded
                val groupId = _account.value?.groupOf(deviceId)?.id ?: return@guarded
                withContext(Dispatchers.IO) { cloud.uploadWallpaper(uid, groupId, bytes, width, height, deviceId, deviceName()) }
            }
        }
    }

    /** Downloads the group's wallpaper photo when another TV changed it. */
    private suspend fun refreshWallpaperLocked() {
        val uid = uid ?: return
        val cloud = cloud ?: return
        val groupId = _account.value?.groupOf(deviceId)?.id ?: return
        withContext(Dispatchers.IO) {
            val image = cloud.fetchWallpaperMeta(uid, groupId)?.home as? WallpaperContent.Image ?: return@withContext
            if (image.sha256 == local.wallpaperSha) return@withContext
            val bytes = cloud.downloadWallpaper(uid, groupId, image) ?: return@withContext
            val bitmap = decodeWallpaper(bytes) ?: return@withContext
            if (this@TvSyncManager.uid != uid || listenedGroup != groupId) return@withContext
            local.saveWallpaper(image.sha256, bytes)
            _wallpaper.value = bitmap
        }
    }

    /** Decodes a wallpaper at no more than TV resolution (phone wallpapers can be far larger). */
    private fun decodeWallpaper(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= MAX_WALLPAPER_SIDE || bounds.outHeight / (sample * 2) >= MAX_WALLPAPER_SIDE) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    // ------------------------------------------------------------------ helpers

    private suspend fun guarded(block: suspend () -> Unit) {
        mutex.withLock {
            _status.value = _status.value.copy(busy = true)
            try {
                block()
                _status.value = _status.value.copy(busy = false)
            } catch (e: CancellationException) {
                _status.value = _status.value.copy(busy = false)
                throw e
            } catch (e: Throwable) {
                Log.w(TAG, "sync failed", e)
                _status.value = _status.value.copy(busy = false, error = TvAuth.describe(appContext, e) ?: e.message)
            }
        }
    }

    private fun deviceName(): String = Settings.Global.getString(appContext.contentResolver, Settings.Global.DEVICE_NAME)?.takeIf { it.isNotBlank() }
        ?: Build.MODEL?.takeIf { it.isNotBlank() }
        ?: "TV"

    private companion object {
        const val TAG = "HarborTvSync"
        const val PUSH_DELAY_MS = 3_000L
        const val MAX_WALLPAPER_SIDE = 1920
    }
}
