package com.ilieinc.harborlauncher.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.FileProvider
import com.android.launcher3.BuildConfig
import com.ilieinc.harborlauncher.update.core.InstalledBuild
import com.ilieinc.harborlauncher.update.core.UpdateCandidate
import com.ilieinc.harborlauncher.update.core.UpdatePicker
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Harbor's own updater: reads the repository's GitHub Releases, downloads the newer APK, checks it and hands it to
 * the system installer. Debug builds follow the rolling `dev-latest` build; release builds follow the `v*` tags.
 * Process-wide; used by [UpdateJobService] in the background and by the App updates screen.
 */
object HarborUpdater {
    private const val TAG = "HarborUpdater"
    private const val APK_NAME = "Harbor-update.apk"

    sealed interface Status {
        data object Idle : Status
        data object Checking : Status
        data class UpToDate(val checkedAtMs: Long) : Status
        data class Available(val candidate: UpdateCandidate) : Status
        data class Downloading(val candidate: UpdateCandidate, val progress: Float) : Status
        data class ReadyToInstall(val version: String, val file: File) : Status

        /** The APK is signed with a different key than this install, so Android will refuse it. */
        data class SignatureMismatch(val version: String) : Status
        data class Failed(val reason: Reason) : Status
    }

    enum class Reason { NOT_FOUND, NETWORK, CORRUPT, OTHER }

    private val _status = MutableStateFlow<Status>(Status.Idle)
    val status: StateFlow<Status> = _status

    private val mutex = Mutex()

    val repo: String get() = BuildConfig.HARBOR_UPDATE_REPO

    val installed: InstalledBuild
        get() = InstalledBuild(
            isDevBuild = BuildConfig.DEBUG,
            releaseTag = BuildConfig.HARBOR_RELEASE_TAG,
            commit = BuildConfig.COMMIT_HASH,
            runNumber = BuildConfig.HARBOR_RUN_NUMBER,
        )

    /** Identifies this exact build, so a download made by an older build is dropped after updating. */
    private val buildId: String get() = "${BuildConfig.VERSION_DISPLAY_NAME}/${BuildConfig.COMMIT_HASH}/${BuildConfig.HARBOR_RELEASE_TAG}"

    fun apkFile(context: Context): File = UpdateFiles.file(context, APK_NAME)

    /** Restores the "ready to install" state after a restart, and drops a download this build made obsolete. */
    fun restore(context: Context) {
        val prefs = UpdatePrefs(context)
        UpdateFiles.migrateFromCache(context, APK_NAME)
        if (dropIfMissing(context)) return
        val file = apkFile(context)
        if (prefs.downloadedByBuild != buildId || !file.exists()) {
            if (prefs.downloadedKey != null || file.exists()) clearDownload(context)
            return
        }
        val version = prefs.downloadedVersion ?: return
        if (_status.value == Status.Idle) _status.value = Status.ReadyToInstall(version, file)
    }

    /**
     * Makes sure a "ready to install" state still has its APK. When the file is gone, drops the stale state and its
     * notification, so nothing claims a download that does not exist. Returns true when the download is missing.
     */
    fun dropIfMissing(context: Context): Boolean {
        val prefs = UpdatePrefs(context)
        val ready = _status.value is Status.ReadyToInstall || prefs.downloadedKey != null
        if (!ready || apkFile(context).exists()) return false
        Log.w(TAG, "Downloaded update is missing; dropping the ready state")
        val wasKey = prefs.downloadedKey
        clearDownload(context)
        // Let the next check announce (and auto-download) the same update again.
        if (wasKey != null && prefs.notifiedKey == wasKey) prefs.notifiedKey = null
        UpdateNotifications.cancel(context)
        return true
    }

    /**
     * Checks GitHub. Returns the update to offer, or null when up to date or the check failed.
     * Safe to call from the main thread (the settings screen does): the network work runs on [Dispatchers.IO].
     */
    suspend fun check(context: Context): UpdateCandidate? = withContext(Dispatchers.IO) { checkLocked(context) }

    private suspend fun checkLocked(context: Context): UpdateCandidate? = mutex.withLock {
        val prefs = UpdatePrefs(context)
        dropIfMissing(context)
        val ready = _status.value as? Status.ReadyToInstall
        _status.value = Status.Checking
        try {
            val releases = GitHubReleases(repo).list()
            prefs.lastCheckedAtMs = System.currentTimeMillis()
            val candidate = UpdatePicker.pick(releases, installed, prefs.includePrereleases)
            _status.value = when {
                candidate == null -> Status.UpToDate(prefs.lastCheckedAtMs)

                // Already downloaded and still the newest: keep offering the install.
                ready != null && prefs.downloadedKey == candidate.key -> ready

                else -> Status.Available(candidate)
            }
            candidate
        } catch (e: GitHubReleases.NotFoundException) {
            Log.w(TAG, "Releases not readable (is the repository public?)", e)
            _status.value = ready ?: Status.Failed(Reason.NOT_FOUND)
            null
        } catch (e: IOException) {
            Log.w(TAG, "Update check failed", e)
            _status.value = ready ?: Status.Failed(Reason.NETWORK)
            null
        } catch (e: Exception) {
            Log.e(TAG, "Update check failed", e)
            _status.value = ready ?: Status.Failed(Reason.OTHER)
            null
        }
    }

    /**
     * Downloads [candidate], verifies its SHA-256 (when GitHub reports one), package name and signing key.
     * [onProgress] gets 0..1.
     */
    suspend fun download(context: Context, candidate: UpdateCandidate, onProgress: (Float) -> Unit = {}): Status = withContext(Dispatchers.IO) { downloadLocked(context, candidate, onProgress) }

    private suspend fun downloadLocked(context: Context, candidate: UpdateCandidate, onProgress: (Float) -> Unit): Status = mutex.withLock {
        val prefs = UpdatePrefs(context)
        val file = apkFile(context)
        _status.value = Status.Downloading(candidate, 0f)
        val result = try {
            clearDownload(context)
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "$APK_NAME.part")
            val digest = MessageDigest.getInstance("SHA-256")
            GitHubReleases(repo).open(candidate.asset).use { body ->
                val total = body.contentLength().takeIf { it > 0 } ?: candidate.asset.size
                var done = 0L
                var lastReported = -1
                body.byteStream().use { input ->
                    tmp.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                            digest.update(buffer, 0, n)
                            done += n
                            if (total > 0) {
                                val p = (done.toFloat() / total).coerceIn(0f, 1f)
                                val pct = (p * 100).toInt()
                                if (pct != lastReported) {
                                    lastReported = pct
                                    _status.value = Status.Downloading(candidate, p)
                                    onProgress(p)
                                }
                            }
                        }
                    }
                }
            }
            val sha = digest.digest().joinToString("") { "%02x".format(it) }
            val expected = candidate.asset.sha256
            if (expected != null && !expected.equals(sha, ignoreCase = true)) {
                Log.e(TAG, "SHA-256 mismatch: expected $expected, got $sha")
                tmp.delete()
                Status.Failed(Reason.CORRUPT)
            } else if (!tmp.renameTo(file)) {
                tmp.delete()
                Status.Failed(Reason.OTHER)
            } else {
                when (checkApk(context, file)) {
                    ApkCheck.OK, ApkCheck.UNKNOWN -> {
                        prefs.downloadedKey = candidate.key
                        prefs.downloadedVersion = candidate.displayVersion
                        prefs.downloadedByBuild = buildId
                        Status.ReadyToInstall(candidate.displayVersion, file)
                    }

                    ApkCheck.OTHER_KEY -> {
                        file.delete()
                        Status.SignatureMismatch(candidate.displayVersion)
                    }

                    ApkCheck.OTHER_PACKAGE, ApkCheck.UNREADABLE -> {
                        file.delete()
                        Status.Failed(Reason.CORRUPT)
                    }
                }
            }
        } catch (e: IOException) {
            Log.w(TAG, "Update download failed", e)
            Status.Failed(Reason.NETWORK)
        } catch (e: Exception) {
            Log.e(TAG, "Update download failed", e)
            Status.Failed(Reason.OTHER)
        }
        _status.value = result
        result
    }

    fun clearDownload(context: Context) {
        val prefs = UpdatePrefs(context)
        apkFile(context).delete()
        File(apkFile(context).parentFile, "$APK_NAME.part").delete()
        prefs.downloadedKey = null
        prefs.downloadedVersion = null
        prefs.downloadedByBuild = null
        if (_status.value is Status.ReadyToInstall) _status.value = Status.Idle
    }

    fun canInstallPackages(context: Context): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

    /** The system installer intent for the downloaded APK, or null when there is none. */
    fun installIntent(context: Context): Intent? {
        val file = apkFile(context)
        if (!file.exists()) return null
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    private enum class ApkCheck { OK, UNKNOWN, OTHER_KEY, OTHER_PACKAGE, UNREADABLE }

    /** Compares the APK's package name and signing certificates with this install's. */
    @Suppress("DEPRECATION")
    private fun checkApk(context: Context, file: File): ApkCheck {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val archive = pm.getPackageArchiveInfo(file.path, flags) ?: return ApkCheck.UNREADABLE
        if (archive.packageName != context.packageName) return ApkCheck.OTHER_PACKAGE
        val self = try {
            pm.getPackageInfo(context.packageName, flags)
        } catch (e: PackageManager.NameNotFoundException) {
            return ApkCheck.UNKNOWN
        }
        val a = signers(archive)
        val b = signers(self)
        if (a.isEmpty() || b.isEmpty()) return ApkCheck.UNKNOWN
        return if (a == b) ApkCheck.OK else ApkCheck.OTHER_KEY
    }

    @Suppress("DEPRECATION")
    private fun signers(info: PackageInfo): Set<String> {
        val sigs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners
        } else {
            info.signatures
        }
        return sigs.orEmpty().map { it.toCharsString() }.toSet()
    }
}
