package com.ilieinc.harborlauncher.update

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.android.launcher3.R
import com.ilieinc.harborlauncher.ui.preferences.PreferenceActivity
import com.ilieinc.harborlauncher.ui.preferences.navigation.AppUpdates
import com.ilieinc.harborlauncher.update.core.UpdateCandidate

/** The "App updates" notification channel and the notifications Harbor's updater posts. */
object UpdateNotifications {
    private const val CHANNEL_ID = "harbor_app_updates"
    const val ID_UPDATE = 0x4842_0001
    const val ID_FEED = 0x4842_0002

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.app_updates_channel), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = context.getString(R.string.app_updates_channel_description)
            },
        )
    }

    fun canPost(context: Context): Boolean = (
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        ) &&
        NotificationManagerCompat.from(context).areNotificationsEnabled()

    private fun builder(context: Context) = NotificationCompat.Builder(context, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_harbor_update)
        .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
        .setContentIntent(openSettings(context))

    private fun post(context: Context, builder: NotificationCompat.Builder) {
        if (!canPost(context)) return
        ensureChannel(context)
        try {
            NotificationManagerCompat.from(context).notify(ID_UPDATE, builder.build())
        } catch (e: SecurityException) {
            // Permission revoked between the check and the post.
        }
    }

    fun showAvailable(context: Context, candidate: UpdateCandidate) {
        post(
            context,
            builder(context)
                .setContentTitle(context.getString(R.string.app_updates_notif_available_title, candidate.displayVersion))
                .setContentText(context.getString(R.string.app_updates_notif_available_text))
                .setAutoCancel(true)
                .addAction(0, context.getString(R.string.app_updates_download), actionIntent(context, UpdateActionReceiver.ACTION_DOWNLOAD)),
        )
    }

    fun showProgress(context: Context, version: String, progress: Float) {
        post(
            context,
            builder(context)
                .setContentTitle(context.getString(R.string.app_updates_notif_downloading, version))
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .setSilent(true)
                .setProgress(100, (progress * 100).toInt(), progress <= 0f),
        )
    }

    fun showReady(context: Context, version: String) {
        post(
            context,
            builder(context)
                .setContentTitle(context.getString(R.string.app_updates_notif_ready_title, version))
                .setContentText(context.getString(R.string.app_updates_notif_ready_text))
                .setContentIntent(installIntent(context))
                .setAutoCancel(true)
                .addAction(0, context.getString(R.string.app_updates_install), installIntent(context)),
        )
    }

    fun showSignatureMismatch(context: Context, version: String) {
        post(
            context,
            builder(context)
                .setContentTitle(context.getString(R.string.app_updates_notif_mismatch_title, version))
                .setContentText(context.getString(R.string.app_updates_signature_mismatch))
                .setStyle(NotificationCompat.BigTextStyle().bigText(context.getString(R.string.app_updates_signature_mismatch)))
                .setAutoCancel(true),
        )
    }

    /** Harbor Feed from this launcher's release is downloaded and ready to install. */
    fun showFeedReady(context: Context, version: String) {
        if (!canPost(context)) return
        ensureChannel(context)
        val install = PendingIntent.getActivity(
            context,
            4,
            Intent(context, UpdateInstallActivity::class.java)
                .putExtra(UpdateInstallActivity.EXTRA_FEED, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = builder(context)
            .setContentTitle(context.getString(R.string.app_updates_feed_notif_title, version))
            .setContentText(context.getString(R.string.app_updates_feed_notif_text))
            .setContentIntent(install)
            .setAutoCancel(true)
            .addAction(0, context.getString(R.string.app_updates_install), install)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(ID_FEED, notification)
        } catch (e: SecurityException) {
            // Permission revoked between the check and the post.
        }
    }

    fun cancelFeed(context: Context) {
        NotificationManagerCompat.from(context).cancel(ID_FEED)
    }

    fun cancel(context: Context) {
        NotificationManagerCompat.from(context).cancel(ID_UPDATE)
    }

    private fun openSettings(context: Context): PendingIntent {
        val intent = PreferenceActivity.createIntent(context, AppUpdates).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return PendingIntent.getActivity(context, 1, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun installIntent(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        2,
        Intent(context, UpdateInstallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun actionIntent(context: Context, action: String): PendingIntent = PendingIntent.getBroadcast(
        context,
        3,
        Intent(context, UpdateActionReceiver::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}
