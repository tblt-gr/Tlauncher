package app.olauncher.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.time.Instant
import java.util.TimeZone

class IcsCalendarTest {
    @Test
    fun `reads todays events from a Fossify export without Android calendar permission`() {
        val result = today("""
            BEGIN:VEVENT
            UID:morning
            DTSTART:20261204T073000Z
            DTEND:20261204T080000Z
            SUMMARY:Rendez-vous du matin
            END:VEVENT
            BEGIN:VEVENT
            UID:tomorrow
            DTSTART:20261205T073000Z
            SUMMARY:Tomorrow
            END:VEVENT
        """)
        assertEquals(listOf("Rendez-vous du matin"), result.map(DayEvent::title))
        assertFalse(result.single().canOpen)
    }

    @Test
    fun `uses today's local date for all-day recurrences`() {
        val defaultZone = TimeZone.getDefault()
        val zone = TimeZone.getTimeZone("America/Los_Angeles")
        TimeZone.setDefault(zone)
        try {
            val result = today("""
                BEGIN:VEVENT
                UID:weekly
                DTSTART;VALUE=DATE:20261127
                RRULE:FREQ=WEEKLY
                SUMMARY:Friday all day
                END:VEVENT
                BEGIN:VEVENT
                UID:late
                DTSTART:20261205T043000Z
                SUMMARY:Friday evening
                END:VEVENT
            """, now = "2026-12-05T05:30:00Z", zone = zone)
            assertEquals(listOf("Friday all day", "Friday evening"), result.map(DayEvent::title))
            assertEquals(Instant.parse("2026-12-04T00:00:00Z").toEpochMilli(), result.first().begin)
        } finally {
            TimeZone.setDefault(defaultZone)
        }
    }

    @Test
    fun `replaces moved instances and skips exclusions and cancellations`() {
        val result = today("""
            BEGIN:VEVENT
            UID:daily
            DTSTART:20261201T090000Z
            RRULE:FREQ=DAILY
            SUMMARY:Regular occurrence
            END:VEVENT
            BEGIN:VEVENT
            UID:daily
            RECURRENCE-ID:20261204T090000Z
            DTSTART:20261204T140000Z
            SUMMARY:Moved occurrence
            END:VEVENT
            BEGIN:VEVENT
            UID:excluded
            DTSTART:20261201T100000Z
            RRULE:FREQ=DAILY
            EXDATE:20261204T100000Z
            SUMMARY:Excluded occurrence
            END:VEVENT
            BEGIN:VEVENT
            UID:cancelled
            DTSTART:20261204T120000Z
            STATUS:CANCELLED
            SUMMARY:Cancelled occurrence
            END:VEVENT
        """)
        assertEquals(listOf("Moved occurrence"), result.map(DayEvent::title))
        assertEquals(Instant.parse("2026-12-04T14:00:00Z").toEpochMilli(), result.single().begin)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects files that are not calendars`() {
        IcsCalendar.today("This is not a calendar".byteInputStream(), 0, "Event")
    }

    private fun today(
        events: String,
        now: String = "2026-12-04T12:00:00Z",
        zone: TimeZone = TimeZone.getTimeZone("Europe/Paris"),
    ): List<DayEvent> {
        val ics = "BEGIN:VCALENDAR\nVERSION:2.0\nPRODID:-//Fossify//NONSGML Event Calendar//EN\n" +
            events.trimIndent() + "\nEND:VCALENDAR\n"
        return IcsCalendar.today(ics.byteInputStream(), Instant.parse(now).toEpochMilli(), "Event", zone)
    }
}
