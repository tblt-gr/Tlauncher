package app.olauncher.ui

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.CalendarContract
import android.provider.CalendarContract.Instances
import android.widget.Toast
import androidx.core.content.ContextCompat
import app.olauncher.R
import java.util.Calendar
import java.util.TimeZone

internal data class DayEvent(val id: Long, val begin: Long, val end: Long, val title: String, val allDay: Boolean) {
    fun ongoing(now: Long) = !allDay && begin <= now && end > now

    fun fallsOn(localDay: LongRange, utcDay: LongRange): Boolean {
        val day = if (allDay) utcDay else localDay
        return begin <= day.last && (end > day.first || begin in day)
    }

    fun displayPriority(now: Long): Int = when {
        ongoing(now) -> 0
        allDay -> 1
        begin >= now -> 2
        else -> 3
    }
}

internal object CalendarRepository {
    private val projection = arrayOf(
        Instances.EVENT_ID, Instances.BEGIN, Instances.END, Instances.TITLE, Instances.ALL_DAY, Instances.STATUS
    )

    fun permitted(context: Context) = ContextCompat.checkSelfPermission(
        context, Manifest.permission.READ_CALENDAR
    ) == PackageManager.PERMISSION_GRANTED

    fun hasVisibleCalendars(context: Context): Boolean? {
        val calendars = CalendarContract.Calendars.CONTENT_URI
        return context.contentResolver.query(
            calendars, arrayOf(CalendarContract.Calendars._ID), "${CalendarContract.Calendars.VISIBLE} = ?", arrayOf("1"), null
        )?.use { it.moveToFirst() }
    }

    fun today(context: Context, now: Long): List<DayEvent> {
        val local = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        // All-day calendar instances are stored at UTC midnight for their local date.
        val utc = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(local.get(Calendar.YEAR), local.get(Calendar.MONTH), local.get(Calendar.DAY_OF_MONTH))
        }
        val localDay = dayRange(local)
        val utcDay = dayRange(utc)

        val cursor = Instances.query(
            context.contentResolver, projection, minOf(localDay.first, utcDay.first), maxOf(localDay.last, utcDay.last)
        ) ?: error("Calendar provider unavailable")
        val events = buildList {
            cursor.use {
                while (it.moveToNext()) {
                    if (it.getInt(5) == Instances.STATUS_CANCELED) continue
                    val event = DayEvent(
                        id = it.getLong(0),
                        begin = it.getLong(1),
                        end = it.getLong(2),
                        title = it.getString(3)?.takeIf(String::isNotBlank) ?: context.getString(R.string.tl_untitled),
                        allDay = it.getInt(4) != 0,
                    )
                    if (event.fallsOn(localDay, utcDay)) add(event)
                }
            }
        }
        return events.distinctBy { it.id to it.begin }
            .sortedWith(compareBy<DayEvent> { it.displayPriority(now) }.thenBy { it.begin })
    }

    private fun dayRange(calendar: Calendar): LongRange {
        val start = calendar.timeInMillis
        calendar.add(Calendar.DAY_OF_MONTH, 1)
        return start until calendar.timeInMillis
    }

    fun open(context: Context, event: DayEvent) {
        val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, event.id)
        try {
            val intent = Intent(Intent.ACTION_VIEW, uri)
                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, event.begin)
                .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, event.end)
            context.startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(context, R.string.tl_open_error, Toast.LENGTH_SHORT).show()
        }
    }
}
