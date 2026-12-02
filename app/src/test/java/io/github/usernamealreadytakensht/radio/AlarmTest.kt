package io.github.usernamealreadytakensht.radio

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class AlarmTest {
    private val paris = TimeZone.getTimeZone("Europe/Paris")

    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int = 0): Long =
        Calendar.getInstance(paris).apply {
            clear()
            set(year, month - 1, day, hour, minute, second)
        }.timeInMillis

    @Test
    fun nextTimeIsTodayOrTomorrow() {
        val alarm = AlarmConfig(hour = 7, minute = 30)
        // Before the time: today. At the time or after: tomorrow, never "now" again.
        assertEquals(at(2026, 12, 3, 7, 30), alarm.nextTime(at(2026, 12, 3, 6, 0), paris))
        assertEquals(at(2026, 12, 3, 7, 30), alarm.nextTime(at(2026, 12, 3, 7, 29, 59), paris))
        assertEquals(at(2026, 12, 4, 7, 30), alarm.nextTime(at(2026, 12, 3, 7, 30), paris))
        assertEquals(at(2026, 12, 4, 7, 30), alarm.nextTime(at(2026, 12, 3, 23, 0), paris))
        // Over the end of the year.
        assertEquals(at(2027, 1, 1, 7, 30), alarm.nextTime(at(2026, 12, 31, 12, 0), paris))
    }

    @Test
    fun nextTimeFollowsTheClockOverSummerTime() {
        // The night the clocks go forward (29 March 2026): 07:30 on the clock, 23 hours later.
        val alarm = AlarmConfig(hour = 7, minute = 30)
        val before = at(2026, 3, 28, 7, 30)
        val next = alarm.nextTime(before, paris)
        assertEquals(at(2026, 3, 29, 7, 30), next)
        assertEquals(23 * 3600_000L, next - before)
    }
}
