package com.ilieinc.harborlauncher.sync

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import com.android.launcher3.BuildConfig
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.model.ModelDbController
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.ilieinc.harborlauncher.crash.CrashLoopGuard
import com.ilieinc.harborlauncher.sync.core.AccountState
import com.ilieinc.harborlauncher.sync.core.BackupKind
import com.ilieinc.harborlauncher.sync.core.BackupMeta
import com.ilieinc.harborlauncher.sync.core.BackupRules
import com.ilieinc.harborlauncher.sync.core.CrashLoopRules
import com.ilieinc.harborlauncher.sync.core.DeviceRecord
import com.ilieinc.harborlauncher.sync.core.FormFactor
import com.ilieinc.harborlauncher.sync.core.GroupError
import com.ilieinc.harborlauncher.sync.core.GroupResult
import com.ilieinc.harborlauncher.sync.core.GroupRules
import com.ilieinc.harborlauncher.sync.core.LayoutSnapshot
import com.ilieinc.harborlauncher.sync.core.PayloadMeta
import com.ilieinc.harborlauncher.sync.core.SyncAction
import com.ilieinc.harborlauncher.sync.core.SyncDecider
import com.ilieinc.harborlauncher.sync.core.SyncGroup
import com.ilieinc.harborlauncher.sync.core.SyncStatus
import com.ilieinc.harborlauncher.util.MainThreadInitializedObject
import com.ilieinc.harborlauncher.util.restartLauncher
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlin.system.exitProcess
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/** The first sync of a device that has its own layout while the group already has one: the user decides. */
data class PendingChoice(val remote: PayloadMeta, val groupName: String, val groupId: String, val uid: String)

data class SyncUiState(
    val configured: Boolean = false,
    val googleSignInAvailable: Boolean = false,
    val auth: AuthState = AuthState.NotConfigured,
    val enabled: Boolean = true,
    val deviceId: String = "",
    /** Groups and devices of the signed-in account; null until loaded. */
    val account: AccountState? = null,
    val busy: Boolean = false,
    val lastSyncedAtMs: Long = 0,
    /** Last error or notice for the user. */
    val message: String? = null,
    val pendingChoice: PendingChoice? = null,
    /** A newer layout from the cloud that will be applied when the user leaves the launcher (or taps Sync now). */
    val pendingRemote: PayloadMeta? = null,
    val hasConflictBackup: Boolean = false,
    /** Cloud backups (restore points) of the signed-in account, newest first; null until loaded. */
    val backups: List<BackupMeta>? = null,
    /** Whether a cloud backup is made before a sync replaces this device's unsynced edits. */
    val autoBackup: Boolean = true,
    /** Phone, foldable or tablet: what this device reports to its group. */
    val formFactor: FormFactor = FormFactor.UNKNOWN,
    /** The last upload of each group, by group id (who synced it and when). */
    val groupStatus: Map<String, PayloadMeta> = emptyMap(),
) {
    val currentDevice: DeviceRecord? get() = account?.device(deviceId)
    val currentGroup: SyncGroup? get() = account?.groupOf(deviceId)
    val signedIn: Boolean get() = auth is AuthState.SignedIn

    /** One line of truth for the status header on the Cloud sync screen and in the setup flow. */
    val status: SyncStatus
        get() = SyncStatus.of(
            configured = configured,
            signedIn = signedIn,
            accountLoaded = account != null,
            inGroup = currentGroup != null,
            enabled = enabled,
            busy = busy,
            needsChoice = pendingChoice != null,
            updateReady = pendingRemote != null,
            hasError = message != null,
            lastSyncedAtMs = lastSyncedAtMs,
        )
}

/**
 * Keeps this device's home screen layout and launcher settings in step with the other devices in its
 * sync group. Policy, in short:
 *
 *  * Local edits are pushed a few seconds after they stop, and again when the user leaves the launcher.
 *  * A newer layout from another device is applied right away if it arrives just after the launcher
 *    comes to the foreground, otherwise when the user leaves the launcher (applying means restarting
 *    the launcher process, which must never happen under the user's finger).
 *  * If both sides changed, the layouts are merged icon by icon (see [SyncMerge]): nothing either
 *    device added is lost. The local layout from before the merge is kept as a backup the user can
 *    restore from the settings screen.
 *  * Every upload is merged with the group's copy too, so items this device cannot show (another
 *    phone's pinned shortcuts, widgets of apps it lacks) stay in the group's layout.
 */
class CloudSyncManager private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = SyncPrefs(appContext)
    val auth = AuthManager(appContext)

    /**
     * A sync failure that slipped past [guarded] must not take the whole launcher down: it is reported to
     * Crashlytics and shown on the Cloud sync page instead.
     */
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e ->
            CrashLoopGuard.reportHandled(appContext, TAG, e)
            report("Sync hit an unexpected error: ${e.javaClass.simpleName}: ${e.message.orEmpty()}")
        },
    )
    private val syncMutex = Mutex()
    private val requests = Channel<Request>(Channel.UNLIMITED)

    private var store: CloudStore? = null
    private var backupStore: BackupStore? = null
    private var listener: ListenerRegistration? = null

    /** Set once Firestore is shut down for a restart; nothing may use it again in this process. */
    @Volatile
    private var firestoreStopped = false
    private var changeJob: Job? = null
    private var backgroundJob: Job? = null
    private var started = false

    @Volatile private var startedActivities = 0

    @Volatile private var foregroundSinceMs = 0L

    @Volatile private var lastEditAtMs = 0L

    private val _ui = MutableStateFlow(
        SyncUiState(
            configured = FirebaseConfig.isConfigured,
            googleSignInAvailable = FirebaseConfig.canUseGoogleSignIn,
            enabled = prefs.enabled,
            deviceId = prefs.deviceId,
            hasConflictBackup = CloudBackup.hasConflictBackup(appContext),
            autoBackup = prefs.autoBackupBeforePull,
            lastSyncedAtMs = prefs.load().lastSyncedAtMs,
        ),
    )
    val ui: StateFlow<SyncUiState> = _ui.asStateFlow()

    private enum class Reason { LIVE, LAYOUT_CHANGED, FOREGROUND, SIGNED_IN, GROUP_CHANGED, BACKGROUND, USER }

    private enum class Resolution { USE_CLOUD, KEEP_THIS_DEVICE }

    private data class Request(
        val reason: Reason,
        val resolution: Resolution? = null,
        val attempt: Int = 0,
        val choice: PendingChoice? = null,
    ) {
        /** Requests queued close together run once, with the most urgent reason and any explicit choice. */
        fun mergedWith(other: Request): Request = Request(
            reason = if (other.reason.ordinal > reason.ordinal) other.reason else reason,
            resolution = other.resolution ?: resolution,
            choice = other.choice ?: choice,
            attempt = minOf(attempt, other.attempt),
        )
    }

    // ------------------------------------------------------------------ lifecycle

    fun start(app: Application) {
        if (started) return
        started = true
        ModelDbController.setChangeListener { onLayoutWritten() }
        app.registerActivityLifecycleCallbacks(lifecycleCallbacks)
        scope.launch {
            for (first in requests) {
                var merged = first
                while (true) {
                    val next = requests.tryReceive().getOrNull() ?: break
                    merged = merged.mergedWith(next)
                }
                process(merged)
            }
        }
        scope.launch { auth.state.collect { onAuthChanged(it) } }
        auth.start()
    }

    private val lifecycleCallbacks = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityStarted(activity: Activity) {
            backgroundJob?.cancel()
            if (++startedActivities == 1) onForeground()
        }

        override fun onActivityStopped(activity: Activity) {
            if (--startedActivities <= 0) {
                startedActivities = 0
                // Wait a moment: a rotation or a screen change inside the app briefly stops everything.
                backgroundJob = scope.launch {
                    delay(BACKGROUND_DELAY_MS)
                    if (startedActivities == 0) onBackground()
                }
            }
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}

        override fun onActivityResumed(activity: Activity) {}

        override fun onActivityPaused(activity: Activity) {}

        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

        override fun onActivityDestroyed(activity: Activity) {}
    }

    private fun onForeground() {
        foregroundSinceMs = SystemClock.elapsedRealtime()
        attachListener()
        send(Reason.FOREGROUND)
    }

    private fun onBackground() {
        detachListener()
        send(Reason.BACKGROUND)
    }

    /** Called by the launcher once the workspace has finished binding (after any restore-time migration). */
    fun onWorkspaceBound() {
        // Right away: anything the person changes after this point is an edit of theirs, and must not
        // end up in the baseline (it would never be uploaded, and a later merge would remove it).
        scope.launch {
            syncMutex.withLock {
                val local = prefs.load()
                if (local.settlePending) {
                    val fingerprint = LocalFingerprint.compute(appContext)
                    prefs.save(local.copy(fingerprint = fingerprint, settlePending = false))
                    saveLiveBase(local.baseRevision, fingerprint)
                }
            }
        }
    }

    /** Called when the user changes something in the settings screens. */
    fun onSettingsChanged() {
        lastEditAtMs = System.currentTimeMillis()
        scheduleChangeCheck()
    }

    private fun onLayoutWritten() {
        lastEditAtMs = System.currentTimeMillis()
        scheduleChangeCheck()
    }

    @Synchronized
    private fun scheduleChangeCheck() {
        if (!isActive()) return
        changeJob?.cancel()
        changeJob = scope.launch {
            delay(CHANGE_DEBOUNCE_MS)
            send(Reason.LAYOUT_CHANGED)
        }
    }

    private fun isActive(): Boolean = prefs.enabled && signedUid() != null && _ui.value.currentGroup != null

    private fun signedUid(): String? = (auth.state.value as? AuthState.SignedIn)?.uid

    private fun send(reason: Reason) {
        requests.trySend(Request(reason))
    }

    // ------------------------------------------------------------------ auth

    private suspend fun onAuthChanged(state: AuthState) {
        _ui.update {
            it.copy(
                auth = state,
                configured = FirebaseConfig.isConfigured,
                googleSignInAvailable = FirebaseConfig.canUseGoogleSignIn,
            )
        }
        if (state is AuthState.SignedIn) {
            if (store == null) store = CloudStore()
            if (backupStore == null) backupStore = BackupStore()
            guarded("loading your account", quiet = true) {
                syncMutex.withLock { refreshAccount() }
                if (startedActivities > 0) attachListener()
                send(Reason.SIGNED_IN)
            }
            guarded("loading your backups", quiet = true) { loadBackups() }
        } else {
            detachListener()
            _ui.update { it.copy(account = null, pendingChoice = null, pendingRemote = null, backups = null) }
        }
    }

    fun signOut() {
        scope.launch {
            syncMutex.withLock {
                detachListener()
                auth.signOut()
                prefs.clearAccountData()
                SyncCache.clear(appContext)
                store = null
                backupStore = null
                _ui.update {
                    it.copy(account = null, pendingChoice = null, pendingRemote = null, message = null, lastSyncedAtMs = 0, backups = null)
                }
            }
        }
    }

    // ------------------------------------------------------------------ account: groups and devices

    private suspend fun refreshAccount() {
        val uid = signedUid() ?: return
        val store = store ?: return
        val loaded = store.loadAccount(uid)
        val now = System.currentTimeMillis()
        val formFactor = formFactor()
        val registered = GroupRules.registerDevice(loaded, prefs.deviceId, prefs.defaultDeviceName, Build.MODEL, now, formFactor)
        val known = loaded.device(prefs.deviceId)
        val account = if (known == null || known.formFactor != registered.device(prefs.deviceId)?.formFactor ||
            now - known.lastSeenMs > LAST_SEEN_REFRESH_MS
        ) {
            store.persist(uid, loaded, registered)
            registered
        } else {
            loaded
        }
        _ui.update { it.copy(account = account) }
        val groupId = account.groupOf(prefs.deviceId)?.id
        if (groupId != prefs.groupId) onOwnGroupChanged(groupId)
        val status = store.loadGroupStatus(uid, account.groups.map { it.id })
        _ui.update { it.copy(groupStatus = status) }
    }

    @Volatile private var cachedFormFactor: FormFactor? = null

    /**
     * Launcher3's own idea of the device: foldables report two displays, tablets a large one. The
     * device profile is created on the main thread, so it is read there once and cached.
     */
    private suspend fun formFactor(): FormFactor {
        cachedFormFactor?.let { return it }
        val detected = runCatching {
            withContext(Dispatchers.Main) {
                InvariantDeviceProfile.INSTANCE.get(appContext)
                when (InvariantDeviceProfile.deviceType) {
                    InvariantDeviceProfile.TYPE_MULTI_DISPLAY -> FormFactor.FOLDABLE
                    InvariantDeviceProfile.TYPE_TABLET -> FormFactor.TABLET
                    else -> if (appContext.resources.configuration.smallestScreenWidthDp >= 600) FormFactor.TABLET else FormFactor.PHONE
                }
            }
        }.getOrElse {
            Log.w(TAG, "could not detect the form factor", it)
            FormFactor.UNKNOWN
        }
        cachedFormFactor = detected
        _ui.update { it.copy(formFactor = detected) }
        return detected
    }

    /** This device was moved to another group (or lost its group): forget what we tracked about the old one. */
    private fun onOwnGroupChanged(newGroupId: String?) {
        prefs.changeGroup(newGroupId)
        _ui.update { it.copy(pendingChoice = null, pendingRemote = null, lastSyncedAtMs = 0) }
        detachListener()
        if (newGroupId != null) {
            if (startedActivities > 0) attachListener()
            send(Reason.GROUP_CHANGED)
        }
    }

    /** Applies a group/device rule to a fresh copy of the account and writes the difference back. */
    private suspend fun changeAccount(operation: (AccountState) -> GroupResult): Boolean = syncMutex.withLock {
        changeAccountLocked(operation)
    }

    private suspend fun changeAccountLocked(operation: (AccountState) -> GroupResult): Boolean {
        val uid = signedUid() ?: return false
        val store = store ?: return false
        val loaded = store.loadAccount(uid)
        val now = System.currentTimeMillis()
        val base = GroupRules.registerDevice(loaded, prefs.deviceId, prefs.defaultDeviceName, Build.MODEL, now, formFactor())
        return when (val result = operation(base)) {
            is GroupResult.Failed -> {
                report(describe(result.error))
                false
            }

            is GroupResult.Ok -> {
                store.persist(uid, loaded, result.state)
                _ui.update { it.copy(account = result.state) }
                val after = result.state.groupOf(prefs.deviceId)?.id
                if (after != prefs.groupId) onOwnGroupChanged(after)
                true
            }
        }
    }

    fun createGroup(name: String) = operation("creating the group") {
        changeAccount { GroupRules.createGroup(it, prefs.deviceId, name, UUID.randomUUID().toString(), System.currentTimeMillis()) }
    }

    fun joinGroup(groupId: String) = operation("joining the group") {
        changeAccount { GroupRules.joinGroup(it, prefs.deviceId, groupId) }
    }

    fun leaveGroup() = operation("leaving the group") {
        changeAccount { GroupRules.leaveGroup(it, prefs.deviceId) }
    }

    fun renameGroup(groupId: String, name: String) = operation("renaming the group") {
        changeAccount { GroupRules.renameGroup(it, groupId, name) }
    }

    fun renameThisDevice(name: String) = operation("renaming this device") {
        changeAccount { GroupRules.renameDevice(it, prefs.deviceId, name) }
    }

    fun removeDevice(deviceId: String) = operation("removing the device") {
        changeAccount { GroupRules.removeDevice(it, deviceId, prefs.deviceId) }
    }

    fun deleteGroup(groupId: String) = operation("deleting the group") {
        if (changeAccount { GroupRules.deleteGroup(it, groupId) }) {
            val uid = signedUid()
            if (uid != null) runCatching { store?.deleteGroupData(uid, groupId) }
        }
    }

    // ------------------------------------------------------------------ user actions

    fun setEnabled(enabled: Boolean) {
        prefs.enabled = enabled
        _ui.update { it.copy(enabled = enabled) }
        if (enabled) {
            if (startedActivities > 0) attachListener()
            send(Reason.USER)
        } else {
            detachListener()
        }
    }

    fun syncNow() {
        _ui.update { it.copy(message = null) }
        send(Reason.USER)
    }

    fun dismissMessage() {
        _ui.update { it.copy(message = null) }
    }

    /** Answer to the first-sync question: take the group's layout, or make this device's layout the group's. */
    fun resolveChoice(useCloud: Boolean) {
        val choice = _ui.value.pendingChoice ?: return
        _ui.update { it.copy(pendingChoice = null, message = null) }
        requests.trySend(Request(Reason.USER, if (useCloud) Resolution.USE_CLOUD else Resolution.KEEP_THIS_DEVICE, choice = choice))
    }

    /** Brings back the layout that a sync conflict overwrote on this device, and makes it the group's layout again. */
    fun restoreConflictBackup() = operation("restoring your previous layout") {
        syncMutex.withLock {
            val bytes = CloudBackup.readConflictBackup(appContext) ?: return@withLock report("There is no backup to restore.")
            if (!CloudBackup.apply(appContext, bytes)) return@withLock report("Could not restore the backup.")
            CloudBackup.deleteConflictBackup(appContext)
            markRestoredAndRestart()
        }
    }

    /**
     * After a layout was restored on purpose (not pulled): a fingerprint that can never match marks it
     * as an unsynced local edit, so the next sync pushes it as the group's layout instead of pulling
     * the cloud copy back over it. Then the launcher restarts to load the restored files.
     */
    private suspend fun markRestoredAndRestart() {
        prefs.forcePush = true
        prefs.save(prefs.load().copy(fingerprint = FORCE_DIRTY, settlePending = false, localUpdatedAtMs = System.currentTimeMillis()))
        stopFirestore()
        restartLauncher(appContext)
    }

    fun deleteCloudData() = operation("deleting your cloud data") {
        syncMutex.withLock {
            val uid = signedUid() ?: return@withLock
            store?.deleteEverything(uid)
            backupStore?.deleteAll(uid)
            _ui.update { it.copy(backups = emptyList()) }
            prefs.changeGroup(null)
            refreshAccount()
            _ui.update { it.copy(message = "Your cloud data was deleted.", pendingChoice = null, pendingRemote = null) }
        }
    }

    /**
     * Deletes everything Harbor keeps in the cloud for this account, then the account itself, and signs out.
     * The layout on this device stays. Google Play requires apps with accounts to offer this in the app.
     */
    fun deleteAccount() = operation("deleting your account") {
        syncMutex.withLock {
            val uid = signedUid() ?: return@withLock
            store?.deleteEverything(uid)
            backupStore?.deleteAll(uid)
            detachListener()
            auth.deleteAccount()
            prefs.clearAccountData()
            SyncCache.clear(appContext)
            store = null
            backupStore = null
            _ui.update {
                it.copy(
                    account = null,
                    pendingChoice = null,
                    pendingRemote = null,
                    lastSyncedAtMs = 0,
                    backups = null,
                    message = "Your account and cloud data were deleted.",
                )
            }
        }
    }

    // ------------------------------------------------------------------ cloud backups (restore points)

    /** Reloads the backup list, for example when the settings screen opens. */
    fun refreshBackups() {
        scope.launch { guarded("loading your backups", quiet = true) { loadBackups() } }
    }

    private suspend fun loadBackups() {
        val uid = signedUid() ?: return
        val backups = backupStore?.list(uid) ?: return
        _ui.update { it.copy(backups = backups) }
    }

    fun setAutoBackup(enabled: Boolean) {
        prefs.autoBackupBeforePull = enabled
        _ui.update { it.copy(autoBackup = enabled) }
    }

    /** Uploads this device's current layout and settings as a new backup. [name] is optional. */
    fun backUpNow(name: String) = operation("backing up") {
        val normalized = BackupRules.normalizeName(name)
            ?: return@operation report("Names can be at most ${BackupRules.MAX_NAME_LENGTH} characters.")
        val uid = signedUid() ?: return@operation
        val saved = syncMutex.withLock {
            uploadBackup(uid, CloudBackup.export(appContext), BackupKind.MANUAL, normalized, System.currentTimeMillis())
        }
        if (saved) report("Backup saved.")
    }

    /**
     * Replaces this device's layout and settings with [backupId]. Goes through the same apply-and-restart
     * path as a pull, then marks the result as a local edit so it becomes the group's layout.
     */
    fun restoreBackup(backupId: String) = operation("restoring the backup") {
        val uid = signedUid() ?: return@operation
        val backupStore = backupStore ?: return@operation
        syncMutex.withLock {
            val meta = backupStore.list(uid).firstOrNull { it.id == backupId }
                ?: return@withLock report("That backup no longer exists.")
            when (meta.compatibility(CloudBackup.SCHEMA, BuildConfig.VERSION_CODE.toLong())) {
                PayloadMeta.Compat.Ok -> Unit
                PayloadMeta.Compat.TooNew -> return@withLock report("This backup was made by a newer version. Update this device to restore it.")
                PayloadMeta.Compat.Invalid -> return@withLock report("This backup is damaged.")
            }
            val bytes = backupStore.download(uid, meta) ?: return@withLock report("Could not download the backup. Try again.")
            val now = System.currentTimeMillis()
            if (prefs.autoBackupBeforePull) {
                uploadBackupBestEffort(uid, CloudBackup.export(appContext), BackupKind.BEFORE_RESTORE, now, protect = setOf(meta.id))
            }
            if (!CloudBackup.apply(appContext, bytes)) return@withLock report("Could not restore the backup.")
            markRestoredAndRestart()
        }
    }

    fun deleteBackup(backupId: String) = operation("deleting the backup") {
        val uid = signedUid() ?: return@operation
        val backupStore = backupStore ?: return@operation
        backupStore.delete(uid, backupId)
        _ui.update { state -> state.copy(backups = state.backups?.filter { it.id != backupId }) }
    }

    /** Uploads [bytes] as a backup and trims the list to the newest [BackupRules.MAX_BACKUPS]. False if it was not saved. */
    private suspend fun uploadBackup(
        uid: String,
        bytes: ByteArray,
        kind: BackupKind,
        name: String,
        now: Long,
        protect: Set<String> = emptySet(),
    ): Boolean {
        val backupStore = backupStore ?: return false
        val created = try {
            backupStore.create(
                uid = uid,
                data = bytes,
                name = name,
                kind = kind,
                deviceId = prefs.deviceId,
                deviceName = _ui.value.currentDevice?.name ?: prefs.defaultDeviceName,
                groupId = _ui.value.currentGroup?.id,
                groupName = _ui.value.currentGroup?.name.orEmpty(),
                schema = CloudBackup.SCHEMA,
                appVersion = BuildConfig.VERSION_CODE.toLong(),
                nowMs = now,
            )
        } catch (e: BackupTooLargeException) {
            report("This layout is too large to back up (${e.size / 1024} KB).")
            return false
        }
        val remaining = backupStore.prune(uid, keepIds = protect + created.id)
        _ui.update { it.copy(backups = remaining) }
        return true
    }

    /**
     * For automatic backups: a failure or a slow connection is logged and never stops the sync or
     * restore that follows (the local conflict backup still covers a pull).
     */
    private suspend fun uploadBackupBestEffort(
        uid: String,
        bytes: ByteArray,
        kind: BackupKind,
        now: Long,
        protect: Set<String> = emptySet(),
    ) {
        try {
            val done = withTimeoutOrNull(AUTO_BACKUP_TIMEOUT_MS) { uploadBackup(uid, bytes, kind, name = "", now = now, protect = protect) }
            if (done == null) Log.w(TAG, "automatic backup timed out")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.w(TAG, "automatic backup failed", e)
        }
    }

    // ------------------------------------------------------------------ the sync itself

    private suspend fun process(request: Request) = syncMutex.withLock {
        if (firestoreStopped || !prefs.enabled) return@withLock
        val uid = signedUid() ?: return@withLock
        val store = store ?: return@withLock
        guarded("syncing", quiet = request.reason != Reason.USER) {
            // A failed account refresh must abort the sync, not reuse yesterday's membership.
            if (request.reason == Reason.FOREGROUND || request.reason == Reason.USER) refreshAccount()
            val group = _ui.value.currentGroup
            if (group == null) {
                if (request.reason == Reason.USER && _ui.value.account != null) {
                    report("This device is not in a sync group. Create a group or join one below, then sync.")
                }
                return@guarded
            }
            if (!stillSyncing(uid, group.id)) return@guarded
            if (request.choice != null && (request.choice.uid != uid || request.choice.groupId != group.id)) return@guarded
            syncLocked(uid, store, group, request)
        }
    }

    private fun stillSyncing(uid: String, groupId: String): Boolean = !firestoreStopped && prefs.enabled && signedUid() == uid && prefs.groupId == groupId && _ui.value.currentGroup?.id == groupId

    private fun retryChangedCloud(request: Request) {
        // A decision to replace one specific copy is never permission to replace a different one.
        if (request.attempt < MAX_ATTEMPTS) {
            requests.trySend(request.copy(attempt = request.attempt + 1, resolution = null, choice = null))
        } else {
            report("The group layout changed during sync. Try again in a moment.")
        }
    }

    private suspend fun syncLocked(uid: String, store: CloudStore, group: SyncGroup, request: Request) {
        var local = prefs.load()
        if (local.settlePending) return // a restore just happened; wait until the workspace has settled

        val now = System.currentTimeMillis()
        val fingerprint = LocalFingerprint.compute(appContext)
        if (local.fingerprint == null && local.baseRevision > 0) {
            local = local.copy(fingerprint = fingerprint)
            prefs.save(local)
        }
        val dirty = local.baseRevision == 0L || (local.fingerprint != null && local.fingerprint != fingerprint)
        val editedAt = if (lastEditAtMs > 0) lastEditAtMs else now
        val inputs = local.copy(dirty = dirty, localUpdatedAtMs = if (dirty) maxOf(local.localUpdatedAtMs, editedAt) else local.localUpdatedAtMs)

        val remote = store.fetchMeta(uid, group.id)
        if (!stillSyncing(uid, group.id)) return
        if (request.choice != null && request.choice.remote != remote) return retryChangedCloud(request)
        val action = when (request.resolution) {
            Resolution.USE_CLOUD -> if (remote != null) SyncAction.Pull(conflict = true) else SyncAction.Push
            Resolution.KEEP_THIS_DEVICE -> SyncAction.Push
            null -> SyncDecider.decide(inputs, remote?.toRemoteMeta(), localIsPristine = false)
        }
        when (action) {
            SyncAction.Noop -> {
                // Up to date with the group: that counts as a sync for the status line.
                prefs.save(local.copy(lastSyncedAtMs = now))
                // First sync after an update to the merging version: this layout is the merge base.
                if (!dirty && SyncCache.readBase(appContext)?.takeIfFor(group.id, local.baseRevision) == null) saveLiveBase(local.baseRevision, fingerprint)
                _ui.update { state ->
                    state.copy(
                        pendingChoice = null,
                        pendingRemote = null,
                        lastSyncedAtMs = now,
                        groupStatus = if (remote != null) state.groupStatus + (group.id to remote) else state.groupStatus,
                    )
                }
            }

            is SyncAction.AdoptBase -> prefs.save(inputs.copy(baseRevision = action.revision))

            SyncAction.AskUser -> _ui.update { it.copy(pendingChoice = PendingChoice(remote!!, group.name, group.id, uid)) }

            SyncAction.Push -> push(uid, store, group, inputs, fingerprint, request, now, remote, applyHere = false)

            SyncAction.Merge -> {
                if (!mayApplyNow(request, conflict = false)) {
                    _ui.update { it.copy(pendingRemote = remote) }
                    return
                }
                push(uid, store, group, inputs, fingerprint, request, now, remote, applyHere = true)
            }

            is SyncAction.Pull -> pull(uid, store, group, inputs, fingerprint, remote!!, action, request, now)
        }
    }

    /**
     * Uploads this device's layout merged with the group's copy [remote]. With [applyHere] (both sides
     * changed) the merged layout is also applied on this device, which restarts the launcher.
     */
    private suspend fun push(
        uid: String,
        store: CloudStore,
        group: SyncGroup,
        inputs: com.ilieinc.harborlauncher.sync.core.SyncLocal,
        fingerprint: String,
        request: Request,
        now: Long,
        remote: PayloadMeta?,
        applyHere: Boolean,
    ) {
        if (remote != null) {
            when (remote.compatibility(CloudBackup.SCHEMA, BuildConfig.VERSION_CODE.toLong())) {
                PayloadMeta.Compat.Ok -> Unit

                PayloadMeta.Compat.TooNew -> return report("A device in this group runs a newer version. Update this device to keep syncing.")

                // A damaged cloud copy is replaced by this device's layout.
                PayloadMeta.Compat.Invalid -> Unit
            }
        }
        val force = request.resolution == Resolution.KEEP_THIS_DEVICE || prefs.forcePush ||
            remote?.compatibility(CloudBackup.SCHEMA, BuildConfig.VERSION_CODE.toLong()) == PayloadMeta.Compat.Invalid
        val localBytes = CloudBackup.export(appContext)
        var changesLocal = false
        val bytes = if (force || remote == null) {
            localBytes
        } else {
            val remoteBytes = SyncCache.readCloud(appContext, group.id, remote.revision, remote.sha256)
                ?: store.download(uid, group.id)?.takeIf { it.meta == remote }?.bytes
            if (remoteBytes == null) {
                // The cloud copy changed while we read it: decide again from scratch.
                if (request.attempt < MAX_ATTEMPTS) requests.trySend(request.copy(attempt = request.attempt + 1)) else report("Could not download the layout. Try again.")
                return
            }
            val base = SyncCache.readBase(appContext)?.takeIfFor(group.id, inputs.baseRevision)
            val outcome = SyncMerge.merge(appContext, localBytes, remoteBytes, base)
            changesLocal = applyHere && outcome.changesLocal
            outcome.bytes
        }
        if (changesLocal && editedSince(fingerprint, request, remote)) return
        if (changesLocal) {
            // Safety net: the layout as it was here before the merge.
            CloudBackup.saveConflictBackup(appContext, localBytes)
            prefs.conflictBackupAtMs = now
            if (prefs.autoBackupBeforePull) uploadBackupBestEffort(uid, localBytes, BackupKind.BEFORE_PULL, now)
        }
        if (!stillSyncing(uid, group.id) || editedSince(fingerprint, request, remote)) return
        if (changesLocal) prefs.save(inputs.copy(pendingMergeRevision = checkNotNull(remote).revision + 1))
        val result = store.upload(
            uid = uid,
            groupId = group.id,
            data = bytes,
            local = inputs.copy(dirty = true),
            deviceName = _ui.value.currentDevice?.name ?: prefs.defaultDeviceName,
            appVersion = BuildConfig.VERSION_CODE.toLong(),
            schema = CloudBackup.SCHEMA,
            nowMs = now,
            expected = remote,
        )
        when (result) {
            is UploadResult.Done -> {
                if (!stillSyncing(uid, group.id)) return
                prefs.forcePush = false
                SyncCache.saveCloud(appContext, group.id, result.meta.revision, bytes)
                if (changesLocal) {
                    if (!store.stillCurrent(uid, group.id, inputs.deviceId, result.meta)) return retryChangedCloud(request)
                    if (!stillSyncing(uid, group.id) || editedSince(fingerprint, request, result.meta)) return
                    if (!beforeApplyingLayout(localBytes, now)) return
                    if (!CloudBackup.apply(appContext, bytes)) return report("Could not apply the merged layout. Tap Sync now to try again.")
                    prefs.save(inputs.copy(baseRevision = result.meta.revision, pendingMergeRevision = 0, fingerprint = null, settlePending = true, lastSyncedAtMs = now, dirty = false))
                    stopFirestore()
                    if (request.reason == Reason.BACKGROUND) exitProcess(0) else restartLauncher(appContext)
                    return
                }
                // The base is exactly what this device uploaded of its own (not the other side's extras).
                SyncMerge.itemsOf(appContext, localBytes)?.let { items ->
                    SyncCache.saveBase(appContext, LayoutSnapshot(group.id, result.meta.revision, SyncMerge.settingsHash(localBytes), items))
                }
                prefs.save(inputs.copy(baseRevision = result.meta.revision, pendingMergeRevision = 0, fingerprint = fingerprint, lastSyncedAtMs = now, dirty = false))
                _ui.update {
                    it.copy(
                        lastSyncedAtMs = now,
                        pendingChoice = null,
                        pendingRemote = null,
                        message = null,
                        groupStatus = it.groupStatus + (group.id to result.meta),
                    )
                }
            }

            is UploadResult.Rejected -> when {
                result.action == SyncAction.AskUser -> {
                    val remote = store.fetchMeta(uid, group.id)
                    if (remote != null) _ui.update { it.copy(pendingChoice = PendingChoice(remote, group.name, group.id, uid)) }
                }

                // Another device uploaded between our check and our write: decide again from scratch.
                else -> retryChangedCloud(request)
            }
        }
    }

    private suspend fun pull(
        uid: String,
        store: CloudStore,
        group: SyncGroup,
        inputs: com.ilieinc.harborlauncher.sync.core.SyncLocal,
        fingerprint: String,
        meta: PayloadMeta,
        action: SyncAction.Pull,
        request: Request,
        now: Long,
    ) {
        when (meta.compatibility(CloudBackup.SCHEMA, BuildConfig.VERSION_CODE.toLong())) {
            PayloadMeta.Compat.Ok -> Unit
            PayloadMeta.Compat.TooNew -> return report("A device in this group runs a newer version. Update this device to keep syncing.")
            PayloadMeta.Compat.Invalid -> return report("The cloud copy of this layout is damaged.")
        }

        if (!mayApplyNow(request, action.conflict)) {
            _ui.update { it.copy(pendingRemote = meta) }
            return
        }

        val downloaded = store.download(uid, group.id) ?: return report("Could not download the layout. Try again.")
        if (downloaded.meta != meta) return retryChangedCloud(request)
        SyncCache.saveCloud(appContext, group.id, downloaded.meta.revision, downloaded.bytes)
        val localBytes = CloudBackup.export(appContext)
        if (action.conflict) {
            if (editedSince(fingerprint, request, meta)) return
            CloudBackup.saveConflictBackup(appContext, localBytes)
            prefs.conflictBackupAtMs = now
            if (BackupRules.shouldBackUpBeforePull(action, prefs.autoBackupBeforePull)) {
                // Best effort: the local conflict backup above already protects these edits.
                uploadBackupBestEffort(uid, localBytes, BackupKind.BEFORE_PULL, now)
            }
        }
        // The decision was made on this device's layout as it was before the download. If it changed
        // since (an icon just dropped on the home screen), replacing it now would lose that edit.
        if (!store.stillCurrent(uid, group.id, inputs.deviceId, meta)) return retryChangedCloud(request)
        if (!stillSyncing(uid, group.id) || editedSince(fingerprint, request, meta)) return
        if (!beforeApplyingLayout(localBytes, now)) return
        if (!CloudBackup.apply(appContext, downloaded.bytes)) return report("Could not apply the layout from the cloud.")

        // The restored files are only fully in place after the launcher restarts and re-binds, so the
        // baseline fingerprint is captured later (see onWorkspaceBound) rather than now.
        prefs.save(inputs.copy(baseRevision = downloaded.meta.revision, pendingMergeRevision = 0, fingerprint = null, settlePending = true, lastSyncedAtMs = now))
        stopFirestore()
        if (request.reason == Reason.BACKGROUND) exitProcess(0) else restartLauncher(appContext)
    }

    /**
     * Called just before a layout from the cloud replaces this one, which restarts Harbor. Keeps this layout for
     * crash-loop safe mode ([com.ilieinc.harborlauncher.crash.CrashLoopGuard]), which puts it back if the new one
     * keeps crashing Harbor. Returns false, and pauses sync, when sync has been restarting Harbor over and over.
     */
    private fun beforeApplyingLayout(localBytes: ByteArray, now: Long): Boolean {
        val applies = CrashLoopRules.recordCrash(prefs.recentApplies, now, uptimeMs = 0)
        if (CrashLoopRules.isLoop(applies, CrashLoopRules.APPLY_LOOP_COUNT)) {
            Log.w(TAG, "applied ${applies.size} layouts in a few minutes; pausing sync")
            prefs.recentApplies = emptyList()
            setEnabled(false)
            report("Harbor kept restarting to apply layouts from the cloud, so auto sync is paused. Turn it back on to try again.")
            return false
        }
        prefs.recentApplies = applies
        runCatching {
            CloudBackup.saveBeforeApply(appContext, localBytes)
            prefs.layoutAppliedAtMs = now
        }.onFailure { Log.w(TAG, "could not keep the layout from before the sync", it) }
        return true
    }

    /**
     * Whether a layout from the cloud may replace this one now. Applying restarts the launcher, which
     * must never happen under the person's finger: only right after the launcher came to the
     * foreground, when they leave it, or when they asked.
     */
    private fun mayApplyNow(request: Request, conflict: Boolean): Boolean {
        val sinceForeground = SystemClock.elapsedRealtime() - foregroundSinceMs
        return request.resolution != null ||
            request.reason == Reason.USER ||
            request.reason == Reason.BACKGROUND ||
            (request.reason == Reason.FOREGROUND && !conflict && sinceForeground < FOREGROUND_APPLY_WINDOW_MS)
    }

    /**
     * True if this device's layout changed after [fingerprint] was taken. The sync is then made again
     * from scratch (or, after a few tries, put off until the person leaves the launcher).
     */
    private suspend fun editedSince(fingerprint: String, request: Request, remote: PayloadMeta?): Boolean {
        if (LocalFingerprint.compute(appContext) == fingerprint) return false
        Log.i(TAG, "layout changed during the sync; deciding again")
        if (request.attempt < MAX_ATTEMPTS) {
            requests.trySend(request.copy(attempt = request.attempt + 1, resolution = null, choice = null))
        } else {
            _ui.update { it.copy(pendingRemote = remote) }
        }
        return true
    }

    /** Records this device's live layout as the merge base for [revision]. */
    private suspend fun saveLiveBase(revision: Long, fingerprint: String) {
        val groupId = prefs.groupId ?: return
        if (revision <= 0) return
        val items = SyncMerge.liveItems(appContext) ?: return
        val settings = SyncMerge.liveSettingsHash(appContext)
        if (LocalFingerprint.compute(appContext) != fingerprint) {
            send(Reason.LAYOUT_CHANGED)
            return
        }
        SyncCache.saveBase(appContext, LayoutSnapshot(groupId, revision, settings, items))
    }

    // ------------------------------------------------------------------ live updates

    @Synchronized
    private fun attachListener() {
        if (firestoreStopped || listener != null || !prefs.enabled) return
        val uid = signedUid() ?: return
        val store = store ?: return
        val group = _ui.value.currentGroup ?: return
        listener = try {
            store.listen(
                uid = uid,
                groupId = group.id,
                onMeta = { meta ->
                    // A cache event can arrive first. Never discard the first confirmed remote edit.
                    if (stillSyncing(uid, group.id) && meta != null && meta.revision != prefs.load().baseRevision) send(Reason.LIVE)
                },
                onError = { Log.w(TAG, "cloud listener error", it) },
            )
        } catch (e: IllegalStateException) {
            // Firestore was shut down (the process is about to restart). Live updates resume after the restart.
            Log.w(TAG, "could not start live updates", e)
            null
        }
    }

    /**
     * Shuts Firestore down cleanly before the process restarts, so it is not in the middle of writing its
     * cache when the process exits. Best effort and bounded: the restart goes ahead regardless.
     */
    private suspend fun stopFirestore() {
        // Set first: the restart starts the launcher activity before the process exits, and its onStart
        // would otherwise attach a listener to the terminated instance and crash ("The client has already
        // been terminated").
        firestoreStopped = true
        detachListener()
        withTimeoutOrNull(FIRESTORE_STOP_TIMEOUT_MS) {
            runCatching { FirebaseFirestore.getInstance().terminate().await() }
                .onFailure { Log.w(TAG, "could not stop Firestore before restarting", it) }
        }
    }

    @Synchronized
    private fun detachListener() {
        listener?.remove()
        listener = null
    }

    // ------------------------------------------------------------------ helpers

    private fun operation(what: String, block: suspend () -> Unit) {
        scope.launch { guarded(what, quiet = false, block = block) }
    }

    private suspend fun guarded(what: String, quiet: Boolean, block: suspend () -> Unit) {
        _ui.update { it.copy(busy = true, message = if (quiet) it.message else null) }
        try {
            withTimeout(OPERATION_TIMEOUT_MS) { block() }
        } catch (e: TimeoutCancellationException) {
            if (!quiet) report(explainUnreachable() ?: "Timed out while $what. Check your connection.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.w(TAG, "failed while $what", e)
            // The SDK says "offline" for project problems too (no database, API off), so find the real reason.
            val reason = if (isTransient(e)) explainUnreachable() else null
            when {
                reason != null -> report(reason)
                !(quiet && isTransient(e)) -> report(AuthManager.describe(e) ?: "Something went wrong while $what.")
            }
        } finally {
            _ui.update { it.copy(busy = false, hasConflictBackup = CloudBackup.hasConflictBackup(appContext)) }
        }
    }

    private suspend fun explainUnreachable(): String? = try {
        CloudDiagnostics.explainUnavailable()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        null
    }

    private fun isTransient(e: Throwable): Boolean = e is FirebaseFirestoreException && (
        e.code == FirebaseFirestoreException.Code.UNAVAILABLE ||
            e.code == FirebaseFirestoreException.Code.DEADLINE_EXCEEDED
        )

    private fun report(message: String) {
        _ui.update { it.copy(message = message) }
    }

    private fun describe(error: GroupError): String = when (error) {
        GroupError.INVALID_NAME -> "Names must be 1 to ${GroupRules.MAX_NAME_LENGTH} characters."
        GroupError.DUPLICATE_NAME -> "You already have a group with that name."
        GroupError.UNKNOWN_GROUP -> "That group no longer exists."
        GroupError.UNKNOWN_DEVICE -> "That device is no longer in your account."
        GroupError.TOO_MANY_GROUPS -> "You can have at most ${GroupRules.MAX_GROUPS} groups."
        GroupError.CANNOT_REMOVE_SELF -> "To remove this device, sign out instead."
    }

    companion object {
        private const val TAG = "CloudSyncManager"
        private const val FORCE_DIRTY = "restored-local-layout"
        private const val CHANGE_DEBOUNCE_MS = 8_000L
        private const val BACKGROUND_DELAY_MS = 2_000L
        private const val FOREGROUND_APPLY_WINDOW_MS = 10_000L
        private const val OPERATION_TIMEOUT_MS = 60_000L
        private const val LAST_SEEN_REFRESH_MS = 6 * 60 * 60 * 1000L
        private const val MAX_ATTEMPTS = 2
        private const val AUTO_BACKUP_TIMEOUT_MS = 20_000L
        private const val FIRESTORE_STOP_TIMEOUT_MS = 3_000L

        val INSTANCE = MainThreadInitializedObject(::CloudSyncManager)
    }
}
