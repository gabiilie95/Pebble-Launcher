package io.github.gabiilie95.harbor.feed

import amirz.aidlbridge.IBridge
import amirz.aidlbridge.IBridgeCallback
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Process
import android.os.RemoteException
import android.util.Log

/**
 * One launcher's link to the Google app, speaking the `amirz.aidlbridge.IBridge` protocol that Harbor's
 * `LauncherClientBridge` already understands: the launcher calls [bindService], this binds to the Google app's
 * overlay service under Harbor Feed's own name, and hands the launcher a [FeedProxy] of the Google app's binder.
 */
internal class FeedConnection(
    private val context: Context,
    launcherIntent: Intent,
    private val onActive: (FeedConnection) -> Unit,
) : IBridge.Stub() {

    private val googleIntent: Intent = launcherIntent.cloneFilter().apply {
        setPackage(GOOGLE_APP)
        // The Google app checks the client named in the URI, so name Harbor Feed (which it trusts), keeping the
        // launcher's version query parameters.
        data = launcherIntent.data!!.buildUpon()
            .encodedAuthority("${context.packageName}:${Process.myUid()}")
            .build()
    }

    private val connections = mutableSetOf<ServiceConnection>()

    override fun bindService(cb: IBridgeCallback, flags: Int) {
        if (!FeedProxy.isTrustedCaller(context, getCallingUid())) {
            Log.w(TAG, "Refusing feed connection from uid ${getCallingUid()}: not signed with Harbor's key")
            return
        }
        onActive(this)
        val connection = object : ServiceConnection {
            private var connected = false

            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                if (connected) return
                connected = true
                try {
                    cb.onServiceConnected(name, FeedProxy(context, service))
                } catch (e: RemoteException) {
                    Log.w(TAG, "Launcher went away while connecting", e)
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                if (!connected) return
                connected = false
                try {
                    cb.onServiceDisconnected(name)
                } catch (e: RemoteException) {
                    Log.w(TAG, "Launcher went away while disconnecting", e)
                }
            }
        }
        val bound = try {
            context.bindService(googleIntent, connection, flags)
        } catch (e: SecurityException) {
            Log.e(TAG, "The Google app refused the feed connection", e)
            false
        }
        if (bound) {
            synchronized(connections) { connections += connection }
        } else {
            Log.w(TAG, "Could not bind to the Google app's feed. Is the Google app installed and up to date?")
        }
    }

    fun disconnect() {
        val toClose = synchronized(connections) { connections.toList().also { connections.clear() } }
        toClose.forEach {
            runCatching { context.unbindService(it) }
            it.onServiceDisconnected(null)
        }
    }

    private companion object {
        const val TAG = "HarborFeed"
        const val GOOGLE_APP = "com.google.android.googlequicksearchbox"
    }
}
