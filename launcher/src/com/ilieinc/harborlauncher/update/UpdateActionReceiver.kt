package com.ilieinc.harborlauncher.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Handles the "Download" button on the "update available" notification. */
class UpdateActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_DOWNLOAD) {
            UpdateJobService.enqueueDownload(context)
        }
    }

    companion object {
        const val ACTION_DOWNLOAD = "com.ilieinc.harborlauncher.update.DOWNLOAD"
    }
}
