package com.ilieinc.harborlauncher.smartspace.provider

import android.Manifest
import android.app.Activity
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.graphics.drawable.Icon
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.util.Log
import android.widget.Toast
import com.android.launcher3.R
import com.ilieinc.harborlauncher.PermissionRequestActivity
import com.ilieinc.harborlauncher.smartspace.model.SmartspaceAction
import com.ilieinc.harborlauncher.smartspace.model.SmartspaceScores
import com.ilieinc.harborlauncher.smartspace.model.SmartspaceTarget
import com.ilieinc.harborlauncher.util.broadcastReceiverFlow
import java.util.Date
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart

/**
 * [Harbor] Pixel-style "upcoming event" card: the next calendar event that starts within the next
 * [LOOKAHEAD_MS], or one that started less than [IN_PROGRESS_MS] ago and has not ended.
 *
 * All-day events, declined events and hidden calendars are skipped, as on Pixel. Needs READ_CALENDAR.
 */
class CalendarEventsProvider(context: Context) :
    SmartspaceDataSource(
        context,
        R.string.smartspace_calendar_events,
        { smartspaceCalendarEvents },
    ) {

    private val eventIcon = Icon.createWithResource(context, R.drawable.ic_harbor_event)

    override val internalTargets: Flow<List<SmartspaceTarget>> = merge(calendarChanges(), clockChanges())
        .onStart { emit(Unit) }
        .conflate()
        .map { listOfNotNull(queryNextEvent()?.toTarget()) }
        .flowOn(Dispatchers.IO)

    override suspend fun requiresSetup(): Boolean = !PermissionRequestActivity.hasPermissions(context, Manifest.permission.READ_CALENDAR)

    override suspend fun startSetup(activity: Activity) {
        val granted = PermissionRequestActivity.requestRuntimePermissions(
            activity,
            Manifest.permission.READ_CALENDAR,
        )
        if (!granted) {
            Toast.makeText(activity, R.string.smartspace_calendar_permission_denied, Toast.LENGTH_LONG).show()
        }
    }

    private fun calendarChanges(): Flow<Unit> = callbackFlow {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                trySend(Unit)
            }
        }
        context.contentResolver.registerContentObserver(CalendarContract.CONTENT_URI, true, observer)
        awaitClose { context.contentResolver.unregisterContentObserver(observer) }
    }

    private fun clockChanges(): Flow<Unit> {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        return broadcastReceiverFlow(context, filter).map { }
    }

    private data class Event(
        val eventId: Long,
        val title: String,
        val location: String?,
        val begin: Long,
        val end: Long,
        val now: Long,
    )

    private fun queryNextEvent(): Event? {
        if (!PermissionRequestActivity.hasPermissions(context, Manifest.permission.READ_CALENDAR)) return null
        val now = System.currentTimeMillis()
        // Round to the minute so the "in N min" text only changes once per tick.
        val nowMinute = now - now % DateUtils.MINUTE_IN_MILLIS
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, nowMinute - IN_PROGRESS_MS)
            ContentUris.appendId(it, nowMinute + LOOKAHEAD_MS)
        }.build()
        val projection = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.EVENT_LOCATION,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
        )
        val selection = "${CalendarContract.Instances.ALL_DAY} = 0" +
            " AND ${CalendarContract.Instances.VISIBLE} = 1" +
            " AND ${CalendarContract.Instances.SELF_ATTENDEE_STATUS} != ?" +
            " AND ${CalendarContract.Instances.END} > ?" +
            " AND ${CalendarContract.Instances.BEGIN} >= ?"
        val args = arrayOf(
            CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED.toString(),
            now.toString(),
            (nowMinute - IN_PROGRESS_MS).toString(),
        )
        return try {
            context.contentResolver.query(
                uri,
                projection,
                selection,
                args,
                "${CalendarContract.Instances.BEGIN} ASC",
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val title = cursor.getString(1)?.trim().orEmpty()
                    if (title.isEmpty()) continue
                    return@use Event(
                        eventId = cursor.getLong(0),
                        title = title,
                        location = cursor.getString(2)?.trim()?.takeIf { it.isNotEmpty() },
                        begin = cursor.getLong(3),
                        end = cursor.getLong(4),
                        now = nowMinute,
                    )
                }
                null
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "Calendar permission revoked", e)
            null
        } catch (e: RuntimeException) {
            Log.w(TAG, "Calendar query failed", e)
            null
        }
    }

    private fun Event.toTarget(): SmartspaceTarget {
        val timeFormat = DateFormat.getTimeFormat(context)
        val whenText = if (begin <= now) {
            context.getString(R.string.smartspace_event_now_until, timeFormat.format(Date(end)))
        } else {
            DateUtils.getRelativeTimeSpanString(
                begin,
                now,
                DateUtils.MINUTE_IN_MILLIS,
                DateUtils.FORMAT_ABBREV_RELATIVE,
            ).toString()
        }
        val subtitle = if (location != null) {
            context.getString(R.string.smartspace_event_subtitle_with_location, whenText, location)
        } else {
            whenText
        }
        val intent = Intent(
            Intent.ACTION_VIEW,
            ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId),
        )
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return SmartspaceTarget(
            id = "harborCalendarEvent-$eventId-$begin",
            headerAction = SmartspaceAction(
                id = "harborCalendarEventAction-$eventId-$begin",
                icon = eventIcon,
                title = title,
                subtitle = subtitle,
                intent = intent,
            ),
            score = SmartspaceScores.SCORE_CALENDAR,
            featureType = SmartspaceTarget.FeatureType.FEATURE_CALENDAR,
        )
    }

    companion object {
        private const val TAG = "CalendarEventsProvider"
        private val LOOKAHEAD_MS = TimeUnit.HOURS.toMillis(2)
        private val IN_PROGRESS_MS = TimeUnit.MINUTES.toMillis(30)
    }
}
