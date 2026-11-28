package com.ilieinc.harborlauncher.smartspace.provider

import android.app.Activity
import android.app.Notification
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.service.notification.StatusBarNotification
import android.text.format.DateFormat
import com.android.launcher3.R
import com.ilieinc.harborlauncher.BlankActivity
import com.ilieinc.harborlauncher.NotificationManager
import com.ilieinc.harborlauncher.getAppName
import com.ilieinc.harborlauncher.smartspace.model.SmartspaceAction
import com.ilieinc.harborlauncher.smartspace.model.SmartspaceScores
import com.ilieinc.harborlauncher.smartspace.model.SmartspaceTarget
import com.ilieinc.harborlauncher.ui.preferences.PreferenceActivity
import com.ilieinc.harborlauncher.ui.preferences.components.isNotificationServiceEnabled
import com.ilieinc.harborlauncher.ui.preferences.components.notificationDotsEnabled
import com.ilieinc.harborlauncher.ui.preferences.navigation.General
import java.util.Date
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

/**
 * [Harbor] Running timers and stopwatches in At a Glance, as on Pixel.
 *
 * Read from the clock app's ongoing notification through the notification listener Harbor already uses for
 * notification dots: a count-down chronometer is a timer (ending at `Notification.when`), and
 * `CATEGORY_STOPWATCH` is a stopwatch. Paused timers stop showing a chronometer, so they drop out.
 */
class TimerProvider(context: Context) :
    SmartspaceDataSource(
        context,
        R.string.smartspace_timers,
        { smartspaceTimers },
    ) {

    private val timerIcon = Icon.createWithResource(context, R.drawable.ic_harbor_timer)

    // Looked up on first collection, not while the SmartspaceProvider singleton is being built.
    override val internalTargets = flow { emitAll(NotificationManager.INSTANCE.get(context).notifications) }
        .map { notifications ->
            val now = System.currentTimeMillis()
            notifications
                .mapNotNull { it.toTimer(now) }
                .sortedBy { it.endsAt ?: Long.MAX_VALUE }
                .take(MAX_TIMERS)
                .map { it.toTarget() }
        }

    private data class Timer(val sbn: StatusBarNotification, val title: CharSequence, val endsAt: Long?)

    private fun StatusBarNotification.toTimer(now: Long): Timer? {
        val n = notification ?: return null
        if ((n.flags and Notification.FLAG_ONGOING_EVENT) == 0) return null
        val extras = n.extras ?: return null
        val chronometer = extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER)
        val countDown = extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN)
        val isStopwatch = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            n.category == Notification.CATEGORY_STOPWATCH
        val isTimer = chronometer && countDown && n.`when` > now
        if (!isTimer && !isStopwatch) return null
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.takeIf { it.isNotBlank() }
            ?: getAppName(context)
        return Timer(this, title, if (isTimer) n.`when` else null)
    }

    private fun Timer.toTarget(): SmartspaceTarget {
        val subtitle = endsAt?.let {
            context.getString(R.string.smartspace_timer_ends_at, DateFormat.getTimeFormat(context).format(Date(it)))
        } ?: context.getString(R.string.smartspace_stopwatch_running)
        return SmartspaceTarget(
            id = "harborTimer-${sbn.key}",
            headerAction = SmartspaceAction(
                id = "harborTimerAction-${sbn.key}",
                icon = timerIcon,
                title = title,
                subtitle = subtitle,
                pendingIntent = sbn.notification.contentIntent,
            ),
            score = SmartspaceScores.SCORE_LOW_BATTERY + 0.5f, // above routine cards, below the flashlight
            featureType = SmartspaceTarget.FeatureType.FEATURE_TIMER,
        )
    }

    override suspend fun requiresSetup(): Boolean = isNotificationServiceEnabled(context = context).not() ||
        notificationDotsEnabled(context = context).first().not()

    override suspend fun startSetup(activity: Activity) {
        val intent = PreferenceActivity.createIntent(activity, General)
        val message = activity.getString(
            R.string.event_provider_missing_notification_dots,
            activity.getString(providerName),
        )
        BlankActivity.startBlankActivityDialog(
            activity,
            intent,
            activity.getString(R.string.title_missing_notification_access),
            message,
            context.getString(R.string.title_change_settings),
        )
    }

    companion object {
        private const val MAX_TIMERS = 2
    }
}
