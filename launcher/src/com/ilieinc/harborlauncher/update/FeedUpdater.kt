package com.ilieinc.harborlauncher.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.FileProvider
import com.ilieinc.harborlauncher.HarborFeed
import com.ilieinc.harborlauncher.update.core.FeedPicker
import com.ilieinc.harborlauncher.update.core.ReleaseAsset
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
 * Keeps the Harbor Feed companion app on the same release as this launcher: downloads `HarborFeed-<tag>.apk`
 * from the launcher's own GitHub release, checks it (SHA-256, package name, same signing key as Harbor) and hands it
 * to the system installer. Release builds only; debug builds reach the Google app without Harbor Feed.
 */
object FeedUpdater {
    private const val TAG = "FeedUpdater"
    private const val APK_NAME = "HarborFeed-update.apk"

    sealed interface Status {
        data object Idle : Status
        data object UpToDate : Status
        data object Working : Status
        data class ReadyToInstall(val version: String) : Status
        data object Failed : Status
    }

    private val _status = MutableStateFlow<Status>(Status.Idle)
    val status: StateFlow<Status> = _status
    private val mutex = Mutex()

    /** The installed Harbor Feed's versionName (its release tag for CI builds), or null when not installed. */
    fun installedVersion(context: Context): String? = try {
        context.packageManager.getPackageInfo(HarborFeed.PACKAGE_NAME, 0).versionName ?: ""
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    fun needsUpdate(context: Context): Boolean = FeedPicker.needsUpdate(HarborUpdater.installed, installedVersion(context))

    private fun apkFile(context: Context) = UpdateFiles.file(context, APK_NAME)

    /** Finds and downloads the matching Harbor Feed APK. Safe to call from the main thread. */
    suspend fun prepare(context: Context): Status = withContext(Dispatchers.IO) {
        mutex.withLock {
            val installed = HarborUpdater.installed
            if (!needsUpdate(context)) return@withLock Status.UpToDate.also { _status.value = it }
            _status.value = Status.Working
            val result = try {
                val asset = FeedPicker.pick(GitHubReleases(HarborUpdater.repo).list(), installed, installedVersion(context))
                if (asset == null) {
                    Log.w(TAG, "No Harbor Feed APK in release ${installed.releaseTag}")
                    Status.Failed
                } else if (download(context, asset)) {
                    Status.ReadyToInstall(installed.releaseTag)
                } else {
                    Status.Failed
                }
            } catch (e: IOException) {
                Log.w(TAG, "Harbor Feed download failed", e)
                Status.Failed
            } catch (e: Exception) {
                Log.e(TAG, "Harbor Feed download failed", e)
                Status.Failed
            }
            _status.value = result
            result
        }
    }

    private fun download(context: Context, asset: ReleaseAsset): Boolean {
        val file = apkFile(context)
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "$APK_NAME.part")
        val digest = MessageDigest.getInstance("SHA-256")
        GitHubReleases(HarborUpdater.repo).open(asset).use { body ->
            body.byteStream().use { input ->
                tmp.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        digest.update(buffer, 0, n)
                    }
                }
            }
        }
        val sha = digest.digest().joinToString("") { "%02x".format(it) }
        if (asset.sha256 != null && !asset.sha256.equals(sha, ignoreCase = true)) {
            Log.e(TAG, "SHA-256 mismatch for ${asset.name}")
            tmp.delete()
            return false
        }
        file.delete()
        if (!tmp.renameTo(file)) {
            tmp.delete()
            return false
        }
        if (!isHarborFeedSignedLikeUs(context, file)) {
            Log.e(TAG, "${asset.name} is not Harbor Feed signed with Harbor's key")
            file.delete()
            return false
        }
        return true
    }

    /** The system installer intent for the downloaded Harbor Feed APK, or null when there is none. */
    fun installIntent(context: Context): Intent? {
        val file = apkFile(context)
        if (!file.exists()) return null
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** Drops the download once Harbor Feed matches again (for example after it was installed). */
    fun refresh(context: Context) {
        UpdateFiles.migrateFromCache(context, APK_NAME)
        if (_status.value is Status.ReadyToInstall && !apkFile(context).exists()) {
            // The download is gone: stop offering to install it.
            _status.value = Status.Idle
            UpdateNotifications.cancelFeed(context)
        }
        if (!needsUpdate(context)) {
            apkFile(context).delete()
            _status.value = Status.UpToDate
            UpdateNotifications.cancelFeed(context)
        } else if (_status.value == Status.Idle && apkFile(context).exists()) {
            _status.value = Status.ReadyToInstall(HarborUpdater.installed.releaseTag)
        }
    }

    @Suppress("DEPRECATION")
    private fun isHarborFeedSignedLikeUs(context: Context, file: File): Boolean {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val archive = pm.getPackageArchiveInfo(file.path, flags) ?: return false
        if (archive.packageName != HarborFeed.PACKAGE_NAME) return false
        val self = pm.getPackageInfo(context.packageName, flags)
        val a = signers(archive)
        return a.isNotEmpty() && a == signers(self)
    }

    @Suppress("DEPRECATION")
    private fun signers(info: PackageInfo): Set<String> {
        val sigs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.signingInfo?.apkContentsSigners else info.signatures
        return sigs.orEmpty().map { it.toCharsString() }.toSet()
    }
}
