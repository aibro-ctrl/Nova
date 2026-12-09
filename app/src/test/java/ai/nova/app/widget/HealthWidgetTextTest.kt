package ai.nova.app.widget

import org.junit.Assert.assertEquals
import org.junit.Test

/** Подписи виджета: сон не должен дублировать слово «Сон», а шаги и пульс не терять цифры. */
class HealthWidgetTextTest {

    @Test
    fun sleepIsNamedExactlyOnce() {
        assertEquals("Сон 7 ч 20 мин", HealthWidgetText.sleep(7.3333, "Сон —"))
        assertEquals("Сон 7 ч", HealthWidgetText.sleep(7.0, "Сон —"))
        assertEquals("Сон 40 мин", HealthWidgetText.sleep(0.6667, "Сон —"))
    }

    @Test
    fun emptySleepDoesNotBecomeSleepSleep() {
        assertEquals("Сон —", HealthWidgetText.sleep(null, "Сон —"))
    }

    @Test
    fun pulseAndStepsKeepTheirUnits() {
        assertEquals("Пульс 72", HealthWidgetText.pulse(72, "Пульс —"))
        assertEquals("Пульс —", HealthWidgetText.pulse(null, "Пульс —"))
        assertEquals("1234", HealthWidgetText.steps(1234, "—"))
        assertEquals("—", HealthWidgetText.steps(0, "—"))
    }

    @Test
    fun percentIsCappedForVeryLargeStepCounts() {
        assertEquals("50%", HealthWidgetText.percent(3000, 6000))
        assertEquals("999%", HealthWidgetText.percent(1_000_000, 6000))
        assertEquals("", HealthWidgetText.percent(0, 6000))
    }

    @Test
    fun metricsShowDistanceCaloriesAndActiveMinutes() {
        assertEquals("2,1 км · 90 ккал · 27 мин", HealthWidgetText.metrics(3000))
        assertEquals("0,0 км · 0 ккал · 0 мин", HealthWidgetText.metrics(0))
    }
}
