package com.dallovers.phoneagent.proactive

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Reminders
import java.util.TimeZone

/** Result of asking Vela to put a [CalendarDraft] into the system calendar. */
sealed interface CalendarWriteOutcome {
    data class Inserted(val eventId: Long) : CalendarWriteOutcome

    /** Runtime calendar permission is missing; launch [fallbackIntent] to let the user save it. */
    data class NeedPermission(val fallbackIntent: Intent) : CalendarWriteOutcome

    data class NoCalendar(val fallbackIntent: Intent) : CalendarWriteOutcome

    data class Failed(val message: String, val fallbackIntent: Intent) : CalendarWriteOutcome
}

/** One upcoming calendar instance read from the system calendar provider. */
data class UpcomingEvent(
    val title: String,
    val beginAt: Long,
    val endAt: Long,
    val location: String = "",
    val description: String = "",
)

/**
 * Clean system-calendar writer used by the "写入日历" action on proactive cards.
 *
 * With READ/WRITE_CALENDAR granted it inserts directly into the primary writable calendar
 * (with an alert reminder). Without permission — or when no calendar account exists — it
 * returns a `CalendarContract.ACTION_INSERT` intent the caller can launch, which needs no
 * permission at all. Nothing here throws; every failure is reported in the outcome.
 */
object CalendarTool {
    fun hasPermission(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED &&
            context.checkSelfPermission(Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED

    /**
     * Reads calendar instances starting in `[now, now + withinMs]` (optional trigger).
     * Returns an empty list without READ_CALENDAR — the calendar rule stays silent
     * until the owner grants it.
     */
    fun upcoming(context: Context, now: Long, withinMs: Long): List<UpcomingEvent> {
        if (context.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            return emptyList()
        }
        val end = now + withinMs
        return runCatching {
            val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
                .appendPath(now.toString())
                .appendPath(end.toString())
                .build()
            val projection = arrayOf(
                CalendarContract.Instances.TITLE,
                CalendarContract.Instances.BEGIN,
                CalendarContract.Instances.END,
                CalendarContract.Instances.EVENT_LOCATION,
                CalendarContract.Instances.DESCRIPTION,
            )
            val events = ArrayList<UpcomingEvent>()
            context.contentResolver.query(
                uri,
                projection,
                null,
                null,
                "${CalendarContract.Instances.BEGIN} ASC",
            )?.use { cursor ->
                while (cursor.moveToNext() && events.size < 20) {
                    val title = cursor.getString(0)?.trim().orEmpty()
                    if (title.isEmpty()) continue
                    events += UpcomingEvent(
                        title = title.take(80),
                        beginAt = cursor.getLong(1),
                        endAt = cursor.getLong(2),
                        location = cursor.getString(3)?.trim().orEmpty(),
                        description = cursor.getString(4)?.trim().orEmpty(),
                    )
                }
            }
            events
        }.getOrDefault(emptyList())
    }

    /** Inserts when permitted, otherwise hands back the permission-free editor intent. */
    fun write(context: Context, draft: CalendarDraft): CalendarWriteOutcome =
        if (hasPermission(context)) insert(context, draft) else CalendarWriteOutcome.NeedPermission(insertIntent(draft))

    fun insert(context: Context, draft: CalendarDraft): CalendarWriteOutcome {
        val fallback = insertIntent(draft)
        if (!hasPermission(context)) return CalendarWriteOutcome.NeedPermission(fallback)
        val end = draft.endAtMillis.coerceAtLeast(draft.startAtMillis + 60_000L)
        return runCatching {
            val calendarId = primaryWritableCalendarId(context)
                ?: return CalendarWriteOutcome.NoCalendar(fallback)
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(Events.CALENDAR_ID, calendarId)
                put(Events.TITLE, draft.title)
                put(Events.DESCRIPTION, draft.description)
                put(Events.EVENT_LOCATION, draft.location)
                put(Events.DTSTART, draft.startAtMillis)
                put(Events.DTEND, end)
                put(Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
                put(Events.HAS_ALARM, if (draft.reminderMinutes >= 0) 1 else 0)
            }
            val uri = resolver.insert(Events.CONTENT_URI, values)
                ?: return CalendarWriteOutcome.Failed("系统日历拒绝写入（没有可写入的日历账户）", fallback)
            val eventId = uri.lastPathSegment?.toLongOrNull() ?: -1L
            if (eventId > 0 && draft.reminderMinutes >= 0) {
                runCatching {
                    resolver.insert(
                        Reminders.CONTENT_URI,
                        ContentValues().apply {
                            put(Reminders.EVENT_ID, eventId)
                            put(Reminders.MINUTES, draft.reminderMinutes)
                            put(Reminders.METHOD, Reminders.METHOD_ALERT)
                        },
                    )
                }
            }
            CalendarWriteOutcome.Inserted(eventId)
        }.getOrElse { error ->
            CalendarWriteOutcome.Failed(error.message ?: "写入日历失败", fallback)
        }
    }

    /** Permission-free `ACTION_INSERT` editor intent, also used as the fallback everywhere. */
    fun insertIntent(draft: CalendarDraft): Intent {
        val end = draft.endAtMillis.coerceAtLeast(draft.startAtMillis + 60_000L)
        return Intent(Intent.ACTION_INSERT)
            .setData(Events.CONTENT_URI)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, draft.startAtMillis)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end)
            .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, false)
            .putExtra(Events.TITLE, draft.title)
            .putExtra(Events.DESCRIPTION, draft.description)
            .putExtra(Events.EVENT_LOCATION, draft.location)
            .putExtra(Reminders.MINUTES, draft.reminderMinutes)
            .putExtra(Events.AVAILABILITY, Events.AVAILABILITY_BUSY)
    }

    private fun primaryWritableCalendarId(context: Context): Long? {
        val projection = arrayOf(Calendars._ID, Calendars.IS_PRIMARY)
        val selection = "${Calendars.CALENDAR_ACCESS_LEVEL} >= ?"
        val args = arrayOf(Calendars.CAL_ACCESS_CONTRIBUTOR.toString())
        context.contentResolver.query(
            Calendars.CONTENT_URI,
            projection,
            selection,
            args,
            "${Calendars.IS_PRIMARY} DESC",
        )?.use { cursor ->
            var fallback: Long? = null
            while (cursor.moveToNext()) {
                val id = cursor.getLong(0)
                if (cursor.getInt(1) == 1) return id
                if (fallback == null) fallback = id
            }
            return fallback
        }
        return null
    }
}
