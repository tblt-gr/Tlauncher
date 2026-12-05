package app.olauncher.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DayEventTest {
    private val localDay = 90L until 190L
    private val utcDay = 100L until 200L

    @Test
    fun `events that ended earlier today remain visible after upcoming events`() {
        val past = DayEvent(1, 105, 120, "Morning", false)
        val upcoming = DayEvent(2, 160, 180, "Evening", false)

        assertTrue(past.fallsOn(localDay, utcDay))
        assertTrue(upcoming.displayPriority(150) < past.displayPriority(150))
    }

    @Test
    fun `all day events use UTC boundaries and timed events use local boundaries`() {
        val allDay = DayEvent(1, 100, 200, "Today", true)
        val previousAllDay = DayEvent(2, 0, 100, "Yesterday", true)
        val localMorning = DayEvent(3, 92, 96, "Local morning", false)

        assertTrue(allDay.fallsOn(localDay, utcDay))
        assertFalse(previousAllDay.fallsOn(localDay, utcDay))
        assertTrue(localMorning.fallsOn(localDay, utcDay))
    }

    @Test
    fun `instant events appear on their day and an event at midnight belongs to the next day`() {
        assertTrue(DayEvent(1, 90, 90, "At start", false).fallsOn(localDay, utcDay))
        assertFalse(DayEvent(2, 190, 190, "Tomorrow", false).fallsOn(localDay, utcDay))
        assertEquals(0, DayEvent(3, 80, 110, "Ongoing", false).displayPriority(100))
    }

    @Test
    fun `newly added event appears even before the next rotation`() {
        val existing = DayEvent(1, 150, 180, "Existing", false)
        val added = DayEvent(2, 170, 190, "Added", false)
        val refreshed = listOf(existing, added)

        assertEquals(1, refreshed.calendarEventIndex(listOf(existing), 0, 100, 90))
    }

    @Test
    fun `calendar notifications keep the current event even after the polling interval`() {
        val events = listOf(
            DayEvent(1, 500, 530, "First", false),
            DayEvent(2, 550, 580, "Second", false),
        )

        assertEquals(1, events.calendarEventIndex(events, 1, 100, 90))
        assertEquals(1, events.calendarEventIndex(events, 1, 90 + CALENDAR_POLL_INTERVAL, 100))
    }
    @Test
    fun `rotation wraps from either end of the list`() {
        assertEquals(1, nextCalendarIndex(0, 1, 3))
        assertEquals(0, nextCalendarIndex(2, 1, 3))
        assertEquals(2, nextCalendarIndex(0, -1, 3))
        assertEquals(0, nextCalendarIndex(0, 1, 1))
    }
}
