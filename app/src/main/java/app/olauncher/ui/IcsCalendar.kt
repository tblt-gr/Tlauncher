package app.olauncher.ui

import biweekly.Biweekly
import biweekly.ICalendar
import biweekly.component.VEvent
import biweekly.util.Frequency
import biweekly.util.ICalDate
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

internal object IcsCalendar {
    private const val MAX_FILE_SIZE = 8 * 1024 * 1024
    private const val DAY_MILLIS = 86_400_000L
    private val utc = TimeZone.getTimeZone("UTC")

    fun today(input: InputStream, now: Long, untitled: String, zone: TimeZone = TimeZone.getDefault()): List<DayEvent> {
        val day = CalendarDay.containing(now, zone)
        val calendars = Biweekly.parse(readText(input)).defaultTimezone(zone).all()
        require(calendars.isNotEmpty()) { "No iCalendar document" }

        val events = buildList {
            var id = 0L
            for (calendar in calendars) {
                val exceptions = calendar.events.mapNotNull { event ->
                    val uid = event.uid?.value ?: return@mapNotNull null
                    val original = event.recurrenceId?.value ?: return@mapNotNull null
                    uid to original.eventTime()
                }.toSet()

                for (event in calendar.events) {
                    id++
                    if (event.status?.isCancelled == true) continue
                    val start = event.dateStart?.value ?: continue
                    val allDay = !start.hasTime()
                    val title = event.summary?.value?.takeIf(String::isNotBlank) ?: untitled
                    val duration = (event.dateEnd?.value?.eventTime()?.minus(start.eventTime())
                        ?: event.duration?.value?.toMillis()
                        ?: if (allDay) DAY_MILLIS else 0L).coerceAtLeast(0L)

                    for (begin in occurrences(calendar, event, start, duration, day, zone)) {
                        if (event.recurrenceId == null && (event.uid?.value to begin) in exceptions) continue
                        val instance = DayEvent(id, begin, begin + duration, title, allDay, canOpen = false)
                        if (instance.fallsOn(day.local, day.utc)) add(instance)
                    }
                }
            }
        }
        return events.orderedFor(now)
    }

    private fun occurrences(
        calendar: ICalendar,
        event: VEvent,
        start: ICalDate,
        duration: Long,
        day: CalendarDay,
        zone: TimeZone,
    ): Sequence<Long> {
        if (event.recurrenceId != null || (event.recurrenceRule == null && event.recurrenceDates.isEmpty())) {
            return sequenceOf(start.eventTime())
        }
        // Fossify exports daily or less frequent recurrences. Avoid unbounded expansion of
        // high-frequency rules from other sources and keep the original occurrence.
        val frequency = event.recurrenceRule?.value?.frequency
        if (frequency != null && frequency < Frequency.DAILY) return sequenceOf(start.eventTime())

        val allDay = !start.hasTime()
        val window = if (allDay) day.utc else day.local
        val recurrenceZone = calendar.timezoneInfo.getTimezone(event.dateStart)?.timeZone
            ?: if (calendar.timezoneInfo.isFloating(event.dateStart)) zone else utc
        val dates = event.getDateIterator(recurrenceZone)
        dates.advanceTo(Date(window.first - duration - if (allDay) DAY_MILLIS else 0L))
        return dates.asSequence()
            .map { if (allDay) utcDate(it.time) else it.time }
            .takeWhile { it <= window.last }
    }

    private fun ICalDate.eventTime(): Long = if (hasTime()) time else rawComponents?.toDate(utc)?.time ?: utcDate(time)

    private fun utcDate(time: Long): Long {
        val local = Calendar.getInstance().apply { timeInMillis = time }
        return Calendar.getInstance(utc).apply {
            clear()
            set(local.get(Calendar.YEAR), local.get(Calendar.MONTH), local.get(Calendar.DAY_OF_MONTH))
        }.timeInMillis
    }

    private fun readText(input: InputStream): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            require(output.size() + count <= MAX_FILE_SIZE) { "iCalendar file is too large" }
            output.write(buffer, 0, count)
        }
        return output.toString(Charsets.UTF_8.name())
    }
}
