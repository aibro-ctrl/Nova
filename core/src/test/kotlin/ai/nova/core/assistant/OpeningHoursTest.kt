package ai.nova.core.assistant

import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals

class OpeningHoursTest {
    // 23 декабря 2026 — среда.
    private fun at(day: Int, hour: Int, minute: Int = 0): LocalDateTime =
        LocalDateTime.of(2026, 12, day, hour, minute)

    @Test
    fun roundTheClockIsAlwaysOpen() {
        assertEquals(true, OpeningHours.isOpen("24/7", at(23, 3)))
        assertEquals(null, OpeningHours.isOpen(null, at(23, 12)))
        assertEquals(null, OpeningHours.isOpen("", at(23, 12)))
    }

    @Test
    fun weekdayAndWeekendSchedules() {
        val spec = "Mo-Fr 08:00-20:00; Sa-Su 09:00-18:00"
        assertEquals(true, OpeningHours.isOpen(spec, at(23, 10)))
        assertEquals(false, OpeningHours.isOpen(spec, at(23, 21)))
        assertEquals(true, OpeningHours.isOpen(spec, at(26, 12))) // суббота
        assertEquals(false, OpeningHours.isOpen(spec, at(27, 19))) // воскресенье вечером
    }

    @Test
    fun singleTimeRangeWorksEveryDay() {
        val spec = "09:00-22:00"
        assertEquals(true, OpeningHours.isOpen(spec, at(23, 9)))
        assertEquals(false, OpeningHours.isOpen(spec, at(23, 22)))
    }

    @Test
    fun publicHolidayTokenDoesNotBreakSchedule() {
        val spec = "Mo-Su,PH 08:00-22:00"
        assertEquals(true, OpeningHours.isOpen(spec, at(23, 15)))
        assertEquals(false, OpeningHours.isOpen(spec, at(23, 23)))
    }

    @Test
    fun lunchBreakAndEveningRanges() {
        val spec = "Mo-Fr 08:00-13:00,14:00-18:00"
        assertEquals(false, OpeningHours.isOpen(spec, at(23, 13, 30)))
        assertEquals(true, OpeningHours.isOpen(spec, at(23, 17, 30)))
    }

    @Test
    fun overnightRangeCoversAfterMidnight() {
        val spec = "Fr 20:00-02:00"
        assertEquals(true, OpeningHours.isOpen(spec, at(25, 22))) // пятница вечером
        assertEquals(true, OpeningHours.isOpen(spec, at(26, 1))) // суббота после полуночи
        assertEquals(false, OpeningHours.isOpen(spec, at(26, 3)))
        assertEquals(false, OpeningHours.isOpen(spec, at(24, 22))) // четверг
    }

    @Test
    fun closedDayAndComplexRulesAreHonest() {
        assertEquals(false, OpeningHours.isOpen("Mo-Fr off", at(23, 12)))
        assertEquals(null, OpeningHours.isOpen("sunrise-sunset", at(23, 12)))
        assertEquals(null, OpeningHours.isOpen("Mo-Fr 09:00-18:00; week 12 off", at(23, 12)))
    }
}
