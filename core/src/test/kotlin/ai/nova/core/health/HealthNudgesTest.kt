package ai.nova.core.health

import java.time.Instant
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Подсказки по здоровью: Нова говорит сама, но только когда это уместно и по делу. */
class HealthNudgesTest {
    private val zone = ZoneId.of("Europe/Moscow")
    private val today = Instant.parse("2026-09-25T09:00:00Z") // пятница, 12:00 МСК

    private fun at(hourMsk: Int, minute: Int = 0): Instant =
        today.plusSeconds((hourMsk - 12) * 3600L + minute * 60L)

    private fun steps(value: Double): List<HabitEntry> =
        listOf(HabitEntry("s", Vitals.STEPS, "", value, today))

    private fun sleep(value: Double): List<HabitEntry> =
        listOf(HabitEntry("z", Vitals.SLEEP, "", value, today))

    private fun pulse(value: Double): List<HabitEntry> =
        listOf(HabitEntry("p", Vitals.PULSE, "", value, today))

    @Test fun morningWithoutStepsIsNotYetANudge() {
        assertTrue(HealthNudges.of(emptyList(), at(9), zone).isEmpty(), "в 9 утра про шаги молчим")
    }

    @Test fun middayWithoutAnyDataSuggestsWearingTheTracker() {
        val n = HealthNudges.of(emptyList(), at(13), zone).single()
        assertEquals(HealthNudge.Kind.NO_DATA, n.kind)
        assertTrue(n.text.contains("нет шагов"), n.text)
    }

    @Test fun eveningStepsShowHowMuchIsLeft() {
        val n = HealthNudges.of(steps(5000.0), at(19), zone).single()
        assertEquals(HealthNudge.Kind.STEPS, n.kind)
        assertTrue(n.text.contains("1000"), n.text)
        assertTrue(n.text.contains("10 минут"), n.text)
    }

    @Test fun closedGoalIsNotANudge() {
        assertTrue(HealthNudges.of(steps(6000.0), at(19), zone).isEmpty())
    }

    @Test fun shortSleepIsMentionedInTheMorning() {
        val n = HealthNudges.of(sleep(5.33), at(9), zone).single()
        assertEquals(HealthNudge.Kind.SLEEP, n.kind)
        assertTrue(n.text.contains("5 ч 20 мин"), n.text)
        assertTrue(n.text.contains("раньше"), n.text)
    }

    @Test fun goodSleepIsNotANudge() {
        assertTrue(HealthNudges.of(sleep(7.5), at(9), zone).isEmpty())
    }

    @Test fun highRestingPulseSuggestsRemeasuring() {
        val n = HealthNudges.of(pulse(104.0) + steps(6000.0), at(14), zone).single()
        assertEquals(HealthNudge.Kind.PULSE, n.kind)
        assertTrue(n.text.contains("104"), n.text)
    }

    @Test fun noMoreThanTwoNudgesAtOnce() {
        val all = sleep(5.0) + steps(5000.0) + pulse(104.0)
        val nudges = HealthNudges.of(all, at(19), zone)
        assertEquals(2, nudges.size, "больше двух подсказок за раз — это уже спам")
        assertEquals(listOf(HealthNudge.Kind.SLEEP, HealthNudge.Kind.STEPS), nudges.map { it.kind })
    }
}
