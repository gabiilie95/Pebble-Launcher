package com.ilieinc.harborlauncher

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.IntentCompat
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * [Harbor] Invisible activity that shows the system runtime-permission prompt and reports back.
 *
 * At a Glance data sources run outside any activity, so they use [requestRuntimePermissions] from their
 * `startSetup(activity)` hook to ask for what they need (calendar, location).
 */
class PermissionRequestActivity : ComponentActivity() {

    private var resultSent = false

    private val launcher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        sendResult(results.isNotEmpty() && results.values.all { it })
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return // The prompt is already showing; its result still arrives.
        val permissions: Array<String> = intent.getStringArrayExtra(EXTRA_PERMISSIONS)?.filterNotNull()?.toTypedArray() ?: emptyArray()
        if (permissions.isEmpty() || permissions.all(::isGranted)) {
            sendResult(permissions.isNotEmpty())
            finish()
            return
        }
        launcher.launch(permissions)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) sendResult(false)
    }

    private fun isGranted(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun sendResult(granted: Boolean) {
        if (resultSent) return
        resultSent = true
        IntentCompat.getParcelableExtra(intent, EXTRA_CALLBACK, ResultReceiver::class.java)
            ?.send(if (granted) Activity.RESULT_OK else Activity.RESULT_CANCELED, null)
    }

    companion object {
        private const val EXTRA_PERMISSIONS = "harbor.permissions"
        private const val EXTRA_CALLBACK = "harbor.callback"

        fun hasPermissions(context: Context, vararg permissions: String) = permissions.all {
            context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
        }

        /** Shows the system prompt for [permissions] and returns true when all of them are granted. */
        suspend fun requestRuntimePermissions(activity: Activity, vararg permissions: String): Boolean {
            if (hasPermissions(activity, *permissions)) return true
            return suspendCancellableCoroutine { continuation ->
                val receiver = object : ResultReceiver(Handler(Looper.getMainLooper())) {
                    override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                        if (continuation.isActive) continuation.resume(resultCode == Activity.RESULT_OK)
                    }
                }
                activity.startActivity(
                    Intent(activity, PermissionRequestActivity::class.java)
                        .putExtra(EXTRA_PERMISSIONS, arrayOf(*permissions))
                        .putExtra(EXTRA_CALLBACK, receiver),
                )
            }
        }
    }
}
