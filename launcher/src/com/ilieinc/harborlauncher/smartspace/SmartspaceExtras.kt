package com.ilieinc.harborlauncher.smartspace

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.provider.AlarmClock
import android.text.format.DateFormat
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.getSystemService
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import com.android.launcher3.R
import com.ilieinc.harborlauncher.util.broadcastReceiverFlow
import com.ilieinc.harborlauncher.util.repeatOnAttached
import java.util.Date
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach

/**
 * [Harbor] Fills the date card's extras row the way Pixel's At a Glance does: the next alarm when it is due
 * within 12 hours, and a Do Not Disturb icon while DND is on.
 *
 * The row (`smartspace_extras`) was already in the layout but upstream never populated it.
 */
internal class SmartspaceExtras(
    private val group: ViewGroup,
    private val alarmIcon: ImageView?,
    private val alarmText: TextView?,
    private val dndIcon: ImageView?,
) {
    private val context = group.context
    private val alarmManager = context.getSystemService<AlarmManager>()
    private val notificationManager = context.getSystemService<NotificationManager>()

    init {
        alarmIcon?.setImageResource(R.drawable.ic_harbor_alarm)
        dndIcon?.setImageResource(R.drawable.ic_harbor_dnd)
        dndIcon?.contentDescription = context.getString(R.string.smartspace_dnd_description)
        val openAlarms = View.OnClickListener {
            runCatching {
                context.startActivity(
                    Intent(AlarmClock.ACTION_SHOW_ALARMS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }
        alarmIcon?.setOnClickListener(openAlarms)
        alarmText?.setOnClickListener(openAlarms)

        group.repeatOnAttached {
            update()
            val filter = IntentFilter().apply {
                addAction(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED)
                addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
                addAction(Intent.ACTION_TIME_TICK) // the 12-hour window moves with the clock
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
            }
            broadcastReceiverFlow(context, filter)
                .onEach { update() }
                .launchIn(this)
        }
    }

    fun setTint(color: Int) {
        val tint = ColorStateList.valueOf(color)
        alarmIcon?.imageTintList = tint
        dndIcon?.imageTintList = tint
        alarmText?.setTextColor(color)
    }

    private fun update() {
        val alarmTime = nextAlarmWithinWindow()
        val showAlarm = alarmTime != null
        alarmIcon?.isVisible = showAlarm
        alarmText?.isVisible = showAlarm
        if (alarmTime != null) {
            val text = DateFormat.getTimeFormat(context).format(Date(alarmTime))
            alarmText?.text = text
            alarmText?.contentDescription = context.getString(R.string.smartspace_next_alarm_description, text)
        }

        val showDnd = isDndOn()
        dndIcon?.isVisible = showDnd

        // Invisible, not gone, so the card keeps its height and does not jump when an alarm appears.
        group.isInvisible = !showAlarm && !showDnd
    }

    private fun nextAlarmWithinWindow(): Long? {
        val trigger = runCatching { alarmManager?.nextAlarmClock?.triggerTime }.getOrNull() ?: return null
        val now = System.currentTimeMillis()
        return trigger.takeIf { it >= now && it - now <= ALARM_WINDOW_MS }
    }

    private fun isDndOn(): Boolean {
        val filter = runCatching { notificationManager?.currentInterruptionFilter }.getOrNull() ?: return false
        return filter != NotificationManager.INTERRUPTION_FILTER_ALL &&
            filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
    }

    companion object {
        private val ALARM_WINDOW_MS = TimeUnit.HOURS.toMillis(12)
    }
}
