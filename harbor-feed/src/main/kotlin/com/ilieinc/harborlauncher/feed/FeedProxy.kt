package com.ilieinc.harborlauncher.feed

import android.content.Context
import android.content.pm.PackageManager
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.Process

/**
 * Forwards every transaction from the launcher to the Google app's overlay binder, so the Google app sees
 * Harbor Feed as its client. Callers must be signed with the same key as Harbor Feed, so only Harbor (and not any
 * other app on the device) can borrow Harbor Feed's access to the feed.
 */
internal class FeedProxy(
    private val context: Context,
    private val target: IBinder,
) : Binder() {

    @Volatile private var loggedFirstCall = false

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        val uid = getCallingUid()
        if (!isTrustedCaller(context, uid)) {
            throw SecurityException("uid $uid is not signed with Harbor's key")
        }
        if (!loggedFirstCall) {
            loggedFirstCall = true
            FeedLog.add(context, "Relaying Harbor's calls to the Google app")
        }
        return try {
            target.transact(code, data, reply, flags)
        } catch (e: Exception) {
            FeedLog.add(context, "Google app call $code failed", e)
            throw e
        }
    }

    companion object {
        private val trusted = mutableMapOf<Int, Boolean>()

        fun isTrustedCaller(context: Context, uid: Int): Boolean = synchronized(trusted) {
            trusted.getOrPut(uid) {
                uid == Process.myUid() ||
                    context.packageManager.checkSignatures(uid, Process.myUid()) == PackageManager.SIGNATURE_MATCH
            }
        }
    }
}
