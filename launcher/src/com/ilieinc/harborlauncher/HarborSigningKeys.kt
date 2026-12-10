package com.ilieinc.harborlauncher

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/**
 * The keys Harbor is signed with. GitHub builds and Harbor Feed use Harbor's own release key; Google Play re-signs
 * the Play build with its app signing key. So a Play install trusts a Harbor Feed from GitHub by its key, not by
 * a signature match. Keep in step with Harbor Feed's `HarborKeys`.
 */
object HarborSigningKeys {
    /** SHA-256 of the certificates, as Play Console and `keytool -printcert` show them. */
    private val TRUSTED_SHA256 = listOf(
        // Harbor release key (GitHub Releases, Harbor Feed).
        "20:BC:C4:64:5A:3E:CD:A4:DA:81:92:D4:4F:78:93:0E:8D:78:7A:B5:9D:29:3F:65:1A:0D:4F:82:C0:A4:11:2B",
        // Google Play app signing keys (Play Store installs): the classic key and the quantum-safe one Play Console
        // lists next to it.
        "95:F5:BC:D9:07:81:94:2F:FC:2A:40:B6:A6:D7:9F:E5:69:F0:F4:22:0D:F4:A2:07:3A:8A:9C:CB:61:A3:BF:E9",
        "49:CD:B3:2D:87:11:5E:9C:87:4A:C9:58:6A:A2:BE:96:BA:1F:2C:E8:1C:51:9F:10:C2:A5:82:A6:B2:C5:83:E1",
    ).map(::hexToBytes)

    /** True when [packageName] is signed like this app or with one of Harbor's keys. */
    fun isTrustedPackage(context: Context, packageName: String): Boolean = try {
        val pm = context.packageManager
        pm.checkSignatures(context.packageName, packageName) == PackageManager.SIGNATURE_MATCH ||
            (
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                    TRUSTED_SHA256.any { pm.hasSigningCertificate(packageName, it, PackageManager.CERT_INPUT_SHA256) }
                )
    } catch (_: Exception) {
        false
    }

    private fun hexToBytes(hex: String): ByteArray = hex.split(':').map { it.toInt(16).toByte() }.toByteArray()
}
