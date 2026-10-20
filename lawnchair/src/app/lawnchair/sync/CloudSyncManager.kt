package app.lawnchair.sync

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import app.lawnchair.sync.core.AccountState
import app.lawnchair.sync.core.GroupError
import app.lawnchair.sync.core.GroupResult
import app.lawnchair.sync.core.GroupRules
import app.lawnchair.sync.core.PayloadMeta
import app.lawnchair.sync.core.SyncAction
import app.lawnchair.sync.core.SyncDecider
import app.lawnchair.sync.core.SyncGroup
import app.lawnchair.sync.core.DeviceRecord
import app.lawnchair.sync.core.forGroupChange
import app.lawnchair.util.MainThreadInitializedObject
import app.lawnchair.util.restartLauncher
import com.android.launcher3.BuildConfig
import com.android.launcher3.model.ModelDbController
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlin.system.exitProcess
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
import kotlinx.coroutines.withTimeout

/** The first sync of a device that has its own layout while the group already has one: the user decides. */
data class PendingChoice(val remote: PayloadMeta, val groupName: String)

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
) {
    val currentDevice: DeviceRecord? get() = account?.device(deviceId)
    val currentGroup: SyncGroup? get() = account?.groupOf(deviceId)
}

/**
 * Keeps this device's home screen layout and launcher settings in step with the other devices in its
 * sync group. Policy, in short:
 *
 *  * Local edits are pushed a few seconds after they stop, and again when the user leaves the launcher.
 *  * A newer layout from another device is applied right away if it arrives just after the launcher
 *    comes to the foreground, otherwise when the user leaves the launcher (applying means restarting
 *    the launcher process, which must never happen under the user's finger).
 *  * If both sides changed, the most recent edit wins and the overwritten local layout is kept as a
 *    backup the user can restore from the settings screen.
 */
class CloudSyncManager private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = SyncPrefs(appContext)
    val auth = AuthManager(appContext)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val syncMutex = Mutex()
    private val requests = Channel<Request>(Channel.UNLIMITED)

    private var store: CloudStore? = null
    private var listener: ListenerRegistration? = null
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
        ),
    )
    val ui: StateFlow<SyncUiState> = _ui.asStateFlow()

    private enum class Reason { LIVE, LAYOUT_CHANGED, FOREGROUND, SIGNED_IN, GROUP_CHANGED, BACKGROUND, USER }

    private enum class Resolution { USE_CLOUD, KEEP_THIS_DEVICE }

    private data class Request(
        val reason: Reason,
        val resolution: Resolution? = null,
        val attempt: Int = 0,
    ) {
        /** Requests queued close together run once, with the most urgent reason and any explicit choice. */
        fun mergedWith(other: Request): Request = Request(
            reason = if (other.reason.ordinal > reason.ordinal) other.reason else reason,
            resolution = other.resolution ?: resolution,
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
        scope.launch {
            delay(SETTLE_DELAY_MS)
            syncMutex.withLock {
                val local = prefs.load()
                if (local.settlePending) {
                    prefs.save(local.copy(fingerprint = LocalFingerprint.compute(appContext), settlePending = false))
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

    private fun isActive(): Boolean =
        prefs.enabled && signedUid() != null && _ui.value.currentGroup != null

    private fun signedUid(): String? = (auth.state.value as? AuthState.SignedIn)?.uid

    private fun send(reason: Reason, resolution: Resolution? = null) {
        requests.trySend(Request(reason, resolution))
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
            guarded("loading your account", quiet = true) {
                refreshAccount()
                if (startedActivities > 0) attachListener()
                send(Reason.SIGNED_IN)
            }
        } else {
            detachListener()
            _ui.update { it.copy(account = null, pendingChoice = null, pendingRemote = null) }
        }
    }

    fun signOut() {
        scope.launch {
            detachListener()
            auth.signOut()
            prefs.clearAccountData()
            store = null
            _ui.update { it.copy(account = null, pendingChoice = null, pendingRemote = null, message = null, lastSyncedAtMs = 0) }
        }
    }

    // ------------------------------------------------------------------ account: groups and devices

    private suspend fun refreshAccount() {
        val uid = signedUid() ?: return
        val store = store ?: return
        val loaded = store.loadAccount(uid)
        val now = System.currentTimeMillis()
        val registered = GroupRules.registerDevice(loaded, prefs.deviceId, prefs.defaultDeviceName, Build.MODEL, now)
        val known = loaded.device(prefs.deviceId)
        val account = if (known == null || now - known.lastSeenMs > LAST_SEEN_REFRESH_MS) {
            store.persist(uid, loaded, registered)
            registered
        } else {
            loaded
        }
        _ui.update { it.copy(account = account) }
        val groupId = account.groupOf(prefs.deviceId)?.id
        if (groupId != prefs.groupId) onOwnGroupChanged(groupId)
    }

    /** This device was moved to another group (or lost its group): forget what we tracked about the old one. */
    private fun onOwnGroupChanged(newGroupId: String?) {
        prefs.groupId = newGroupId
        prefs.save(prefs.load().forGroupChange())
        _ui.update { it.copy(pendingChoice = null, pendingRemote = null) }
        detachListener()
        if (newGroupId != null) {
            if (startedActivities > 0) attachListener()
            send(Reason.GROUP_CHANGED)
        }
    }

    /** Applies a group/device rule to a fresh copy of the account and writes the difference back. */
    private suspend fun changeAccount(operation: (AccountState) -> GroupResult): Boolean {
        val uid = signedUid() ?: return false
        val store = store ?: return false
        val loaded = store.loadAccount(uid)
        val now = System.currentTimeMillis()
        val base = GroupRules.registerDevice(loaded, prefs.deviceId, prefs.defaultDeviceName, Build.MODEL, now)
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
        _ui.update { it.copy(pendingChoice = null, message = null) }
        send(Reason.USER, if (useCloud) Resolution.USE_CLOUD else Resolution.KEEP_THIS_DEVICE)
    }

    /** Brings back the layout that a sync conflict overwrote on this device, and makes it the group's layout again. */
    fun restoreConflictBackup() = operation("restoring your previous layout") {
        syncMutex.withLock {
            val bytes = CloudBackup.readConflictBackup(appContext) ?: return@withLock report("There is no backup to restore.")
            if (!CloudBackup.apply(appContext, bytes)) return@withLock report("Could not restore the backup.")
            CloudBackup.deleteConflictBackup(appContext)
            // A fingerprint that can never match marks the restored layout as an unsynced local edit,
            // so the next sync pushes it instead of pulling the cloud copy back over it.
            prefs.save(prefs.load().copy(fingerprint = FORCE_DIRTY, settlePending = false, localUpdatedAtMs = System.currentTimeMillis()))
            restartLauncher(appContext)
        }
    }

    fun deleteCloudData() = operation("deleting your cloud data") {
        val uid = signedUid() ?: return@operation
        store?.deleteEverything(uid)
        prefs.groupId = null
        prefs.save(prefs.load().forGroupChange())
        refreshAccount()
        _ui.update { it.copy(message = "Your cloud data was deleted.", pendingChoice = null, pendingRemote = null) }
    }

    // ------------------------------------------------------------------ the sync itself

    private suspend fun process(request: Request) {
        if (signedUid() == null || store == null || !prefs.enabled) return
        if (request.reason == Reason.FOREGROUND || request.reason == Reason.USER) {
            guarded("refreshing your account", quiet = request.reason != Reason.USER) { refreshAccount() }
        }
        val group = _ui.value.currentGroup ?: return
        val uid = signedUid() ?: return
        val store = store ?: return
        syncMutex.withLock {
            guarded("syncing", quiet = request.reason != Reason.USER) { syncLocked(uid, store, group, request) }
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
        val action = when (request.resolution) {
            Resolution.USE_CLOUD -> if (remote != null) SyncAction.Pull(conflict = true) else SyncAction.Push
            Resolution.KEEP_THIS_DEVICE -> SyncAction.Push
            null -> SyncDecider.decide(inputs, remote?.toRemoteMeta(), localIsPristine = false)
        }
        when (action) {
            SyncAction.Noop -> _ui.update { it.copy(pendingChoice = null, pendingRemote = null) }
            is SyncAction.AdoptBase -> prefs.save(inputs.copy(baseRevision = action.revision))
            SyncAction.AskUser -> _ui.update { it.copy(pendingChoice = PendingChoice(remote!!, group.name)) }
            SyncAction.Push -> push(uid, store, group, inputs, fingerprint, request, now)
            is SyncAction.Pull -> pull(uid, store, group, inputs, remote!!, action, request, now)
        }
    }

    private suspend fun push(
        uid: String,
        store: CloudStore,
        group: SyncGroup,
        inputs: app.lawnchair.sync.core.SyncLocal,
        fingerprint: String,
        request: Request,
        now: Long,
    ) {
        val bytes = CloudBackup.export(appContext)
        val result = store.upload(
            uid = uid,
            groupId = group.id,
            data = bytes,
            local = inputs.copy(dirty = true),
            deviceName = _ui.value.currentDevice?.name ?: prefs.defaultDeviceName,
            appVersion = BuildConfig.VERSION_CODE.toLong(),
            schema = CloudBackup.SCHEMA,
            nowMs = now,
            force = request.resolution == Resolution.KEEP_THIS_DEVICE,
        )
        when (result) {
            is UploadResult.Done -> {
                prefs.save(inputs.copy(baseRevision = result.meta.revision, fingerprint = fingerprint, lastSyncedAtMs = now, dirty = false))
                _ui.update { it.copy(lastSyncedAtMs = now, pendingChoice = null, pendingRemote = null, message = null) }
            }
            is UploadResult.Rejected -> when {
                result.action == SyncAction.AskUser -> {
                    val remote = store.fetchMeta(uid, group.id)
                    if (remote != null) _ui.update { it.copy(pendingChoice = PendingChoice(remote, group.name)) }
                }
                // Another device uploaded between our check and our write: decide again from scratch.
                request.attempt < MAX_ATTEMPTS -> requests.trySend(request.copy(attempt = request.attempt + 1))
                else -> report("Another device keeps changing this layout. Try again in a moment.")
            }
        }
    }

    private suspend fun pull(
        uid: String,
        store: CloudStore,
        group: SyncGroup,
        inputs: app.lawnchair.sync.core.SyncLocal,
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

        val sinceForeground = SystemClock.elapsedRealtime() - foregroundSinceMs
        val applyNow = request.resolution != null ||
            request.reason == Reason.USER ||
            request.reason == Reason.BACKGROUND ||
            (request.reason == Reason.FOREGROUND && !action.conflict && sinceForeground < FOREGROUND_APPLY_WINDOW_MS)
        if (!applyNow) {
            _ui.update { it.copy(pendingRemote = meta) }
            return
        }

        val downloaded = store.download(uid, group.id) ?: return report("Could not download the layout. Try again.")
        if (action.conflict) {
            CloudBackup.saveConflictBackup(appContext, CloudBackup.export(appContext))
            prefs.conflictBackupAtMs = now
        }
        if (!CloudBackup.apply(appContext, downloaded.bytes)) return report("Could not apply the layout from the cloud.")

        // The restored files are only fully in place after the launcher restarts and re-binds, so the
        // baseline fingerprint is captured later (see onWorkspaceBound) rather than now.
        prefs.save(inputs.copy(baseRevision = downloaded.meta.revision, fingerprint = null, settlePending = true, lastSyncedAtMs = now))
        if (request.reason == Reason.BACKGROUND) exitProcess(0) else restartLauncher(appContext)
    }

    // ------------------------------------------------------------------ live updates

    @Synchronized
    private fun attachListener() {
        if (listener != null || !prefs.enabled) return
        val uid = signedUid() ?: return
        val store = store ?: return
        val group = _ui.value.currentGroup ?: return
        var first = true
        listener = store.listen(
            uid = uid,
            groupId = group.id,
            onMeta = {
                // The first callback just reports the current state, which the foreground sync covers.
                if (first) first = false else send(Reason.LIVE)
            },
            onError = { Log.w(TAG, "cloud listener error", it) },
        )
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
            if (!quiet) report("Timed out while $what. Check your connection.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.w(TAG, "failed while $what", e)
            if (!(quiet && isTransient(e))) report(AuthManager.describe(e) ?: "Something went wrong while $what.")
        } finally {
            _ui.update { it.copy(busy = false, hasConflictBackup = CloudBackup.hasConflictBackup(appContext)) }
        }
    }

    private fun isTransient(e: Throwable): Boolean =
        e is FirebaseFirestoreException && (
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
        private const val SETTLE_DELAY_MS = 2_000L
        private const val FOREGROUND_APPLY_WINDOW_MS = 10_000L
        private const val OPERATION_TIMEOUT_MS = 60_000L
        private const val LAST_SEEN_REFRESH_MS = 6 * 60 * 60 * 1000L
        private const val MAX_ATTEMPTS = 2

        val INSTANCE = MainThreadInitializedObject(::CloudSyncManager)
    }
}
