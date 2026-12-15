package ai.nova.app.ui.screens

import ai.nova.core.model.Recurrence
import ai.nova.core.model.Reminder
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class RoutineScheduleTest {
    private val zone = ZoneId.of("Europe/Moscow")
    private val six = LocalTime.of(6, 0)

    @Test
    fun weekdaysBecomeWeeklyRule() {
        val schedule = RoutineSchedule(six, RoutineSchedule.WEEKDAYS)
        val rule = schedule.rule
        assertEquals(Recurrence.Frequency.WEEKLY, rule.frequency)
        assertEquals(RoutineSchedule.WEEKDAYS, rule.daysOfWeek)
        assertEquals(six, rule.time)
        assertEquals("по будням в 06:00", schedule.label())
    }

    @Test
    fun allDaysStayDaily() {
        val schedule = RoutineSchedule(LocalTime.of(8, 30), RoutineSchedule.ALL)
        assertEquals(Recurrence.Frequency.DAILY, schedule.rule.frequency)
        assertEquals("каждый день в 08:30", schedule.label())
    }

    @Test
    fun weekendAndCustomDaysHaveReadableLabels() {
        assertEquals("по выходным в 10:15", RoutineSchedule(LocalTime.of(10, 15), RoutineSchedule.WEEKEND).label())
        assertEquals(
            "Пн, Ср, Пт в 07:00",
            RoutineSchedule(
                LocalTime.of(7, 0),
                setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY),
            ).label(),
        )
        assertEquals("дни не выбраны", RoutineSchedule(six, emptySet()).label())
    }

    @Test
    fun weekdaysSkipWeekend() {
        // Пятница после срока — следующее срабатывание в понедельник в 06:00, а не в субботу.
        val fridayNoon = ZonedDateTime.of(2026, 12, 11, 12, 0, 0, 0, zone).toInstant()
        val next = RoutineSchedule(six, RoutineSchedule.WEEKDAYS).rule.nextAfter(fridayNoon, zone, fridayNoon)
        assertEquals(ZonedDateTime.of(2026, 12, 14, 6, 0, 0, 0, zone).toInstant(), next)
    }

    @Test
    fun readsSavedWeeklyReminder() {
        val trigger = Instant.parse("2026-12-14T03:00:00Z")
        val days = setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY)
        val reminder = Reminder(
            id = "schedule",
            text = "Сценарий: зарядка",
            triggerAt = trigger,
            recurrence = Recurrence(Recurrence.Frequency.WEEKLY, daysOfWeek = days, time = six),
            timeZone = zone.id,
            active = true,
            lastFiredAt = null,
            createdAt = trigger,
            updatedAt = trigger,
        )
        val loaded = RoutineSchedule.from(reminder)
        assertEquals(six, loaded.time)
        assertEquals(days, loaded.days)
    }
}
