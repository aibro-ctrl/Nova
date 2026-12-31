package ai.nova.core.health

import ai.nova.core.TestEnv
import kotlinx.coroutines.test.runTest
import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Разговор о здоровье: «вчера пульс 88», «сколько я прошёл за неделю», «сколько осталось до цели». */
class VitalsTalkTest {
    /** Сегодня в тестах пятница 25.09.2026, 12:00 МСК. */
    private fun day(e: TestEnv, daysAgo: Long): LocalDate = e.time.today().minusDays(daysAgo)

    private suspend fun entriesOf(e: TestEnv, kind: String) = e.store.habits.since(Instant.EPOCH, kind)

    private fun LocalDate.matches(e: TestEnv, at: Instant) = this == LocalDate.ofInstant(at, e.time.zone())

    @Test fun pulseForYesterdayDoesNotGoToToday() = runTest {
        val e = TestEnv()
        val r = e.engine.handle("вчера пульс 88")
        assertTrue(r.text.contains("88"), r.text)
        assertTrue(r.text.contains("вчера", ignoreCase = true), r.text)
        val pulse = entriesOf(e, Vitals.PULSE).single()
        assertEquals(88.0, pulse.amount)
        assertTrue(day(e, 1).matches(e, pulse.at), "пульс должен попасть во вчера, а не в сегодня")
    }

    @Test fun sleepForYesterdayDoesNotGoToToday() = runTest {
        val e = TestEnv()
        val r = e.engine.handle("вчера спала 5 часов")
        assertTrue(r.text.contains("5 часов"), r.text)
        val sleep = entriesOf(e, Vitals.SLEEP).single()
        assertEquals(5.0, sleep.amount)
        assertTrue(day(e, 1).matches(e, sleep.at))
    }

    @Test fun nightsOfDifferentDaysDoNotWipeEachOther() = runTest {
        val e = TestEnv()
        e.engine.handle("спала 8 часов")
        e.engine.handle("вчера спала 6 часов")
        val days = HealthDays.byDate(e.store.habits.since(Instant.EPOCH), e.time.zone())
        assertEquals(8.0, days[day(e, 0)]?.sleepHours)
        assertEquals(6.0, days[day(e, 1)]?.sleepHours)
    }

    @Test fun stepsForPastDayStayOnThatDay() = runTest {
        val e = TestEnv()
        e.engine.handle("позавчера прошла 5000 шагов")
        val steps = entriesOf(e, Vitals.STEPS).single()
        assertEquals(5000.0, steps.amount)
        assertTrue(day(e, 2).matches(e, steps.at))
    }

    @Test fun stepsAnswerForYesterday() = runTest {
        val e = TestEnv()
        e.engine.handle("вчера прошёл 5000 шагов")
        val r = e.engine.handle("сколько я прошёл вчера")
        assertTrue(r.text.contains("5000"), r.text)
        assertTrue(r.text.contains("километр", ignoreCase = true) || r.text.contains("км"), r.text)
    }

    @Test fun sleepAndWeightWithFractions() = runTest {
        val e = TestEnv()
        val sleep = e.engine.handle("сон 6,5")
        assertTrue(sleep.text.contains("6 с половиной часов"), sleep.text)
        assertEquals(6.5, entriesOf(e, Vitals.SLEEP).single().amount, 0.001)
        val weight = e.engine.handle("вес 68,55")
        assertTrue(weight.text.contains("68"), weight.text)
        assertEquals(68.55, entriesOf(e, Vitals.WEIGHT).single().amount, 0.001)
    }

    @Test fun sleepWithHoursAndMinutes() = runTest {
        val e = TestEnv()
        val r = e.engine.handle("спала 7 часов 20 минут")
        assertTrue(r.text.contains("7 часов 20 минут"), r.text)
        assertEquals(7.33, entriesOf(e, Vitals.SLEEP).single().amount, 0.01)
    }

    @Test fun sleepFromBedAndWakeTime() = runTest {
        val e = TestEnv()
        val r = e.engine.handle("легла в 23, встала в 7")
        assertTrue(r.text.contains("8 часов"), r.text)
        assertEquals(8.0, entriesOf(e, Vitals.SLEEP).single().amount, 0.001)
    }

    @Test fun sleepWeekReportCountsShortNights() = runTest {
        val e = TestEnv()
        e.engine.handle("спала 8 часов")
        e.engine.handle("вчера спала 6 часов")
        val r = e.engine.handle("как мой сон за неделю")
        assertTrue(r.text.contains("в среднем 7"), r.text)
        assertTrue(r.text.contains("ночей с записью — 2 из 7"), r.text)
    }

    @Test fun pulseQuestionAnswersLastValue() = runTest {
        val e = TestEnv()
        e.engine.handle("пульс 72")
        val r = e.engine.handle("какой у меня пульс")
        assertTrue(r.text.contains("72"), r.text)
    }

    @Test fun remainingToGoalToday() = runTest {
        val e = TestEnv()
        e.engine.handle("прошёл 2000 шагов")
        val r = e.engine.handle("сколько осталось до цели")
        assertTrue(r.text.contains("4000"), r.text)
    }

    @Test fun healthSummaryForMonth() = runTest {
        val e = TestEnv()
        e.engine.handle("прошёл 8000 шагов")
        e.engine.handle("спала 7 часов")
        val r = e.engine.handle("что с моим здоровьем за месяц")
        assertTrue(r.text.contains("шаги"), r.text)
        assertTrue(r.text.contains("сон"), r.text)
        assertTrue(r.text.contains("пульс").not(), "пульса нет — про него молчим")
    }

    @Test fun goalQuestionAnswersWithNovaGoal() = runTest {
        val e = TestEnv()
        val r = e.engine.handle("сколько шагов в день нужно")
        assertTrue(r.text.contains("6000"), r.text)
        assertTrue(entriesOf(e, Vitals.STEPS).isEmpty())
    }

    @Test fun manualStepsReplaceSensorValueOfTheDay() = runTest {
        val e = TestEnv()
        val dayStart = e.time.today().atStartOfDay(e.time.zone()).toInstant()
        e.store.habits.putDay(Vitals.STEPS, "", 4000.0, dayStart, e.time.now())
        e.engine.handle("прошёл 3000 шагов")
        val total = HealthDays.byDate(e.store.habits.since(Instant.EPOCH), e.time.zone()).values.single().steps
        assertEquals(3000, total)
    }

    @Test fun bloodPressureForYesterday() = runTest {
        val e = TestEnv()
        val r = e.engine.handle("вчера давление 130 на 85")
        assertTrue(r.text.contains("130 на 85"), r.text)
        assertTrue(r.text.contains("вчера", ignoreCase = true), r.text)
        val bp = entriesOf(e, Vitals.BP).single()
        assertTrue(day(e, 1).matches(e, bp.at))
    }

    @Test fun weeklyTotalInAStatementIsAQuestionNotADayValue() = runTest {
        val e = TestEnv()
        e.engine.handle("за неделю я прошла 30000 шагов")
        assertTrue(entriesOf(e, Vitals.STEPS).isEmpty(), "итог за неделю не должен стать шагами одного дня")
        assertTrue(e.engine.handle("сколько я прошла за неделю").text.contains("записано"), "данных нет — так и говорим")
    }

    @Test fun reminderAboutPressureIsNotASummary() = runTest {
        val e = TestEnv()
        e.engine.handle("напомни измерить давление")
        assertTrue(entriesOf(e, Vitals.BP).isEmpty())
    }

    @Test fun questionAboutKilometres() = runTest {
        val e = TestEnv()
        e.engine.handle("сегодня прошёл 10000 шагов")
        val r = e.engine.handle("сколько километров я прошёл сегодня")
        assertTrue(r.text.contains("7 км"), r.text)
    }

    @Test fun comparisonWithPreviousWeek() = runTest {
        val e = TestEnv()
        e.engine.handle("вчера прошёл 6000 шагов")
        e.engine.handle("8 дней назад прошёл 2000 шагов")
        val r = e.engine.handle("сравни с прошлой неделей")
        assertTrue(r.text.contains("против"), r.text)
        assertTrue(r.text.contains("6000"), r.text)
        assertTrue(r.text.contains("2000"), r.text)
    }

    @Test fun pulseAndPressureNotesWarnAboutAbnormalValues() = runTest {
        val e = TestEnv()
        assertTrue(e.engine.handle("пульс 130").text.contains("Выше пульса покоя"), "высокий пульс — предупреждаем")
        assertTrue(e.engine.handle("давление 190 на 120").text.contains("скорую"), "очень высокое давление — про скорую")
        assertTrue(entriesOf(e, Vitals.BP).single().name.startsWith("190/120"))
    }
}
