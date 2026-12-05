package app.olauncher.ui

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Instances
import android.widget.Toast
import androidx.core.content.ContextCompat
import app.olauncher.R
import java.util.Calendar
import java.util.TimeZone

internal const val CALENDAR_POLL_INTERVAL = 30_000L
internal const val DEFAULT_CALENDAR_ROTATION_SECONDS = 30
internal val CALENDAR_ROTATION_SECONDS = 1..3600

internal fun nextCalendarIndex(index: Int, step: Int, size: Int) = (index + step).mod(size)

internal data class DayEvent(
    val id: Long,
    val begin: Long,
    val end: Long,
    val title: String,
    val allDay: Boolean,
    val canOpen: Boolean = true,
) {
    fun ongoing(now: Long) = !allDay && begin <= now && end > now

    fun sameOccurrenceAs(other: DayEvent?) = other != null && id == other.id && begin == other.begin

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

internal data class CalendarDay(val local: LongRange, val utc: LongRange) {
    companion object {
        fun containing(now: Long, zone: TimeZone = TimeZone.getDefault()): CalendarDay {
            val local = Calendar.getInstance(zone).apply {
                timeInMillis = now
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            val utc = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
                clear()
                set(local.get(Calendar.YEAR), local.get(Calendar.MONTH), local.get(Calendar.DAY_OF_MONTH))
            }
            return CalendarDay(dayRange(local), dayRange(utc))
        }

        private fun dayRange(calendar: Calendar): LongRange {
            val start = calendar.timeInMillis
            calendar.add(Calendar.DAY_OF_MONTH, 1)
            return start until calendar.timeInMillis
        }
    }
}

internal data class AndroidCalendar(val id: Long, val name: String, val visible: Boolean)

internal object CalendarRepository {
    private val projection = arrayOf(
        Instances.EVENT_ID, Instances.BEGIN, Instances.END, Instances.TITLE, Instances.ALL_DAY, Instances.STATUS
    )

    fun permitted(context: Context) = ContextCompat.checkSelfPermission(
        context, Manifest.permission.READ_CALENDAR
    ) == PackageManager.PERMISSION_GRANTED

    fun calendars(context: Context): List<AndroidCalendar> {
        if (!permitted(context)) return emptyList()
        return context.contentResolver.query(
            Calendars.CONTENT_URI,
            arrayOf(Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.ACCOUNT_NAME, Calendars.VISIBLE),
            null, null, null
        )?.use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val name = cursor.getString(1)?.takeIf(String::isNotBlank)
                        ?: context.getString(R.string.tl_calendar)
                    val account = cursor.getString(2).orEmpty()
                    val label = if (account.isBlank() || account == name) name else "$name · $account"
                    add(AndroidCalendar(cursor.getLong(0), label, cursor.getInt(3) != 0))
                }
            }.sortedBy { it.name }
        }.orEmpty()
    }

    fun today(context: Context, now: Long, calendarId: Long? = null): List<DayEvent> {
        val day = CalendarDay.containing(now)
        val start = minOf(day.local.first, day.utc.first)
        val end = maxOf(day.local.last, day.utc.last)
        val resolver = context.contentResolver
        val result = if (calendarId == null) {
            Instances.query(resolver, projection, start, end)
        } else {
            val uri = Instances.CONTENT_URI.buildUpon().apply {
                ContentUris.appendId(this, start)
                ContentUris.appendId(this, end)
            }.build()
            resolver.query(uri, projection, "${Instances.CALENDAR_ID} = ?", arrayOf(calendarId.toString()), null)
        }
        val cursor = result ?: error("Calendar provider unavailable")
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
                    if (event.fallsOn(day.local, day.utc)) add(event)
                }
            }
        }
        return events.orderedFor(now)
    }

    fun open(context: Context, event: DayEvent) {
        if (!event.canOpen) return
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

internal fun List<DayEvent>.orderedFor(now: Long): List<DayEvent> =
    distinctBy { it.id to it.begin }
        .sortedWith(compareBy<DayEvent> { it.displayPriority(now) }.thenBy { it.begin })

internal fun List<DayEvent>.calendarEventIndex(
    previous: List<DayEvent>,
    previousIndex: Int,
    now: Long,
    lastRefresh: Long,
): Int {
    if (isEmpty()) return 0
    val added = indexOfFirst { event -> previous.none { event.sameOccurrenceAs(it) } }
    val started = if (lastRefresh > 0) indexOfFirst { it.ongoing(now) && !it.ongoing(lastRefresh) } else -1
    val retained = indexOfFirst { it.sameOccurrenceAs(previous.getOrNull(previousIndex)) }
    return when {
        added >= 0 -> added
        started >= 0 -> started
        retained < 0 -> 0
        else -> retained
    }
}
