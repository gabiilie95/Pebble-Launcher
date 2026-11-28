package io.github.gabiilie95.harbor.feed

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.util.Log

/**
 * The service Harbor binds to in place of the Google app's overlay service.
 *
 * Each bind (one per launcher, identified by the `app://<package>:<uid>` data URI) gets its own [FeedConnection].
 * Only the most recent launcher stays connected to the Google app, as the Google app itself allows only one.
 */
class FeedBridgeService : Service() {

    private val connections = mutableMapOf<Intent.FilterComparison, FeedConnection>()

    override fun onBind(intent: Intent): IBinder? {
        val caller = intent.data ?: return null
        Log.d(TAG, "Bind from $caller")
        val key = Intent.FilterComparison(intent)
        return connections.getOrPut(key) {
            FeedConnection(applicationContext, intent) { active ->
                connections.values.filter { it !== active }.forEach { it.disconnect() }
            }
        }
    }

    override fun onUnbind(intent: Intent): Boolean {
        Log.d(TAG, "Unbind from ${intent.data}")
        connections.remove(Intent.FilterComparison(intent))?.disconnect()
        return false
    }

    override fun onDestroy() {
        connections.values.forEach { it.disconnect() }
        connections.clear()
        super.onDestroy()
    }

    private companion object {
        const val TAG = "HarborFeed"
    }
}
