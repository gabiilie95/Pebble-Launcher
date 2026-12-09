package com.ilieinc.harborlauncher.feed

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
        val caller = context.packageManager.getNameForUid(getCallingUid())
        if (!FeedProxy.isTrustedCaller(context, getCallingUid())) {
            FeedLog.add(context, "Refused $caller: not signed with Harbor Feed's key")
            return
        }
        FeedLog.add(context, "$caller asked for the feed")
        onActive(this)
        val connection = object : ServiceConnection {
            private var connected = false

            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                if (connected) return
                connected = true
                FeedLog.add(context, "Google app connected (${name.shortClassName})")
                try {
                    cb.onServiceConnected(name, FeedProxy(context, service))
                } catch (e: RemoteException) {
                    Log.w(TAG, "Launcher went away while connecting", e)
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                if (!connected) return
                connected = false
                FeedLog.add(context, "Google app disconnected")
                try {
                    cb.onServiceDisconnected(name)
                } catch (e: RemoteException) {
                    Log.w(TAG, "Launcher went away while disconnecting", e)
                }
            }

            override fun onNullBinding(name: ComponentName) {
                // The Google app accepted the bind but returned no overlay: it does not serve this client.
                FeedLog.add(context, "Google app refused the connection (no overlay returned)")
            }

            override fun onBindingDied(name: ComponentName) {
                FeedLog.add(context, "Google app connection died; Harbor will reconnect on its next start")
                onServiceDisconnected(name)
            }
        }
        val bound = try {
            context.bindService(googleIntent, connection, flags)
        } catch (e: SecurityException) {
            FeedLog.add(context, "Not allowed to bind to the Google app", e)
            false
        }
        if (bound) {
            synchronized(connections) { connections += connection }
        } else {
            FeedLog.add(context, "Could not bind to the Google app's feed service (is the Google app installed and enabled?)")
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
