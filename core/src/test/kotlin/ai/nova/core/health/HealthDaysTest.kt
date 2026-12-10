package ai.nova.core.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** Статистика по дням: шаги складываются, сон и пульс берутся последними, пустые дни не съезжают. */
class HealthDaysTest {
    private val zone: ZoneId = ZoneId.of("Asia/Novosibirsk")
    private val today: LocalDate = LocalDate.of(2026, 12, 7)

    private fun entry(kind: String, amount: Double, date: LocalDate, hour: Int = 12, id: String = "$kind-$date-$hour") =
        HabitEntry(id, kind, "", amount, date.atTime(hour, 0).atZone(zone).toInstant())

    @Test fun latestStepsOfOneDayWinInsteadOfAdding() {
        val days = HealthDays.byDate(
            listOf(
                entry(Vitals.STEPS, 3_000.0, today),
                entry(Vitals.STEPS, 1_250.0, today, hour = 18),
            ),
            zone,
        )
        assertEquals(1_250, days.getValue(today).steps)
    }

    @Test fun sleepAndPulseTakeTheLatestRecordOfTheDay() {
        val days = HealthDays.byDate(
            listOf(
                entry(Vitals.SLEEP, 4.5, today, hour = 6),
                entry(Vitals.SLEEP, 7.25, today, hour = 9),
                entry(Vitals.PULSE, 61.0, today, hour = 8),
                entry(Vitals.PULSE, 72.0, today, hour = 20),
            ),
            zone,
        )
        val day = days.getValue(today)
        assertEquals(7.25, day.sleepHours!!, 0.001)
        assertEquals(72, day.pulse)
    }

    @Test fun otherKindsDoNotBecomeADay() {
        val days = HealthDays.byDate(listOf(entry(Vitals.WEIGHT, 68.0, today)), zone)
        assertEquals(0, days.size)
    }

    @Test fun periodsEndTodayAndKeepEmptyDays() {
        val window = HealthDays.window(listOf(entry(Vitals.STEPS, 5_000.0, today.minusDays(2))), zone, HealthPeriod.WEEK, today)
        assertEquals(7, window.size)
        assertEquals(today.minusDays(6), window.first().date)
        assertEquals(today, window.last().date)
        assertEquals(5_000, window[4].steps)
        assertEquals(0, window[0].steps)
        assertEquals(0, window.last().steps)
    }

    @Test fun yesterdayIsASingleDay() {
        val window = HealthDays.window(emptyList(), zone, HealthPeriod.YESTERDAY, today)
        assertEquals(listOf(today.minusDays(1)), window.map { it.date })
    }

    @Test fun monthHasThirtyDays() {
        val window = HealthDays.window(emptyList(), zone, HealthPeriod.MONTH, today)
        assertEquals(30, window.size)
        assertEquals(today.minusDays(29), window.first().date)
    }

    @Test fun averageIgnoresDaysWithoutSteps() {
        val days = HealthDays.window(
            listOf(
                entry(Vitals.STEPS, 6_000.0, today.minusDays(1)),
                entry(Vitals.STEPS, 9_000.0, today.minusDays(3)),
            ),
            zone, HealthPeriod.WEEK, today,
        )
        assertEquals(7_500, HealthDays.averageSteps(days))
        assertEquals(2, HealthDays.goalDays(days))
        assertEquals(15_000, HealthDays.totalSteps(days))
    }

    @Test fun emptyPeriodHasNoAverage() {
        val days = HealthDays.window(emptyList(), zone, HealthPeriod.WEEK, today)
        assertEquals(0, HealthDays.averageSteps(days))
        assertNull(HealthDays.averageSleep(days))
        assertEquals(0, HealthDays.goalDays(days))
    }

    @Test fun averageSleepRoundsToOneDecimal() {
        val days = HealthDays.window(
            listOf(
                entry(Vitals.SLEEP, 7.0, today.minusDays(1)),
                entry(Vitals.SLEEP, 6.5, today.minusDays(2)),
                entry(Vitals.SLEEP, 8.0, today.minusDays(3)),
            ),
            zone, HealthPeriod.WEEK, today,
        )
        assertEquals(7.2, HealthDays.averageSleep(days)!!, 0.001)
    }

    @Test fun ringsOfADayComeFromItsSteps() {
        val day = HealthDays.window(listOf(entry(Vitals.STEPS, 2_200.0, today)), zone, HealthPeriod.WEEK, today).last()
        assertEquals(2_200, day.rings.steps)
        assertEquals(20, day.rings.activeMinutes)
    }

    @Test fun entryOnTheZoneEdgeBelongsToItsOwnDay() {
        // 00:30 по Новосибирску — это ещё не «вчера» по UTC, но уже сегодняшний день здесь.
        val at = today.atTime(0, 30).atZone(zone).toInstant()
        val days = HealthDays.byDate(listOf(HabitEntry("edge", Vitals.STEPS, "", 100.0, at)), zone)
        assertEquals(100, days.getValue(today).steps)
        assertEquals(setOf(today), days.keys)
    }
}
